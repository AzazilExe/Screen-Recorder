package com.screenrecorder

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.service.quicksettings.TileService
import android.view.Display

class ScreenRecordService : Service(), Runnable {

    private var mp: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var vEnc: MediaCodec? = null
    private var aEnc: MediaCodec? = null
    private var ar: AudioRecord? = null
    private var mux: MediaMuxer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var worker: Thread? = null
    private var minBuf = 0

    private val cb = object : MediaProjection.Callback() {
        override fun onStop() = stopSelf()
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || isRecording) return START_NOT_STICKY

        val code = intent.getIntExtra("c", Activity.RESULT_CANCELED)
        val data = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra("d", Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra("d")
        }
        if (code != Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel("r", "Screen Recorder", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(
            1,
            Notification.Builder(this, "r")
                .setContentTitle("Screen Recorder")
                .setSmallIcon(R.drawable.screen_record)
                .setOngoing(true)
                .build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )

        val proj = (getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager)
            .getMediaProjection(code, data)
        if (proj == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        proj.registerCallback(cb, null)
        mp = proj

        val cv = ContentValues()
        cv.put(MediaStore.Video.Media.DISPLAY_NAME, "${System.currentTimeMillis()}.mp4")
        cv.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        cv.put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/ScreenRecorder")
        cv.put(MediaStore.Video.Media.IS_PENDING, 1)

        val outUri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
        val outPfd = outUri?.let { contentResolver.openFileDescriptor(it, "w") }
        val fd = outPfd?.fileDescriptor
        if (fd == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        uri = outUri
        pfd = outPfd
        mux = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        val dm = resources.displayMetrics
        val w = dm.widthPixels and 1.inv()
        val h = dm.heightPixels and 1.inv()
        val disp = (getSystemService(DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
        val hz = disp?.refreshRate?.toDouble() ?: 60.0

        val ve = MediaCodec.createEncoderByType("video/avc")
        val vc = ve.codecInfo.getCapabilitiesForType("video/avc").videoCapabilities
        val fps = (if (vc.isSizeSupported(w, h)) vc.getSupportedFrameRatesFor(w, h).clamp(hz).toInt() else hz.toInt())
            .let { if (it > 0) it else 30 }
        val rawBit = w.toLong() * h * fps / 8L
        val vBit = vc.bitrateRange.clamp(if (rawBit > Int.MAX_VALUE) Int.MAX_VALUE else rawBit.toInt())

        val vf = MediaFormat.createVideoFormat("video/avc", w, h)
        vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        vf.setInteger(MediaFormat.KEY_BIT_RATE, vBit)
        vf.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)

        ve.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = ve.createInputSurface()
        ve.start()
        vEnc = ve

        vd = proj.createVirtualDisplay(
            "sr",
            w,
            h,
            dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            null
        )

        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        val sr = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
        minBuf = AudioRecord.getMinBufferSize(
            sr,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        val ae = MediaCodec.createEncoderByType("audio/mp4a-latm")
        val aBit = ae.codecInfo.getCapabilitiesForType("audio/mp4a-latm").audioCapabilities.bitrateRange.clamp(sr * 4)
        val af = MediaFormat.createAudioFormat("audio/mp4a-latm", sr, 2)
        af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        af.setInteger(MediaFormat.KEY_BIT_RATE, aBit)
        af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 2)

        ae.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        ae.start()
        aEnc = ae

        val cap = AudioPlaybackCaptureConfiguration.Builder(proj)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val rec = AudioRecord.Builder()
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sr)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setAudioPlaybackCaptureConfig(cap)
            .build()
        rec.startRecording()
        ar = rec

        isRecording = true
        TileService.requestListeningState(this, ComponentName(this, ScreenRecordTileService::class.java))
        worker = Thread(this).also { it.start() }
        return START_NOT_STICKY
    }

    override fun run() {
        val ve = vEnc ?: return
        val ae = aEnc ?: return
        val rec = ar ?: return
        val m = mux ?: return
        val info = MediaCodec.BufferInfo()
        val pcm = ByteArray(minBuf)
        var vt = -1
        var at = -1
        var started = false
        var aPts = 0L

        while (isRecording) {
            val read = rec.read(pcm, 0, pcm.size, AudioRecord.READ_NON_BLOCKING)
            if (read > 0) {
                val i = ae.dequeueInputBuffer(0)
                if (i >= 0) {
                    val b = ae.getInputBuffer(i)
                    if (b != null) {
                        b.clear()
                        val n = if (read < b.remaining()) read else b.remaining()
                        b.put(pcm, 0, n)
                        val t = System.nanoTime() / 1000L
                        aPts = if (t > aPts) t else aPts + 1
                        ae.queueInputBuffer(i, 0, n, aPts, 0)
                    }
                }
            }

            val vo = ve.dequeueOutputBuffer(info, 5000)
            if (vo == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                vt = m.addTrack(ve.outputFormat)
                if (vt >= 0 && at >= 0 && !started) { m.start(); started = true }
            } else if (vo >= 0) {
                val b = ve.getOutputBuffer(vo)
                if (started && b != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    b.position(info.offset)
                    b.limit(info.offset + info.size)
                    m.writeSampleData(vt, b, info)
                }
                ve.releaseOutputBuffer(vo, false)
            }

            val ao = ae.dequeueOutputBuffer(info, 0)
            if (ao == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                at = m.addTrack(ae.outputFormat)
                if (vt >= 0 && at >= 0 && !started) { m.start(); started = true }
            } else if (ao >= 0) {
                val b = ae.getOutputBuffer(ao)
                if (started && b != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    b.position(info.offset)
                    b.limit(info.offset + info.size)
                    m.writeSampleData(at, b, info)
                }
                ae.releaseOutputBuffer(ao, false)
            }
        }

        try { rec.stop() } catch (_: Throwable) {}
        rec.release(); ar = null
        vd?.release(); vd = null
        try { ve.stop() } catch (_: Throwable) {}
        ve.release(); vEnc = null
        try { ae.stop() } catch (_: Throwable) {}
        ae.release(); aEnc = null
        if (started) try { m.stop() } catch (_: Throwable) {}
        m.release(); mux = null
        mp?.unregisterCallback(cb); mp?.stop(); mp = null
        pfd?.close(); pfd = null
        uri?.let {
            val done = ContentValues()
            done.put(MediaStore.Video.Media.IS_PENDING, 0)
            contentResolver.update(it, done, null, null)
        }
        uri = null
    }

    override fun onDestroy() {
        super.onDestroy()
        isRecording = false
        try { worker?.join(2000) } catch (_: Throwable) {}
        worker = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        TileService.requestListeningState(this, ComponentName(this, ScreenRecordTileService::class.java))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile
        var isRecording = false
            private set
    }
}
