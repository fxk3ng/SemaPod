/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.semapod.analysis.MicWatch
import app.semapod.notify.DeepLink
import app.semapod.player.playback.PlaybackSettings
import app.semapod.player.playback.PlayerUiState
import app.semapod.sema.analysis.AnalysisScheduler
import app.semapod.sema.data.playback.QueuedEpisode
import app.semapod.ui.analysis.AnalysisRoute
import app.semapod.ui.clips.ClipOverlay
import app.semapod.ui.clips.ClipStart
import app.semapod.ui.episodes.EpisodeActions
import app.semapod.ui.episodes.EpisodeRoute
import app.semapod.ui.episodes.EpisodesRoute
import app.semapod.ui.episodes.rememberEpisodeActions
import app.semapod.ui.library.DeleteDownloadDialogHost
import app.semapod.ui.library.LibraryRoute
import app.semapod.ui.library.PodcastRoute
import app.semapod.ui.links.EpisodeLink
import app.semapod.ui.people.PersonPageActions
import app.semapod.ui.people.PersonRoute
import app.semapod.ui.player.PlayerActions
import app.semapod.ui.player.PlayerContent
import app.semapod.ui.player.PlayerLook
import app.semapod.ui.player.PlayerScreen
import app.semapod.ui.player.PlayerViewModel
import app.semapod.ui.playlists.PlaylistChooserRoute
import app.semapod.ui.playlists.PlaylistRoute
import app.semapod.ui.preview.PodcastPreviewRoute
import app.semapod.ui.search.SearchRoute
import app.semapod.ui.settings.SettingsRoute
import app.semapod.ui.setup.SetupRoute
import app.semapod.ui.setup.SetupStore
import app.semapod.ui.theme.AppearanceStore
import app.semapod.ui.theme.InteractionStore
import app.semapod.ui.theme.LocalInteraction
import app.semapod.ui.theme.SemaPodTheme
import app.semapod.ui.today.TodayActions
import app.semapod.ui.today.TodayRoute
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var analysis: AnalysisScheduler

    @Inject lateinit var appearance: AppearanceStore

    @Inject lateinit var interaction: InteractionStore

    @Inject lateinit var playback: PlaybackSettings

    @Inject lateinit var setup: SetupStore

    @Inject lateinit var mic: MicWatch

    override fun onStart() {
        super.onStart()
        // On-device AI that needs the app in front (Gemini Nano) can run now: resume analyses waiting for it.
        lifecycleScope.launch(Dispatchers.IO) { analysis.retryWaiting() }
    }

    override fun onResume() {
        super.onResume()
        // S5-62: back from a permission dialog or Android's settings: episodes that waited for a recognizer go on.
        lifecycleScope.launch(Dispatchers.IO) { mic.check() }
    }

    /** A notification's target, until the UI has opened it. */
    private val deepLink = MutableStateFlow<DeepLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // After a configuration change the saved UI state already shows it.
        if (savedInstanceState == null) deepLink.value = DeepLink.from(intent)
        setContent {
            val link by deepLink.collectAsStateWithLifecycle()
            val look by appearance.appearance.collectAsStateWithLifecycle()
            val gestures by interaction.interaction.collectAsStateWithLifecycle()
            val today = playback.preferences.collectAsStateWithLifecycle().value.todayTab
            val setupDone by setup.done.collectAsStateWithLifecycle()
            val dark = look.dark(isSystemInDarkTheme())
            // S5-10: the status bar's icons follow the app's theme, which may differ from the phone's.
            DisposableEffect(dark) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                onDispose {}
            }
            SemaPodTheme(darkTheme = dark, appearance = look) {
                // S5-24: gestures and motion as set, for every screen.
                CompositionLocalProvider(LocalInteraction provides gestures, LocalTabs provides Tab.shown(today)) {
                    // S5-62: the first start asks for permissions and models before anything else.
                    if (!setupDone) {
                        SetupRoute()
                    } else {
                        SemaPodApp(
                            deepLink = link,
                            onDeepLinkConsume = { deepLink.value = null },
                            hideBarOnScroll = look.hideBarOnScroll,
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        DeepLink.from(intent)?.let { deepLink.value = it }
    }
}

internal enum class Tab(val label: Int, val icon: Int) {
    LIBRARY(R.string.nav_library, R.drawable.ic_list),
    EPISODES(R.string.nav_episodes, R.drawable.ic_headphones),
    TODAY(R.string.nav_today, R.drawable.ic_auto_awesome),
    SEARCH(R.string.nav_search, R.drawable.ic_search),
    SETTINGS(R.string.nav_settings, R.drawable.ic_settings),
    ;

    companion object {
        /** S5-39: Today is there only when the listener switched it on. */
        fun shown(today: Boolean): List<Tab> = entries.filter { it != TODAY || today }
    }
}

/** The tabs in the bar and the rail. */
internal val LocalTabs = staticCompositionLocalOf { Tab.shown(today = false) }

/**
 * State-based navigation: the tabs, the podcast and episode pages, and the player/queue overlays. Notifications
 * open pages through [DeepLink]; Navigation Compose is a follow-up once more entry points need real routes.
 */
@Composable
fun SemaPodApp(
    modifier: Modifier = Modifier,
    deepLink: DeepLink? = null,
    onDeepLinkConsume: () -> Unit = {},
    hideBarOnScroll: Boolean = true,
    playerViewModel: PlayerViewModel = hiltViewModel(),
) {
    val nav = rememberNavigation()
    val tabs = LocalTabs.current
    // S5-39: a restored state may still point at the Today tab after it was switched off.
    LaunchedEffect(tabs) { if (nav.tab !in tabs) nav.tab = Tab.LIBRARY }
    val player by playerViewModel.state.collectAsStateWithLifecycle()
    // S5-15: the tabs keep their scroll positions (and other saved state) while the player or a page covers them.
    val saved = rememberSaveableStateHolder()
    PlayerConnection(playerViewModel::connect, player.isPlaying)
    DeepLinkEffect(deepLink, onDeepLinkConsume, nav::open)
    nav.link?.let {
        val play = playerViewModel.actions.playFrom
        EpisodeLink(it, { id -> nav.pages = Pages(episode = id) }, onPlay = play, onDone = nav::answered)
    }
    val look by playerViewModel.look.collectAsStateWithLifecycle()
    // S1-20: the screen stays on in the player and the transcript when the listener asked for it.
    KeepScreenOn(look.keepScreenOn && (nav.player || nav.transcript != null))
    val animate = LocalInteraction.current.animations
    val side = playerViewModel.run { PlayerSide(player, look, actions, queue, ::content) }
    AnimatedContent(
        nav.overlay,
        transitionSpec = { overlayMotion(initialState, targetState, animate) },
        label = "overlay",
    ) { ShownOverlay(it, nav, side, saved, hideBarOnScroll, modifier) }
}

/** What the overlays need of the player. */
private class PlayerSide(
    val state: PlayerUiState,
    val look: PlayerLook,
    val actions: PlayerActions,
    val queue: Flow<List<QueuedEpisode>>,
    val contentFor: (episodeId: Long?) -> Flow<PlayerContent>,
)

/** The tabs, or what covers them. */
@Composable
private fun ShownOverlay(
    overlay: Overlay,
    nav: Navigation,
    side: PlayerSide,
    saved: SaveableStateHolder,
    hideBarOnScroll: Boolean,
    modifier: Modifier = Modifier,
) {
    val player = side.state
    val actions = side.actions
    when (overlay) {
        is Overlay.Clip -> ClipOverlay(overlay.start, player, onBack = nav::closeClip, modifier)

        // Its place in the text stays while a clip is cut from it.
        is Overlay.Transcript -> saved.SaveableStateProvider("transcript:${overlay.episodeId}") {
            TranscriptOverlay(overlay.episodeId, player, actions, {
                nav.transcript = null
                saved.removeState("transcript:${overlay.episodeId}")
            }, modifier, nav.openClip)
        }

        Overlay.Queue ->
            QueueOverlay(side.queue, player.episodeId, actions, { nav.queue = false }, modifier)

        Overlay.Player -> PlayerOverlay(
            look = side.look,
            player = player,
            actions = actions,
            contentFor = side.contentFor,
            onClose = { nav.player = false },
            onOpenQueue = { nav.queue = true },
            onOpenTranscript = { nav.transcript = player.episodeId },
            onOpenClip = nav.openClip,
            modifier = modifier,
            tabs = BarSetup(nav.tab, nav::leavePlayerFor, hideBarOnScroll, "player"),
            onOpenPodcast = nav::openPodcastFromPlayer,
        )

        Overlay.None -> saved.SaveableStateProvider("tabs") {
            MainTabs(
                player = player,
                actions = actions,
                tab = nav.tab,
                pages = nav.pages,
                onTab = { nav.tab = it },
                onPages = { nav.pages = it },
                onOpenPlayer = { nav.player = true },
                onOpenTranscript = { nav.transcript = it },
                onOpenClip = nav.openClip,
                modifier = modifier,
                hideBarOnScroll = hideBarOnScroll,
            )
        }
    }
}

/** Opens what a notification points at, once, then lets the activity forget it. */
@Composable
private fun DeepLinkEffect(deepLink: DeepLink?, onConsume: () -> Unit, open: (DeepLink) -> Unit) {
    val consume by rememberUpdatedState(onConsume)
    val opener by rememberUpdatedState(open)
    LaunchedEffect(deepLink) {
        val link = deepLink ?: return@LaunchedEffect
        opener(link)
        consume()
    }
}

/** Connects to the playback service whenever the app starts; asks for notifications on the first play. */
@Composable
private fun PlayerConnection(connect: () -> Unit, isPlaying: Boolean) {
    val onStart by rememberUpdatedState(connect)
    LifecycleStartEffect(Unit) {
        onStart()
        onStopOrDispose {}
    }
    NotificationPermissionOnFirstPlay(isPlaying)
}

@Composable
private fun PlayerOverlay(
    look: PlayerLook,
    player: PlayerUiState,
    actions: PlayerActions,
    contentFor: (episodeId: Long?) -> Flow<PlayerContent>,
    onClose: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenTranscript: () -> Unit,
    onOpenClip: (ClipStart) -> Unit,
    modifier: Modifier = Modifier,
    tabs: BarSetup? = null,
    onOpenPodcast: (Long) -> Unit = {},
) {
    BackHandler(onBack = onClose)
    val content by remember(player.episodeId) { contentFor(player.episodeId) }
        .collectAsStateWithLifecycle(PlayerContent())
    val screen: @Composable (Modifier) -> Unit = { m ->
        PlayerScreen(
            state = player,
            content = content,
            actions = actions,
            onClose = onClose,
            onOpenQueue = onOpenQueue,
            modifier = m,
            onOpenTranscript = onOpenTranscript,
            look = look,
            onOpenClip = { range ->
                val id = player.episodeId
                val duration = player.durationMs
                if (id != null && duration != null) onOpenClip(ClipStart(id, range.startMs, range.endMs, duration))
            },
            onOpenPodcast = onOpenPodcast,
        )
    }
    // S5-18: the tab bar stays under the player too; a tab closes it. S5-22: on wide screens the rail at the side,
    // as over the tabs, instead of a bar that takes a third of a landscape phone's height.
    if (tabs == null) {
        screen(modifier)
    } else {
        BoxWithConstraints(modifier) {
            val wide = maxWidth >= WIDE
            Row {
                tabs.tab?.takeIf { wide }?.let { TabRail(it, tabs.onTab) }
                val bar = if (wide) BarSetup(null, tabs.onTab, tabs.hideOnScroll, tabs.shownAgainOn) else tabs
                MainScaffold(player, actions, bar, onOpenPlayer = {}, mini = false) { padding ->
                    screen(Modifier.padding(padding).consumeWindowInsets(padding))
                }
            }
        }
    }
}

/**
 * Pages opened over the tabs: a podcast, a playlist (S5-16) or the analysis page, an episode on top of any of
 * them (or on its own), someone from that episode on top (S5-20, "episodeId|nameKey"), and over anything a podcast
 * that isn't in the library (S5-52), by its feed's address.
 */
internal data class Pages(
    val podcast: Long? = null,
    val episode: Long? = null,
    val analysis: Boolean = false,
    val playlist: Long? = null,
    val person: String? = null,
    val preview: String? = null,
) {
    /** The open pages' keys for their saved state, bottom to top. */
    val keys: Set<String>
        get() = setOfNotNull(
            podcast?.let { "podcast:$it" },
            playlist?.let { "playlist:$it" },
            "analysis".takeIf { analysis },
            episode?.let { "episode:$it" },
            person?.let { "person:$it" },
            preview?.let { "preview:$it" },
        )

    companion object {
        val Saver = listSaver<Pages, Any>(
            save = {
                listOf(
                    it.podcast ?: NONE,
                    it.episode ?: NONE,
                    if (it.analysis) 1L else 0L,
                    it.playlist ?: NONE,
                    it.person.orEmpty(),
                    it.preview.orEmpty(),
                )
            },
            restore = { s ->
                Pages(
                    (s[0] as Long).some(),
                    (s[1] as Long).some(),
                    s[2] == 1L,
                    (s[3] as Long).some(),
                    (s[4] as String).ifEmpty { null },
                    (s[5] as String).ifEmpty { null },
                )
            },
        )
        private const val NONE = -1L

        private fun Long.some() = takeIf { it != NONE }
    }
}

/** The tabs, the podcast and episode pages, with the mini player and tab bar. */
@Composable
private fun MainTabs(
    player: PlayerUiState,
    actions: PlayerActions,
    tab: Tab,
    pages: Pages,
    onTab: (Tab) -> Unit,
    onPages: (Pages) -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenTranscript: (Long) -> Unit,
    onOpenClip: (ClipStart) -> Unit,
    modifier: Modifier = Modifier,
    hideBarOnScroll: Boolean = true,
) {
    // S5-16: "Add to playlist…" from any episode menu; the chooser sits over whatever page is open.
    var choosingFor by rememberSaveable { mutableStateOf<Long?>(null) }
    val episodeActions = rememberEpisodeActions(
        onOpenEpisode = { onPages(pages.copy(episode = it)) },
        onOpenPodcast = { onPages(Pages(podcast = it)) },
        onOpenTranscript = onOpenTranscript,
        onOpenClip = onOpenClip,
        onAddToPlaylist = { choosingFor = it },
        onOpenPerson = { episode, nameKey -> onPages(pages.copy(episode = episode, person = "$episode|$nameKey")) },
    )
    choosingFor?.let { PlaylistChooserRoute(it, onDismiss = { choosingFor = null }) }
    DeleteDownloadDialogHost()
    // S5-05: on tablets and unfolded foldables (600 dp and wider) the tabs move to a rail at the side and the
    // screens keep a readable width instead of stretching across.
    // S5-15: the tab bar stays on pages too (a tab closes them); it slides away while scrolling down.
    val pickTab: (Tab) -> Unit = {
        if (pages != Pages()) onPages(Pages())
        onTab(it)
    }
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= WIDE
        Row {
            if (wide) TabRail(tab, pickTab)
            val bar = BarSetup(if (wide) null else tab, pickTab, hideBarOnScroll, shownAgainOn = pages to tab)
            MainScaffold(player, actions, bar, onOpenPlayer) { padding ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    val content = Modifier.padding(padding).consumeWindowInsets(padding)
                        .let { if (wide) it.widthIn(max = MAX_CONTENT) else it }
                    TabPages(player, actions, Shown(tab, pages), pickTab, onPages, episodeActions, content)
                }
            }
        }
    }
}

