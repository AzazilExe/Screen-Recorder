package com.screenrecorder

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.service.quicksettings.TileService
import android.view.WindowManager

class ScreenRecordService : Service(), Runnable {

    private var mp: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var ve: MediaCodec? = null
    private var ae: MediaCodec? = null
    private var ar: AudioRecord? = null
    private var mx: MediaMuxer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var th: Thread? = null
    private var buf = 0

    private val cb = object : MediaProjection.Callback() {
        override fun onStop() = stopSelf()
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i == null || on) return 2
        val code = i.getIntExtra("c", 0)
        @Suppress("DEPRECATION")
        val data = i.getParcelableExtra<Intent>("d") ?: run { stopSelf(); return 2 }

        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(NotificationChannel("r", "r", 2))
        startForeground(1, Notification.Builder(this, "r").setSmallIcon(R.drawable.screen_record).build(), 32)

        val proj = (getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager)
            .getMediaProjection(code, data) ?: run { stopSelf(); return 2 }
        proj.registerCallback(cb, null)
        mp = proj

        val cv = ContentValues()
        cv.put("_display_name", System.currentTimeMillis().toString() + ".mp4")
        cv.put("mime_type", "video/mp4")
        cv.put("relative_path", "Movies/ScreenRecorder")
        cv.put("is_pending", 1)

        val u = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
        val p = if (u != null) contentResolver.openFileDescriptor(u, "rw") else null
        val fd = p?.fileDescriptor
        if (fd == null) { stopSelf(); return 2 }
        uri = u; pfd = p
        mx = MediaMuxer(fd, 0)

        val b = (getSystemService(WINDOW_SERVICE) as WindowManager).maximumWindowMetrics.bounds
        val disp = (getSystemService(DISPLAY_SERVICE) as DisplayManager).getDisplay(0)
        val hz = if (disp != null) disp.refreshRate.toDouble() else 60.0

        val mime = "video/hevc"
        val v = MediaCodec.createEncoderByType(mime)
        val caps = v.codecInfo.getCapabilitiesForType(mime)
        val vc = caps.videoCapabilities
        val wa = vc.widthAlignment
        val ha = vc.heightAlignment
        var w = (b.width() / wa) * wa
        var h = (b.height() / ha) * ha
        if (!vc.isSizeSupported(w, h)) {
            val s = Math.min(vc.supportedWidths.upper.toDouble() / w, vc.supportedHeights.upper.toDouble() / h)
            if (s < 1.0) {
                w = ((w * s).toInt() / wa) * wa
                h = ((h * s).toInt() / ha) * ha
            }
        }
        val fps0 = if (vc.isSizeSupported(w, h)) vc.getSupportedFrameRatesFor(w, h).clamp(hz).toInt() else hz.toInt()
        val fps = if (fps0 > 0) fps0 else 30
        val raw = w.toLong() * h * fps / 64L
        val vBit = vc.bitrateRange.clamp(if (raw > 2147483647L) 2147483647 else raw.toInt())

        val vf = MediaFormat.createVideoFormat(mime, w, h)
        vf.setInteger("color-format", 2130708361)
        vf.setInteger("bitrate", vBit)
        vf.setInteger("frame-rate", fps)
        vf.setInteger("i-frame-interval", 5)
        if (caps.encoderCapabilities.isBitrateModeSupported(1)) vf.setInteger("bitrate-mode", 1)
        v.configure(vf, null, null, 1)
        val surf = v.createInputSurface()
        v.start()
        ve = v

        vd = proj.createVirtualDisplay("s", w, h, resources.displayMetrics.densityDpi, 16, surf, null, null)

        // Coba xHE-AAC (profile 42), otomatis fallback ke HE-AAC (profile 5) jika perangkat belum mendukung
        buf = AudioRecord.getMinBufferSize(48000, 12, 2)
        val aac = "audio/mp4a-latm"
        val a = MediaCodec.createEncoderByType(aac)
        val aBit = a.codecInfo.getCapabilitiesForType(aac).audioCapabilities.bitrateRange.clamp(48000)
        val af = MediaFormat.createAudioFormat(aac, 48000, 2)
        af.setInteger("bitrate", aBit)
        af.setInteger("max-input-size", buf * 2)
        af.setInteger("aac-profile", 42)
        try {
            a.configure(af, null, null, 1)
        } catch (_: Throwable) {
            af.setInteger("aac-profile", 5)
            a.configure(af, null, null, 1)
        }
        a.start()
        ae = a

