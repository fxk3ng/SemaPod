/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.analysis

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import java.util.UUID

/**
 * The foreground notification of an analysis run (ADR-018): the episode, overall progress, Stop (cancels the
 * episode's work like the analysis page does) and a tap that opens the app. Low importance: no sound, no peek.
 */
object AnalysisNotification {
    const val CHANNEL_ID = "analysis"
    private const val NOTIFICATION_BASE = 20_000
    private const val PERCENT = 100

    /** mediaProcessing exists from API 35; below it analysis stays a background job in slices. */
    fun supported(sdk: Int = Build.VERSION.SDK_INT) = sdk >= Build.VERSION_CODES.VANILLA_ICE_CREAM

    fun percent(overall: Float) = (overall.coerceIn(0f, 1f) * PERCENT).toInt()

    /** Only called once [supported] said yes: the type does not exist below API 35. */
    @SuppressLint("InlinedApi")
    fun foregroundInfo(context: Context, workId: UUID, episodeId: Long, title: String?, overall: Float) =
        ForegroundInfo(
            NOTIFICATION_BASE + episodeId.toInt(),
            build(context, workId, title, overall),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING,
        )

    fun build(context: Context, workId: UUID, title: String?, overall: Float): Notification {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.analysis_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val p = percent(overall)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_analysis)
            .setContentTitle(context.getString(R.string.analysis_notification_title, p))
            .setContentText(title)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(PERCENT, p, false)
            .addAction(
                0,
                context.getString(R.string.analysis_notification_stop),
                WorkManager.getInstance(context).createCancelPendingIntent(workId),
            )
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}
