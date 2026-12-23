package com.morphix.notify

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.morphix.MainActivity
import com.morphix.R
import com.morphix.core.kernel.UserNotifier
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Notifications the user's automations ask for. One per video, so a second one for it replaces the first. */
@Singleton
class PhoneNotifier @Inject constructor(@ApplicationContext private val context: Context) : UserNotifier {

    // The permission is what areNotificationsEnabled checks.
    @SuppressLint("MissingPermission")
    override fun show(title: String, text: String?, videoId: String?): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Automations", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (videoId != null) {
            open.setAction(Intent.ACTION_VIEW).setData(Uri.parse("https://www.youtube.com/watch?v=$videoId"))
        }
        val tag = videoId ?: title
        val tap = PendingIntent.getActivity(
            context,
            tag.hashCode(),
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            tag,
            NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tile_handoff)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build(),
        )
        return true
    }

    private companion object {
        const val CHANNEL_ID = "automations"
        const val NOTIFICATION_ID = 2001
    }
}
