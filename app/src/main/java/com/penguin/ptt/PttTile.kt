package com.penguin.ptt

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick settings tile: turns PTT off, or on by opening the app, since Android allows the microphone only from there. */
class PttTile : TileService() {

    // region tile
    override fun onStartListening() {
        show(PttService.instance != null)
    }

    override fun onClick() {
        val service = PttService.instance
        if (service != null) {
            service.goOffline()
            show(false)
            return
        }
        PttService.setOnline(this, true)
        unlockAndRun { openApp() }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 4, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun show(on: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
    // endregion tile
}
