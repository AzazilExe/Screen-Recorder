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
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.service.quicksettings.TileService
import android.view.WindowManager
import java.io.FileOutputStream

class ScreenRecordService : Service(), Runnable {

    private var mp: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var ve: MediaCodec? = null
    private var ae: MediaCodec? = null
    private var ar: AudioRecord? = null
    private var out: FileOutputStream? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var th: Thread? = null
    private var buf = 0
    private var clMs = -1L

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
        cv.put("_display_name", System.currentTimeMillis().toString() + ".webm")
        cv.put("mime_type", "video/webm")
        cv.put("relative_path", "Movies/ScreenRecorder")
        cv.put("is_pending", 1)

        val u = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
        val p = if (u != null) contentResolver.openFileDescriptor(u, "rw") else null
        val fd = p?.fileDescriptor
        if (fd == null) { stopSelf(); return 2 }
        uri = u; pfd = p

        val b = (getSystemService(WINDOW_SERVICE) as WindowManager).maximumWindowMetrics.bounds
        val disp = (getSystemService(DISPLAY_SERVICE) as DisplayManager).getDisplay(0)
        val hz = if (disp != null) disp.refreshRate.toDouble() else 60.0

        val mime = "video/av01"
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

        val hdr = HDR.clone()
        hdr[99] = (w ushr 8).toByte()
        hdr[100] = w.toByte()
        hdr[103] = (h ushr 8).toByte()
        hdr[104] = h.toByte()
        val os = FileOutputStream(fd)
        os.write(hdr)
        out = os

        vd = proj.createVirtualDisplay("s", w, h, resources.displayMetrics.densityDpi, 16, surf, null, null)

        buf = AudioRecord.getMinBufferSize(48000, 12, 2)
        val opus = "audio/opus"
        val a = MediaCodec.createEncoderByType(opus)
        val aBit = a.codecInfo.getCapabilitiesForType(opus).audioCapabilities.bitrateRange.clamp(64000)
        val af = MediaFormat.createAudioFormat(opus, 48000, 2)
        af.setInteger("bitrate", aBit)
        af.setInteger("max-input-size", buf * 2)
        a.configure(af, null, null, 1)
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
        clMs = -1L
        TileService.requestListeningState(this, ComponentName(this, ScreenRecordTileService::class.java))
        val t = Thread(this)
        th = t
        t.start()
        return 2
    }

    private fun block(os: FileOutputStream, tr: Int, data: ByteArray, size: Int, ms: Long, key: Boolean) {
        val ts = if (ms < 0L) 0L else ms
        val rel = ts - clMs
        if (clMs < 0L || (tr == 1 && key && rel > 0L) || rel > 30000L || rel < -30000L) {
            clMs = ts
            os.write(CL)
            var len = 1
            while (len < 8 && (ts ushr (8 * len)) != 0L) len++
            os.write(0xE7)
            os.write(0x80 or len)
            for (k in len - 1 downTo 0) os.write((ts ushr (8 * k)).toInt())
        }
        val n = size + 4
        os.write(0xA3)
        var vl = 1
        while (vl < 8 && n.toLong() >= (1L shl (7 * vl)) - 1L) vl++
        os.write((1 shl (8 - vl)) or (n ushr (8 * (vl - 1))))
        for (k in vl - 2 downTo 0) os.write(n ushr (8 * k))
        val r = (ts - clMs).toInt()
        os.write(0x80 or tr)
        os.write(r ushr 8)
        os.write(r)
        os.write(if (key) 0x80 else 0)
        os.write(data, 0, size)
    }

    override fun run() {
        val v = ve ?: return
        val a = ae ?: return
        val r = ar ?: return
        val os = out ?: return
        val info = MediaCodec.BufferInfo()
        val pcm = ByteArray(buf)
        var io = ByteArray(buf)
        var vBase = -1L
        var aBase = -1L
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

            val vo = v.dequeueOutputBuffer(info, 5000)
            if (vo >= 0) {
                val b = v.getOutputBuffer(vo)
                if (b != null && info.size > 0 && (info.flags and 2) == 0) {
                    if (info.size > io.size) io = ByteArray(info.size)
                    b.position(info.offset)
                    b.limit(info.offset + info.size)
                    b.get(io, 0, info.size)
                    if (vBase < 0L) vBase = info.presentationTimeUs
                    block(os, 1, io, info.size, (info.presentationTimeUs - vBase) / 1000L, (info.flags and 1) != 0)
                }
                v.releaseOutputBuffer(vo, false)
            }

            val ao = a.dequeueOutputBuffer(info, 0)
            if (ao >= 0) {
                val b = a.getOutputBuffer(ao)
                if (clMs >= 0L && b != null && info.size > 0 && (info.flags and 2) == 0) {
                    if (info.size > io.size) io = ByteArray(info.size)
                    b.position(info.offset)
                    b.limit(info.offset + info.size)
                    b.get(io, 0, info.size)
                    if (aBase < 0L) aBase = info.presentationTimeUs
                    block(os, 2, io, info.size, (info.presentationTimeUs - aBase) / 1000L, true)
                }
                a.releaseOutputBuffer(ao, false)
            }
        }

        try { r.stop() } catch (_: Throwable) {}
        r.release(); ar = null
        vd?.release(); vd = null
        try { v.stop() } catch (_: Throwable) {}
        v.release(); ve = null
        try { a.stop() } catch (_: Throwable) {}
        a.release(); ae = null
        try { os.close() } catch (_: Throwable) {}
        out = null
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

        private val CL = byteArrayOf(0x1F, 0x43, -74, 0x75, 1, -1, -1, -1, -1, -1, -1, -1)

        private val HDR = byteArrayOf(
            26, 69, -33, -93, -97, 66, -122, -127, 1, 66, -9, -127, 1, 66, -14, -127,
            4, 66, -13, -127, 8, 66, -126, -124, 119, 101, 98, 109, 66, -121, -127, 4,
            66, -123, -127, 2, 24, 83, -128, 103, 1, -1, -1, -1, -1, -1, -1, -1,
            21, 73, -87, 102, -113, 42, -41, -79, -125, 15, 66, 64, 77, -128, -127, 115,
            87, 65, -127, 115, 22, 84, -82, 107, -15, -82, -91, -41, -127, 1, 115, -59,
            -127, 1, -100, -127, 0, -122, -123, 86, 95, 65, 86, 49, -125, -127, 1, -32,
            -120, -80, -126, 4, -60, -79, -126, 10, -104, 99, -94, -124, -127, 8, 12, 0,
            -82, -56, -41, -127, 2, 115, -59, -127, 2, -122, -122, 65, 95, 79, 80, 85,
            83, -125, -127, 2, 86, -86, -125, 99, 46, -96, 86, -69, -124, 4, -60, -76,
            0, 99, -94, -109, 79, 112, 117, 115, 72, 101, 97, 100, 1, 2, 56, 1,
            -128, -69, 0, 0, 0, 0, 0, -31, -111, -75, -120, 64, -25, 112, 0, 0,
            0, 0, 0, -97, -127, 2, 98, 100, -127, 16
        )
    }
}