/** What the tab area shows: the tab and the pages open over it. */
internal data class Shown(val tab: Tab, val pages: Pages) {
    /** The saved-state key of what is on top. */
    val topKey: String get() = pages.keys.lastOrNull() ?: "tab:${tab.name}"
}

/** The open page over the tabs, or the tab's own screen; each keeps its saved state while covered (S5-15). */
@Composable
private fun TabPages(
    player: PlayerUiState,
    actions: PlayerActions,
    shown: Shown,
    onTab: (Tab) -> Unit,
    onPages: (Pages) -> Unit,
    episodeActions: EpisodeActions,
    modifier: Modifier = Modifier,
) {
    val playing = player.episodeId.takeIf { player.isPlaying }
    val saved = rememberSaveableStateHolder()
    ForgetClosedPages(saved, shown.pages.keys)
    val animate = LocalInteraction.current.animations
    AnimatedContent(
        shown,
        transitionSpec = { pageMotion(initialState, targetState, animate) },
        label = "pages",
        // One content per page on top: a change underneath it neither animates nor reuses a saved-state key twice.
        contentKey = { it.topKey },
    ) {
        ShownPage(player, actions, it, onTab, onPages, episodeActions, saved, playing, modifier)
    }
}

/** One page or tab of [TabPages], under its own saved state. */
@Composable
private fun ShownPage(
    player: PlayerUiState,
    actions: PlayerActions,
    shown: Shown,
    onTab: (Tab) -> Unit,
    onPages: (Pages) -> Unit,
    episodeActions: EpisodeActions,
    saved: SaveableStateHolder,
    playing: Long?,
    modifier: Modifier = Modifier,
) {
    val pages = shown.pages
    val episode = pages.episode
    val podcast = pages.podcast
    val playlist = pages.playlist
    when {
        pages.preview != null -> saved.SaveableStateProvider("preview:${pages.preview}") {
            val back = { onPages(pages.copy(preview = null)) }
            BackHandler(onBack = back)
            PodcastPreviewRoute(pages.preview, { onPages(Pages(podcast = it)) }, back, modifier)
        }

        pages.person != null -> saved.SaveableStateProvider("person:${pages.person}") {
            val (personEpisode, nameKey) = pages.person.split('|', limit = 2).let { it[0].toLong() to it[1] }
            val back = { onPages(pages.copy(person = null)) }
            BackHandler(onBack = back)
            PersonRoute(
                personEpisode,
                nameKey,
                PersonPageActions(
                    onOpenEpisode = { onPages(pages.copy(episode = it, person = null)) },
                    onOpenPodcast = { onPages(Pages(podcast = it)) },
                    onBack = back,
                    onPlayFrom = { episodeActions.playFrom(personEpisode, it) },
                    onPreview = { onPages(pages.copy(preview = it)) },
                ),
                modifier,
            )
        }

        episode != null -> saved.SaveableStateProvider("episode:$episode") {
            BackHandler { onPages(pages.copy(episode = null)) }
            EpisodeRoute(
                episodeId = episode,
                playingEpisodeId = playing,
                actions = episodeActions,
                onBack = { onPages(pages.copy(episode = null)) },
                modifier = modifier,
            )
        }

        podcast != null -> saved.SaveableStateProvider("podcast:$podcast") {
            BackHandler { onPages(Pages()) }
            val back = { onPages(Pages()) }
            PodcastRoute(podcast, episodeActions, back, { onPages(pages.copy(preview = it)) }, modifier)
        }

        playlist != null -> saved.SaveableStateProvider("playlist:$playlist") {
            BackHandler { onPages(Pages()) }
            PlaylistRoute(playlist, episodeActions, onBack = { onPages(Pages()) }, modifier)
        }

        pages.analysis -> saved.SaveableStateProvider("analysis") {
            BackHandler { onPages(Pages()) }
            AnalysisRoute({ onPages(Pages()) }, { onPages(pages.copy(episode = it)) }, modifier)
        }

        else -> saved.SaveableStateProvider("tab:${shown.tab.name}") {
            TabContent(shown.tab, playing, actions, episodeActions, TabNavigation(onTab, onPages), modifier)
        }
    }
}

