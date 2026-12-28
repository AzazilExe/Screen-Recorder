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
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

class ScreenRecordService : Service(), Runnable {

    private var mp: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var ve: MediaCodec? = null
    private var ae: MediaCodec? = null
    private var ar: AudioRecord? = null
    private var os: FileOutputStream? = null
    private var ch: FileChannel? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var th: Thread? = null
    private var buf = 0
    private var vidW = 0
    private var vidH = 0
    private var clMs = -1L
    private var clDataPos = -1L
    private var maxMs = 0L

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
        cv.put("_display_name", System.currentTimeMillis().toString() + ".mkv")
        cv.put("mime_type", "video/x-matroska")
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
        vidW = w; vidH = h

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

        val fos = FileOutputStream(fd)
        os = fos
        ch = fos.channel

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
        clDataPos = -1L
        maxMs = 0L
        TileService.requestListeningState(this, ComponentName(this, ScreenRecordTileService::class.java))
        val t = Thread(this)
        th = t
        t.start()
        return 2
    }

    private fun startCode(src: ByteArray, from: Int, len: Int): Int {
        var p = from
        while (p + 3 < len) {
            if (src[p].toInt() == 0 && src[p + 1].toInt() == 0) {
                if (src[p + 2].toInt() == 1) return p
                if (p + 3 < len && src[p + 2].toInt() == 0 && src[p + 3].toInt() == 1) return p
            }
            p++
        }
        return -1
    }

    private fun splitNals(src: ByteArray, len: Int): ArrayList<ByteArray> {
        val list = ArrayList<ByteArray>()
        var s = startCode(src, 0, len)
        while (s >= 0) {
            val body = s + (if (src[s + 2].toInt() == 1) 3 else 4)
            val next = startCode(src, body, len)
            val end = if (next >= 0) next else len
            if (end > body) list.add(src.copyOfRange(body, end))
            s = next
        }
        return list
    }

    private fun toHvcc(csd: ByteArray): ByteArray {
        val nals = splitNals(csd, csd.size)
        val vps = ArrayList<ByteArray>()
        val sps = ArrayList<ByteArray>()
        val pps = ArrayList<ByteArray>()
        for (n in nals) {
            if (n.size < 2) continue
            when ((n[0].toInt() ushr 1) and 0x3F) {
                32 -> vps.add(n)
                33 -> sps.add(n)
                34 -> pps.add(n)
            }
        }
        val arr = ArrayList<Pair<Int, ArrayList<ByteArray>>>()
        if (vps.size > 0) arr.add(32 to vps)
        if (sps.size > 0) arr.add(33 to sps)
        if (pps.size > 0) arr.add(34 to pps)
        var size = 23
        for (g in arr) {
            size += 3
            for (n in g.second) size += 2 + n.size
        }
        val o = ByteArray(size)
        o[0] = 1
        if (sps.size > 0 && sps[0].size >= 15) {
            System.arraycopy(sps[0], 3, o, 1, 12)
        }
        o[21] = 3
        o[22] = arr.size.toByte()
        var p = 23
        for (g in arr) {
            o[p++] = (0x80 or g.first).toByte()
            val cnt = g.second.size
            o[p++] = (cnt ushr 8).toByte()
            o[p++] = cnt.toByte()
            for (n in g.second) {
                val nl = n.size
                o[p++] = (nl ushr 8).toByte()
                o[p++] = nl.toByte()
                System.arraycopy(n, 0, o, p, nl)
                p += nl
            }
        }
        return o
    }

    private fun toLenPrefixed(src: ByteArray, len: Int): ByteArray {
        val nals = splitNals(src, len)
        if (nals.size == 0) return src.copyOf(len)
        var total = 0
        for (n in nals) total += 4 + n.size
        val o = ByteArray(total)
        var p = 0
        for (n in nals) {
            val nl = n.size
            o[p++] = (nl ushr 24).toByte()
            o[p++] = (nl ushr 16).toByte()
            o[p++] = (nl ushr 8).toByte()
            o[p++] = nl.toByte()
            System.arraycopy(n, 0, o, p, nl)
            p += nl
        }
        return o
    }

    private fun writeVint(fos: FileOutputStream, n: Int) {
        var vl = 1
        while (vl < 8 && n.toLong() >= (1L shl (7 * vl)) - 1L) vl++
        fos.write((1 shl (8 - vl)) or (n ushr (8 * (vl - 1))))
        for (k in vl - 2 downTo 0) fos.write(n ushr (8 * k))
    }

    private fun writeElem(fos: FileOutputStream, tag: Int, data: ByteArray) {
        if ((tag ushr 24) != 0) fos.write(tag ushr 24)
        if ((tag ushr 16) != 0) fos.write(tag ushr 16)
        if ((tag ushr 8) != 0) fos.write(tag ushr 8)
        fos.write(tag)
        writeVint(fos, data.size)
        fos.write(data)
    }

    private fun patchSize(c: FileChannel, dataPos: Long) {
        val end = c.position()
        val sz = end - dataPos
        val b = ByteArray(8)
        b[0] = (0x01 or ((sz ushr 56).toInt() and 0x7F)).toByte()
        for (k in 1..7) b[k] = ((sz ushr (8 * (7 - k))).toInt() and 0xFF).toByte()
        c.position(dataPos - 8)
        c.write(ByteBuffer.wrap(b))
        c.position(end)
    }

    private fun writeHeader(fos: FileOutputStream, hvcc: ByteArray) {
        fos.write(PFX)
        val vtFixed = byteArrayOf(
            0xD7.toByte(), 0x81.toByte(), 1,
            0x73, 0xC5.toByte(), 0x81.toByte(), 1,
            0x9C.toByte(), 0x81.toByte(), 0,
            0x83.toByte(), 0x81.toByte(), 1,
            0x86.toByte(), 0x90.toByte(),
            0x56, 0x5F, 0x4D, 0x50, 0x45, 0x47, 0x48, 0x2F,
            0x49, 0x53, 0x4F, 0x2F, 0x48, 0x45, 0x56, 0x43,
            0xE0.toByte(), 0x88.toByte(),
            0xB0.toByte(), 0x82.toByte(), (vidW ushr 8).toByte(), vidW.toByte(),
            0xB1.toByte(), 0x82.toByte(), (vidH ushr 8).toByte(), vidH.toByte()
        )
        val hvccHdrLen = 2 + (if (hvcc.size >= 127) 2 else 1) + hvcc.size
        val vtSize = vtFixed.size + hvccHdrLen
        val vtBoxLen = 1 + (if (vtSize >= 127) 2 else 1) + vtSize
        val tracksSize = vtBoxLen + AT.size

        fos.write(0x16); fos.write(0x54); fos.write(0xAE); fos.write(0x6B)
        writeVint(fos, tracksSize)
        fos.write(0xAE)
        writeVint(fos, vtSize)
        fos.write(vtFixed)
        writeElem(fos, 0x63A2, hvcc)
        fos.write(AT)
    }

    private fun block(fos: FileOutputStream, c: FileChannel, tr: Int, data: ByteArray, size: Int, ms: Long, key: Boolean) {
        val ts = if (ms < 0L) 0L else ms
        if (ts > maxMs) maxMs = ts
        val rel = ts - clMs
        if (clMs < 0L || (tr == 1 && key && rel > 0L) || rel > 30000L || rel < -30000L) {
            if (clDataPos >= 0L) patchSize(c, clDataPos)
            clMs = ts
            fos.write(CL)
            clDataPos = c.position()
            var len = 1
            while (len < 8 && (ts ushr (8 * len)) != 0L) len++
            fos.write(0xE7)
            fos.write(0x80 or len)
            for (k in len - 1 downTo 0) fos.write((ts ushr (8 * k)).toInt())
        }
        fos.write(0xA3)
        writeVint(fos, size + 4)
        val r = (ts - clMs).toInt()
        fos.write(0x80 or tr)
        fos.write(r ushr 8)
        fos.write(r)
        fos.write(if (key) 0x80 else 0)
        fos.write(data, 0, size)
    }

    override fun run() {
        val v = ve ?: return
        val a = ae ?: return
        val r = ar ?: return
        val fos = os ?: return
        val c = ch ?: return
        val info = MediaCodec.BufferInfo()
        val pcm = ByteArray(buf)
        var io = ByteArray(buf)
        var started = false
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
            if (vo == -2 && !started) {
                val csd = v.outputFormat.getByteBuffer("csd-0")
                if (csd != null) {
                    csd.rewind()
                    val arr = ByteArray(csd.remaining())
                    csd.get(arr)
                    writeHeader(fos, toHvcc(arr))
                    started = true
                }
            } else if (vo >= 0) {
                val b = v.getOutputBuffer(vo)
                if (b != null && info.size > 0) {
                    if (info.size > io.size) io = ByteArray(info.size)
                    b.position(info.offset)
                    b.limit(info.offset + info.size)
                    b.get(io, 0, info.size)
                    if ((info.flags and 2) != 0) {
                        if (!started) {
                            writeHeader(fos, toHvcc(io.copyOf(info.size)))
                            started = true
                        }
                    } else if (started) {
                        if (vBase < 0L) vBase = info.presentationTimeUs
                        val lp = toLenPrefixed(io, info.size)
                        block(fos, c, 1, lp, lp.size, (info.presentationTimeUs - vBase) / 1000L, (info.flags and 1) != 0)
                    }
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
                    block(fos, c, 2, io, info.size, (info.presentationTimeUs - aBase) / 1000L, true)
                }
                a.releaseOutputBuffer(ao, false)
            }
        }

        try { r.stop() } catch (_: Throwable) {}
        r.release(); ar = null
        try { v.signalEndOfInputStream() } catch (_: Throwable) {}
        if (started) {
            for (k in 0..10) {
                val vo = v.dequeueOutputBuffer(info, 20000)
                if (vo >= 0) {
                    val b = v.getOutputBuffer(vo)
                    if (b != null && info.size > 0 && (info.flags and 2) == 0) {
                        if (info.size > io.size) io = ByteArray(info.size)
                        b.position(info.offset)
                        b.limit(info.offset + info.size)
                        b.get(io, 0, info.size)
                        if (vBase < 0L) vBase = info.presentationTimeUs
                        val lp = toLenPrefixed(io, info.size)
                        block(fos, c, 1, lp, lp.size, (info.presentationTimeUs - vBase) / 1000L, (info.flags and 1) != 0)
                    }
                    v.releaseOutputBuffer(vo, false)
                    if ((info.flags and 4) != 0) break
                } else break
            }
        }
        vd?.release(); vd = null
        try { v.stop() } catch (_: Throwable) {}
        v.release(); ve = null
        try { a.stop() } catch (_: Throwable) {}
        a.release(); ae = null
        try {
            if (started) {
                if (clDataPos >= 0L) patchSize(c, clDataPos)
                val end = c.position()
                val bits = java.lang.Double.doubleToRawLongBits(maxMs.toDouble())
                val db = ByteArray(8)
                for (k in 0..7) db[7 - k] = (bits ushr (8 * k)).toByte()
                c.position(75L)
                c.write(ByteBuffer.wrap(db))
                c.position(end)
                patchSize(c, 52L)
            }
            fos.close()
        } catch (_: Throwable) {}
        os = null; ch = null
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

        private val PFX = byteArrayOf(
            26, 69, -33, -93, -93, 66, -122, -127, 1, 66, -9, -127, 1, 66, -14, -127,
            4, 66, -13, -127, 8, 66, -126, -120, 109, 97, 116, 114, 111, 115, 107, 97,
            66, -121, -127, 4, 66, -123, -127, 2, 24, 83, -128, 103, 1, -1, -1, -1,
            -1, -1, -1, -1, 21, 73, -87, 102, -102, 42, -41, -79, -125, 15, 66, 64,
            77, -128, -127, 115, 87, 65, -127, 115, 68, -119, -120, 0, 0, 0, 0, 0,
            0, 0, 0
        )

        private val AT = byteArrayOf(
            -82, -56, -41, -127, 2, 115, -59, -127, 2, -122, -122, 65, 95, 79, 80, 85,
            83, -125, -127, 2, 86, -86, -125, 99, 46, -96, 86, -69, -124, 4, -60, -76,
            0, 99, -94, -109, 79, 112, 117, 115, 72, 101, 97, 100, 1, 2, 56, 1,
            -128, -69, 0, 0, 0, 0, 0, -31, -111, -75, -120, 64, -25, 112, 0, 0,
            0, 0, 0, -97, -127, 2, 98, 100, -127, 16
        )
    }
}
