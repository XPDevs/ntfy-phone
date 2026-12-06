package dev.ntfyphone

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * One tap in the Quick Settings shade mutes the line, another starts it again.
 *
 * The tile never starts a service by hand: [CallService.start] already knows about
 * the foreground-service rules, so the same switch the app uses is used here.
 */
class MuteTile : TileService() {

    companion object {
        /**
         * Asks the system to redraw the tile, e.g. after the line was started or
         * stopped from inside the app. Safe to call from any thread.
         */
        fun refresh(c: Context) {
            runCatching {
                requestListeningState(c, ComponentName(c, MuteTile::class.java))
            }
        }

        /** True while the line is open and wants calls. */
        fun isListening(c: Context): Boolean = CallService.isRunning && Prefs.wantListening(c)
    }

    override fun onStartListening() {
        super.onStartListening()
        paint()
    }

    override fun onClick() {
        super.onClick()
        if (isListening(this)) {
            CallService.stop(this)
        } else {
            CallService.start(this)
        }
        paint()
        LineWidgetProvider.refresh(this)
    }

    private fun paint() {
        val tile = qsTile ?: return
        val listening = isListening(this)
        tile.state = if (listening) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Ntfy Phone"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (listening) "Listening" else "Muted"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            tile.icon = Icon.createWithResource(this, R.drawable.ic_stat_phone)
        }
        tile.updateTile()
    }
}
