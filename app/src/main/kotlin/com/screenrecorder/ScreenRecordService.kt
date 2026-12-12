package com.screenrecorder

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
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.service.quicksettings.TileService

class ScreenRecordService : Service() {

    private var mp: MediaProjection? = null
    private var mr: MediaRecorder? = null
    private var vd: VirtualDisplay? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null

    private val cb = object : MediaProjection.Callback() {
        override fun onStop() = stopSelf()
    }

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

        val dm = resources.displayMetrics
        val w = dm.widthPixels and 1.inv()
        val h = dm.heightPixels and 1.inv()

        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/ScreenRecorder")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }

        val outUri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
        val outPfd = outUri?.let { contentResolver.openFileDescriptor(it, "w") }
        val fd = outPfd?.fileDescriptor
        if (fd == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        uri = outUri
        pfd = outPfd

        val rec = (if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()).apply {
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            setVideoSize(w, h)
            setVideoFrameRate(30)
            setVideoEncodingBitRate(8_000_000)
            setOutputFile(fd)
            prepare()
        }
        mr = rec

        val proj = (getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager)
            .getMediaProjection(code, data)
        if (proj == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        proj.registerCallback(cb, null)
        mp = proj

        vd = proj.createVirtualDisplay(
            "sr",
            w,
            h,
            dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            rec.surface,
            null,
            null
        )

        rec.start()
        isRecording = true
        TileService.requestListeningState(this, ComponentName(this, ScreenRecordTileService::class.java))
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        isRecording = false
        try { mr?.stop() } catch (_: RuntimeException) {}
        mr?.release(); mr = null
        vd?.release(); vd = null
        mp?.unregisterCallback(cb); mp?.stop(); mp = null
        pfd?.close(); pfd = null
        uri?.let {
            val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            contentResolver.update(it, done, null, null)
        }
        uri = null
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
