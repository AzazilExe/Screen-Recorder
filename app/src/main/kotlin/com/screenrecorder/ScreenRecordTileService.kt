package com.screenrecorder

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService

class ScreenRecordTileService : TileService() {

    override fun onStartListening() {
        val t = qsTile ?: return
        t.state = if (ScreenRecordService.on) 2 else 1
        t.updateTile()
    }

    override fun onClick() {
        if (ScreenRecordService.on) {
            stopService(Intent(this, ScreenRecordService::class.java))
            onStartListening()
        } else {
            val i = Intent(this, MainActivity::class.java).addFlags(0x10000000)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, 0x0C000000))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(i)
            }
        }
    }
}
