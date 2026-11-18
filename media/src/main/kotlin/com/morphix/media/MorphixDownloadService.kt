package com.morphix.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Hosts downloads while they run. Media3 owns the notification and the foreground lifecycle;
 * [MediaDownloadStore] owns the manager and the persisted index.
 */
@UnstableApi
@AndroidEntryPoint
class MorphixDownloadService : DownloadService(FOREGROUND_NOTIFICATION_ID) {

    @Inject
    lateinit var store: MediaDownloadStore

    private val notifications by lazy { DownloadNotificationHelper(this, CHANNEL_ID) }

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun getDownloadManager(): DownloadManager = store.manager ?: error("The download cache is unavailable")

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification =
        notifications.buildProgressNotification(
            this,
            // The second argument is the small-icon resource, not the notification id. Passing the
            // id here makes Android kill the service as a bad foreground notification.
            SMALL_ICON,
            null,
            null,
            downloads,
            notMetRequirements
        )

    /** No WorkManager scheduler: the foreground service runs the transfer, and the next app start resumes. */
    override fun getScheduler(): Scheduler? = null

    private companion object {
        const val FOREGROUND_NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "downloads"
        val SMALL_ICON = android.R.drawable.stat_sys_download
    }
}
