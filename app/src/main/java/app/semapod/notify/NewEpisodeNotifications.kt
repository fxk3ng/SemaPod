/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.semapod.MainActivity
import app.semapod.R
import app.semapod.sema.data.library.NewEpisode
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Posts the new-episode notifications: one per episode (newest few), grouped under a summary. Local only. */
class NewEpisodeNotifications @Inject constructor(@ApplicationContext private val context: Context) {
    fun post(episodes: List<NewEpisode>) {
        if (!allowed()) return
        val nm = NotificationManagerCompat.from(context)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                context.getString(R.string.notify_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
                .apply { description = context.getString(R.string.notify_channel_description) },
        )
        episodes.take(SHOWN).forEach { e ->
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_headphones)
                .setContentTitle(e.podcastTitle)
                .setContentText(e.title)
                .setStyle(NotificationCompat.BigTextStyle().bigText(e.title))
                .setWhen(e.firstSeenMs)
                .setShowWhen(true)
                .setGroup(GROUP)
                .setAutoCancel(true)
                .setContentIntent(open(DeepLink.Episode(e.episodeId), e.episodeId.toInt()))
                .build()
            notify(nm, e.episodeId.toInt(), n)
        }
        if (episodes.size > 1) notify(nm, SUMMARY_ID, summary(episodes))
    }

    private fun summary(episodes: List<NewEpisode>) = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_headphones)
        .setContentTitle(context.resources.getQuantityString(R.plurals.notify_new_count, episodes.size, episodes.size))
        .setStyle(
            NotificationCompat.InboxStyle().also { style ->
                episodes.take(SHOWN).forEach { style.addLine("${it.podcastTitle.orEmpty()}: ${it.title.orEmpty()}") }
            },
        )
        .setGroup(GROUP)
        .setGroupSummary(true)
        .setAutoCancel(true)
        .setContentIntent(open(DeepLink.NewEpisodes, SUMMARY_ID))
        .build()

    private fun open(link: DeepLink, requestCode: Int): PendingIntent = PendingIntent.getActivity(
        context,
        requestCode,
        link.intent(Intent(context, MainActivity::class.java))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun allowed(): Boolean = (
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun notify(nm: NotificationManagerCompat, id: Int, n: android.app.Notification) {
        try {
            nm.notify(TAG, id, n)
        } catch (_: SecurityException) {
            // Permission revoked between the check and now: skip quietly, the episode is in the Episodes tab.
        }
    }

    private companion object {
        const val CHANNEL = "new_episodes"
        const val GROUP = "app.semapod.NEW_EPISODES"
        const val TAG = "new-episode"
        const val SUMMARY_ID = 0
        const val SHOWN = 5
    }
}
