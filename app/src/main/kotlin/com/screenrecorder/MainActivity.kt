package com.screenrecorder

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle

class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ScreenRecordService.on) {
            stopService(Intent(this, ScreenRecordService::class.java))
            finish()
        } else if (checkSelfPermission("android.permission.RECORD_AUDIO") != 0) {
            requestPermissions(arrayOf("android.permission.RECORD_AUDIO"), 2)
        } else {
            ask()
        }
    }

    private fun ask() {
        @Suppress("DEPRECATION")
        startActivityForResult(
            (getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).createScreenCaptureIntent(),
            1
        )
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        if (c == 2 && r.size > 0 && r[0] == 0) ask() else finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(c: Int, r: Int, d: Intent?) {
        if (c == 1 && r == RESULT_OK && d != null) {
            startForegroundService(
                Intent(this, ScreenRecordService::class.java).putExtra("c", r).putExtra("d", d)
            )
        }
        finish()
    }
}
