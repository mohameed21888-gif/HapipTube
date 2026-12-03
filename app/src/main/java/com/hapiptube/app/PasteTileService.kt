package com.hapiptube.app

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile "تنزيل رابط منسوخ" (D-016 item 9). A tile cannot read the clipboard itself (background apps are
 * blocked on Android 10+), so a tap opens the translucent [ShareActivity], which reads it while in front.
 */
class PasteTileService : TileService() {

    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = getString(R.string.tile_label)
            updateTile()
        }
    }

    @Suppress("DEPRECATION") // startActivityAndCollapse(Intent) is the only variant below API 34
    override fun onClick() {
        val intent = Intent(this, ShareActivity::class.java).apply {
            action = ShareActivity.ACTION_PASTE_LINK
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            startActivityAndCollapse(intent)
        }
    }
}
