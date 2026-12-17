/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import android.widget.RemoteViews
import androidx.core.content.edit
import app.semapod.MainActivity
import app.semapod.R
import app.semapod.player.playback.NowPlaying
import app.semapod.player.playback.PlaybackService

/**
 * Home-screen "now playing" widget (PLAN S1-08): title, show, back / play-pause / forward.
 *
 * Plain RemoteViews, no extra dependency. Play/pause sends a media-button key event to Media3's
 * `MediaButtonReceiver`, which starts the playback service when needed (play resumes the last episode after a
 * reboot). That receiver drops every other key (a foreground-service start just to seek could time out), so
 * back/forward go straight to the running service, the way Media3's own notification buttons do.
 *
 * The service pushes state through [push]; the last state is kept in SharedPreferences so the widget can redraw
 * after a launcher restart without the service running.
 */
class NowPlayingWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val views = render(context, load(context))
        appWidgetIds.forEach { manager.updateAppWidget(it, views) }
    }

    companion object {
        private const val PREFS = "now_playing_widget"
        private const val KEY_TITLE = "title"
        private const val KEY_PODCAST = "podcast"
        private const val KEY_PLAYING = "playing"
        private const val MEDIA_BUTTON_RECEIVER = "androidx.media3.session.MediaButtonReceiver"

        /** Called on the main thread by the playback service whenever title or play state changes. */
        fun push(context: Context, state: NowPlaying) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
                putString(KEY_TITLE, state.title)
                putString(KEY_PODCAST, state.podcastTitle)
                putBoolean(KEY_PLAYING, state.isPlaying)
            }
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, NowPlayingWidget::class.java))
            if (ids.isNotEmpty()) {
                val views = render(context, state)
                ids.forEach { manager.updateAppWidget(it, views) }
            }
        }

        private fun load(context: Context): NowPlaying {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            // After a reboot nothing is playing, whatever was stored.
            return NowPlaying(null, p.getString(KEY_TITLE, null), p.getString(KEY_PODCAST, null), isPlaying = false)
        }

        internal fun render(context: Context, state: NowPlaying): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_now_playing).apply {
                setTextViewText(R.id.widget_title, state.title ?: context.getString(R.string.player_nothing_playing))
                setTextViewText(R.id.widget_podcast, state.podcastTitle.orEmpty())
                val (icon, label) = if (state.isPlaying) {
                    R.drawable.ic_pause to R.string.player_pause
                } else {
                    R.drawable.ic_play to R.string.player_play
                }
                setImageViewResource(R.id.widget_play_pause, icon)
                setContentDescription(R.id.widget_play_pause, context.getString(label))
                setOnClickPendingIntent(R.id.widget_play_pause, playPause(context))
                setOnClickPendingIntent(R.id.widget_back, toService(context, KeyEvent.KEYCODE_MEDIA_REWIND))
                setOnClickPendingIntent(R.id.widget_forward, toService(context, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))
                setOnClickPendingIntent(R.id.widget_text, openApp(context))
            }

        private fun keyIntent(keyCode: Int) =
            Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, keyCode))

        private fun playPause(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            keyIntent(
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            ).setComponent(ComponentName(context.packageName, MEDIA_BUTTON_RECEIVER)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** Request code = key code, so the PendingIntents don't overwrite each other. */
        private fun toService(context: Context, keyCode: Int): PendingIntent = PendingIntent.getService(
            context,
            keyCode,
            keyIntent(keyCode).setComponent(ComponentName(context, PlaybackService::class.java)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(
                context,
                MainActivity::class.java,
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