/** Where a tab's screen can lead: another tab, or pages over it. */
private class TabNavigation(val onTab: (Tab) -> Unit, val onPages: (Pages) -> Unit)

private val WIDE = 600.dp
internal val MAX_CONTENT = 840.dp

/** The tab's own screen, when no page is open over it. */
@Composable
private fun TabContent(
    tab: Tab,
    playing: Long?,
    actions: PlayerActions,
    episodeActions: EpisodeActions,
    navigation: TabNavigation,
    modifier: Modifier = Modifier,
) {
    val onPages = navigation.onPages
    when (tab) {
        Tab.LIBRARY -> LibraryRoute(
            onOpenPodcast = { onPages(Pages(podcast = it)) },
            onOpenEpisode = { onPages(Pages(episode = it)) },
            modifier = modifier,
            playing = playing,
            onResume = actions.play,
            onOpenCatalog = { navigation.onTab(Tab.SEARCH) },
        )

        Tab.EPISODES -> EpisodesRoute(
            playingEpisodeId = playing,
            actions = episodeActions,
            modifier = modifier,
            onOpenPlaylist = { onPages(Pages(playlist = it)) },
            onOpenAnalysis = { onPages(Pages(analysis = true)) },
        )

        Tab.TODAY -> TodayRoute(
            TodayActions(
                onPlayFrom = episodeActions.playFrom,
                onOpenPerson = episodeActions.openPerson,
                onOpenClip = episodeActions.openClip,
            ),
            modifier,
        )

        Tab.SEARCH -> SearchRoute(
            onPlay = actions.playFrom,
            onPlayEpisode = actions.play,
            onOpenPodcast = { onPages(Pages(podcast = it)) },
            onOpenEpisode = { onPages(Pages(episode = it)) },
            modifier = modifier,
            onPreview = { onPages(Pages(preview = it)) },
        )

        Tab.SETTINGS -> SettingsRoute(onOpenAnalysis = { onPages(Pages(analysis = true)) }, modifier = modifier)
    }
}

/**
 * Android 13+ hides the media notification without POST_NOTIFICATIONS (playback itself still works). Ask once,
 * the first time something plays, when the reason is obvious.
 */
@Composable
private fun NotificationPermissionOnFirstPlay(isPlaying: Boolean) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(isPlaying) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (isPlaying && !granted && !asked) {
            asked = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