        val cap = AudioPlaybackCaptureConfiguration.Builder(proj)
            .addMatchingUsage(1)
            .addMatchingUsage(14)
            .addMatchingUsage(0)
            .build()
        val r = AudioRecord.Builder()
            .setAudioFormat(AudioFormat.Builder().setEncoding(2).setSampleRate(48000).setChannelMask(12).build())
            .setBufferSizeInBytes(buf * 2)
            .setAudioPlaybackCaptureConfig(cap)
            .build()
        if (r.state != 1) { stopSelf(); return 2 }
        r.startRecording()
        ar = r

        on = true
        TileService.requestListeningState(this, ComponentName(this, ScreenRecordTileService::class.java))
        val t = Thread(this)
        th = t
        t.start()
        return 2
    }

    private fun drain(c: MediaCodec, m: MediaMuxer, info: MediaCodec.BufferInfo, tr: Int, st: Boolean, to: Long): Int {
        val o = c.dequeueOutputBuffer(info, to)
        if (o == -2) return m.addTrack(c.outputFormat)
        if (o >= 0) {
            val b = c.getOutputBuffer(o)
            if (st && b != null && info.size > 0 && (info.flags and 2) == 0) {
                b.position(info.offset)
                b.limit(info.offset + info.size)
                m.writeSampleData(tr, b, info)
            }
            c.releaseOutputBuffer(o, false)
        }
        return tr
    }

    override fun run() {
        val v = ve ?: return
        val a = ae ?: return
        val r = ar ?: return
        val m = mx ?: return
        val info = MediaCodec.BufferInfo()
        val pcm = ByteArray(buf)
        var vt = -1
        var at = -1
        var st = false
        var aPts = 0L

        while (on) {
            val rd = r.read(pcm, 0, pcm.size, 1)
            if (rd > 0) {
                val i = a.dequeueInputBuffer(0)
                if (i >= 0) {
                    val b = a.getInputBuffer(i)
                    if (b != null) {
                        b.clear()
                        val n = if (rd < b.remaining()) rd else b.remaining()
                        b.put(pcm, 0, n)
                        val t = System.nanoTime() / 1000L
                        aPts = if (t > aPts) t else aPts + 1
                        a.queueInputBuffer(i, 0, n, aPts, 0)
                    }
                }
            }
            vt = drain(v, m, info, vt, st, 5000)
            at = drain(a, m, info, at, st, 0)
            if (!st && vt >= 0 && at >= 0) { m.start(); st = true }
        }

        try { r.stop() } catch (_: Throwable) {}
        r.release(); ar = null
        try { v.signalEndOfInputStream() } catch (_: Throwable) {}
        if (st) {
            for (k in 0..10) {
                val o = v.dequeueOutputBuffer(info, 20000)
                if (o >= 0) {
                    val b = v.getOutputBuffer(o)
                    if (b != null && info.size > 0 && (info.flags and 2) == 0) {
                        b.position(info.offset)
                        b.limit(info.offset + info.size)
                        m.writeSampleData(vt, b, info)
                    }
                    v.releaseOutputBuffer(o, false)
                    if ((info.flags and 4) != 0) break
                } else break
            }
        }
        vd?.release(); vd = null
        try { v.stop() } catch (_: Throwable) {}
        v.release(); ve = null
        try { a.stop() } catch (_: Throwable) {}
        a.release(); ae = null
        if (st) try { m.stop() } catch (_: Throwable) {}
        m.release(); mx = null
        mp?.unregisterCallback(cb); mp?.stop(); mp = null
        pfd?.close(); pfd = null
        val u = uri
        if (u != null) {
            val done = ContentValues()
            done.put("is_pending", 0)
            contentResolver.update(u, done, null, null)
        }
        uri = null
    }

    override fun onDestroy() {
        super.onDestroy()
        on = false
        try { th?.join(2000) } catch (_: Throwable) {}
        th = null
        stopForeground(1)
        TileService.requestListeningState(this, ComponentName(this, ScreenRecordTileService::class.java))
    }

    override fun onBind(i: Intent?): IBinder? = null

    companion object {
        @Volatile
        var on = false
    }
}
