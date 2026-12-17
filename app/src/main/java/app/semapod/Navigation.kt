/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import app.semapod.notify.DeepLink
import app.semapod.ui.clips.ClipStart

/**
 * Where the listener is: the tab, the pages over it and what covers both. It lives above the overlays, so the tab
 * and its pages are still there when the player, the queue, a transcript or the clip editor closes.
 */
@Stable
internal class Navigation(
    tab: MutableState<Tab>,
    pages: MutableState<Pages>,
    player: MutableState<Boolean>,
    queue: MutableState<Boolean>,
    transcript: MutableState<Long?>,
    clip: MutableState<LongArray?>,
    link: MutableState<String?>,
) {
    var tab by tab
    var pages by pages
    var player by player
    var queue by queue

    /** S1-20: any episode's transcript, not only the one in the player. */
    var transcript by transcript

    /** S4-05: the clip editor over the player, the transcript or the clip library. */
    private var clip by clip

    /** S4-05: a `semapod://` link until it is answered, as text. */
    private var linkText by link

    val link: DeepLink.Guid? get() = linkText?.let { DeepLink.link(it.toUri()) }

    val overlay: Overlay get() = Overlay.of(transcript, queue, player, clip?.let(ClipStart::of))

    val openClip: (ClipStart) -> Unit = { this.clip = it.save() }

    fun closeClip() {
        clip = null
    }

    fun answered() {
        linkText = null
    }

    /** A tab from the player's own tab bar: the player closes, and so do the pages. */
    fun leavePlayerFor(tab: Tab) {
        player = false
        pages = Pages()
        this.tab = tab
    }

    /** S5-62: the playing episode's podcast, from the player: the player closes, the tab stays. */
    fun openPodcastFromPlayer(podcastId: Long) {
        player = false
        pages = Pages(podcast = podcastId)
    }

    /** What a notification or a link points at, with nothing over it. */
    fun open(link: DeepLink) {
        player = false
        queue = false
        transcript = null
        clip = null
        pages = Pages(episode = (link as? DeepLink.Episode)?.episodeId)
        linkText = (link as? DeepLink.Guid)?.let { DeepLink.uri(it.guid, it.startMs).toString() }
        if (link == DeepLink.NewEpisodes) tab = Tab.EPISODES
    }
}

/** A [Navigation] that survives a turned phone and the app's process. */
@Composable
internal fun rememberNavigation(): Navigation {
    val tab = rememberSaveable { mutableStateOf(Tab.LIBRARY) }
    val pages = rememberSaveable(stateSaver = Pages.Saver) { mutableStateOf(Pages()) }
    val player = rememberSaveable { mutableStateOf(false) }
    val queue = rememberSaveable { mutableStateOf(false) }
    val transcript = rememberSaveable { mutableStateOf<Long?>(null) }
    val clip = rememberSaveable { mutableStateOf<LongArray?>(null) }
    val link = rememberSaveable { mutableStateOf<String?>(null) }
    return remember { Navigation(tab, pages, player, queue, transcript, clip, link) }
}
