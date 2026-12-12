package com.purescreen.recorder

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout

class MainActivity : Activity() {

    private lateinit var projectionManager: MediaProjectionManager
    private lateinit var toggleButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        toggleButton = Button(this).apply {
            text = if (ScreenRecordService.isRecording) "STOP RECORD" else "START RECORD"
            setOnClickListener {
                if (ScreenRecordService.isRecording) {
                    stopService(Intent(this@MainActivity, ScreenRecordService::class.java))
                    text = "START RECORD"
                } else {
                    @Suppress("DEPRECATION")
                    startActivityForResult(
                        projectionManager.createScreenCaptureIntent(),
                        REQ_SCREEN_CAPTURE
                    )
                }
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(toggleButton)
        }

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        toggleButton.text = if (ScreenRecordService.isRecording) "STOP RECORD" else "START RECORD"
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SCREEN_CAPTURE && resultCode == RESULT_OK && data != null) {
            val serviceIntent = Intent(this, ScreenRecordService::class.java).apply {
                putExtra(ScreenRecordService.EXTRA_RESULT_CODE, resultCode)
                putExtra(ScreenRecordService.EXTRA_RESULT_DATA, data)
            }
            startForegroundService(serviceIntent)
            toggleButton.text = "STOP RECORD"
        }
    }

    companion object {
        private const val REQ_SCREEN_CAPTURE = 1001
    }
}
