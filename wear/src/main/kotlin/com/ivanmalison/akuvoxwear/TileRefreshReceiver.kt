package com.ivanmalison.akuvoxwear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.wear.tiles.TileService

/** Refreshes the Wear OS tile right after an update so new buttons appear immediately. */
class TileRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        runCatching {
            TileService.getUpdater(context).requestUpdate(UnlockTileService::class.java)
        }
    }
}
