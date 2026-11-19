package com.morphix.handoff

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.morphix.MainActivity
import com.morphix.R
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Existence is the point: Android only lets an app read another app's media session when one of
 * its notification listeners is enabled, and it checks the component named in the request. The
 * service itself listens to nothing.
 */
class YouTubeNotificationListener : NotificationListenerService()

/**
 * "Continue in Morphix": takes what YouTube is playing, pauses it, and opens the same video at the
 * same position. The matching happens in the app (it needs a search).
 */
@AndroidEntryPoint
class HandoffTileService : TileService() {

    @Inject
    lateinit var sessions: YouTubeSessions

    @Inject
    lateinit var requests: HandoffRequests

    override fun onStartListening() {
        updateTile()
    }

    override fun onTileAdded() {
        updateTile()
    }

    override fun onClick() {
        val playback = sessions.take()
        if (playback == null) {
            // Nothing to hand over (or no notification access yet): open the app so the user sees
            // why, rather than doing nothing.
            openApp(null)
            return
        }
        playback.pause()
        requests.post(playback.request())
        openApp(ACTION_HANDOFF)
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val playing = sessions.summary()
        tile.label = getString(R.string.handoff_tile_label)
        tile.state = if (playing != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = playing ?: when {
                !sessions.hasAccess -> getString(R.string.handoff_tile_needs_access)
                else -> getString(R.string.handoff_tile_idle)
            }
        }
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_handoff)
        tile.updateTile()
    }

    private fun openApp(action: String?) {
        val intent = Intent(this, MainActivity::class.java).apply {
            this.action = action
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
