package com.movime.hub.data.anime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import com.movime.hub.R

/**
 * Foreground Media3 [DownloadService] that keeps multi-episode anime HLS and MP4 downloads
 * running reliably in the background even when Movime Hub is minimized or the screen is off.
 */
@OptIn(UnstableApi::class)
class AnimeDownloadService : DownloadService(
    FOREGROUND_NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    DOWNLOAD_CHANNEL_ID,
    R.string.anime_download_queue_title,
    0
) {
    companion object {
        const val FOREGROUND_NOTIFICATION_ID = 7401
        const val DOWNLOAD_CHANNEL_ID = "movime_hub_downloads_channel"
    }

    private var notificationHelper: DownloadNotificationHelper? = null

    override fun onCreate() {
        ensureNotificationChannel(this)
        super.onCreate()
        notificationHelper = DownloadNotificationHelper(this, DOWNLOAD_CHANNEL_ID)
    }

    override fun getDownloadManager(): DownloadManager {
        return AnimeDownloadController.getInstance(applicationContext).downloadManager
    }

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int
    ): Notification {
        ensureNotificationChannel(this)
        val helper = notificationHelper ?: DownloadNotificationHelper(this, DOWNLOAD_CHANNEL_ID).also {
            notificationHelper = it
        }
        val activeCount = downloads.count {
            it.state == Download.STATE_DOWNLOADING || it.state == Download.STATE_QUEUED
        }
        val message = if (activeCount > 1) {
            "Downloading $activeCount anime episodes…"
        } else {
            val activeId = downloads.firstOrNull { it.state == Download.STATE_DOWNLOADING }?.request?.id
                ?: downloads.firstOrNull()?.request?.id
            val record = activeId?.let {
                AnimeDownloadController.getInstance(applicationContext).getRecordById(it)
            }
            if (record != null) {
                if (record.isMovie) {
                    "Downloading ${record.animeTitle}"
                } else {
                    "Downloading ${record.animeTitle} • ${record.episodeCode}"
                }
            } else {
                "Downloading anime offline…"
            }
        }
        return helper.buildProgressNotification(
            this,
            android.R.drawable.stat_sys_download,
            /* contentIntent = */ null,
            message,
            downloads,
            notMetRequirements
        )
    }

    private fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(DOWNLOAD_CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    DOWNLOAD_CHANNEL_ID,
                    "Anime Offline Downloads",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows progress for background anime & movie downloads"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }
}
