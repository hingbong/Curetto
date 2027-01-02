package app.curetto.player.navigation

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigation3.rememberListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import androidx.window.core.layout.WindowSizeClass
import app.curetto.player.R
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.animation.LocalAnimatedVisibilityScope
import app.curetto.player.core.designsystem.animation.LocalSharedTransitionScope
import app.curetto.player.core.designsystem.theme.LocalMiniPlayerPadding
import app.curetto.player.feature.library.AlbumDetailScreen
import app.curetto.player.feature.library.ArtistDetailScreen
import app.curetto.player.feature.library.FolderDetailScreen
import app.curetto.player.feature.library.LibraryScreen
import app.curetto.player.feature.library.LibraryViewModel
import app.curetto.player.feature.library.PlaylistDetailScreen
import app.curetto.player.feature.library.navigation.AlbumDetailKey
import app.curetto.player.feature.library.navigation.ArtistDetailKey
import app.curetto.player.feature.library.navigation.FolderDetailKey
import app.curetto.player.feature.library.navigation.PlaylistDetailKey
import app.curetto.player.feature.player.MiniPlayer
import app.curetto.player.feature.settings.AddonDetailScreen
import app.curetto.player.feature.settings.AddonsScreen
import app.curetto.player.feature.settings.FilterAuditScreen
import app.curetto.player.feature.settings.LyricsManagementScreen
import app.curetto.player.feature.settings.SettingsScreen
import app.curetto.player.feature.settings.navigation.AddonDetailKey
import app.curetto.player.feature.settings.navigation.AddonsKey
import app.curetto.player.feature.settings.navigation.FilterAuditKey
import app.curetto.player.feature.settings.navigation.LyricsManagementKey
import app.curetto.player.feature.stats.StatsScreen
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The app shell entry: a Material 3 [NavigationSuiteScaffold] for the Library / Stats / Settings
 * destinations around a Navigation 3 [NavDisplay]. [ListDetailSceneStrategy] arranges the
 * library entries in the adaptive Material 3 ListDetailPaneScaffold when the window is wide
 * enough, and the default single-pane strategy handles compact layouts.
 *
 * Now Playing used to be a hand-rolled overlay hosted here; it is now the [NowPlayingKey] root
 * entry rendered by [NowPlayingOverlaySceneStrategy]. [rootBackStack] is only read to gate the mini
 * player and the shell semantics while that overlay covers the shell.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun CurettoShell(
    rootViewModel: RootViewModel,
    libraryViewModel: LibraryViewModel,
    rootBackStack: NavBackStack<NavKey>,
    openNowPlayingEvents: StateFlow<Long>,
    openAddonEvents: StateFlow<OpenAddonEvent?>,
    openLibraryDetailEvents: StateFlow<OpenLibraryDetailEvent?>,
    onConsumeLibraryDetailEvent: (Long) -> Unit,
    onOpenNowPlaying: () -> Unit,
    onCloseNowPlaying: () -> Unit
) {
    val currentTrack by rootViewModel.currentTrack.collectAsStateWithLifecycle()
    val isPlaying by rootViewModel.isPlaying.collectAsStateWithLifecycle()
    val openNowPlayingSignal by openNowPlayingEvents.collectAsStateWithLifecycle()
    val openAddonSignal by openAddonEvents.collectAsStateWithLifecycle()
    val openLibraryDetailSignal by openLibraryDetailEvents.collectAsStateWithLifecycle()

    val windowAdaptiveInfo = currentWindowAdaptiveInfoV2()
    val isCompactHeight = !windowAdaptiveInfo.windowSizeClass.isHeightAtLeastBreakpoint(
        WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND
    )
    val navigationSuiteType = if (isCompactHeight) {
        NavigationSuiteType.NavigationRail
    } else {
        NavigationSuiteScaffoldDefaults.navigationSuiteType(windowAdaptiveInfo)
    }
    val listDetailDirective = remember(windowAdaptiveInfo, isCompactHeight) {
        val defaultDirective = calculatePaneScaffoldDirective(windowAdaptiveInfo)
        if (!isCompactHeight) {
            defaultDirective
        } else {
            defaultDirective.copy(
                maxHorizontalPartitions = 1,
                horizontalPartitionSpacerSize = 0.dp
            )
        }
    }
    val listDetailStrategy = rememberListDetailSceneStrategy<NavKey>(
        directive = listDetailDirective
    )
    val isSinglePane = listDetailDirective.maxHorizontalPartitions <= 1
    val currentIsSinglePane by rememberUpdatedState(isSinglePane)
    val libraryBackStack = rememberNavBackStack(LibraryHomeKey)
    val statsBackStack = rememberNavBackStack(StatsHomeKey)
    val settingsBackStack = rememberNavBackStack(SettingsHomeKey)
    var activeDestination by rememberSaveable { mutableStateOf(RootDestination.LIBRARY) }
    val activeBackStack = when (activeDestination) {
        RootDestination.LIBRARY -> libraryBackStack
        RootDestination.STATS -> statsBackStack
        RootDestination.SETTINGS -> settingsBackStack
    }
    val context = LocalContext.current
    val activity = LocalActivity.current
    val isNowPlayingOpen = rootBackStack.lastOrNull() is NowPlayingKey
    var handledOpenNowPlayingSignal by rememberSaveable { mutableLongStateOf(0L) }
    var handledOpenAddonToken by rememberSaveable { mutableLongStateOf(0L) }
    var handledOpenLibraryDetailToken by remember { mutableLongStateOf(0L) }
    var notificationPrompted by rememberSaveable { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    val selectRoot: (RootDestination) -> Unit = { destination ->
        val destinationStack = when (destination) {
            RootDestination.LIBRARY -> libraryBackStack
            RootDestination.STATS -> statsBackStack
            RootDestination.SETTINGS -> settingsBackStack
        }
        if (destination == activeDestination) {
            while (destinationStack.size > 1) {
                destinationStack.removeLastOrNull()
            }
        } else {
            activeDestination = destination
        }
    }

    LaunchedEffect(isPlaying) {
        if (isPlaying && !notificationPrompted) {
            notificationPrompted = true
            val granted = context.checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val latestCurrentTrack by rememberUpdatedState(currentTrack)
    LaunchedEffect(openNowPlayingSignal) {
        if (openNowPlayingSignal <= handledOpenNowPlayingSignal) return@LaunchedEffect
        val resolvedTrack = withTimeoutOrNull(OPEN_NOW_PLAYING_WAIT_TIMEOUT_MS) {
            snapshotFlow { latestCurrentTrack }.first { it != null }
        }
        handledOpenNowPlayingSignal = openNowPlayingSignal
        if (resolvedTrack != null) {
            onOpenNowPlaying()
        }
    }

    LaunchedEffect(openAddonSignal) {
        val signal = openAddonSignal ?: return@LaunchedEffect
        if (signal.token <= handledOpenAddonToken) return@LaunchedEffect
        handledOpenAddonToken = signal.token
        onCloseNowPlaying()
        while (settingsBackStack.size > 1) {
            settingsBackStack.removeLastOrNull()
        }
        activeDestination = RootDestination.SETTINGS
        settingsBackStack.openAddonDetail(signal.packageName, signal.addonId)
    }

    LaunchedEffect(openLibraryDetailSignal) {
        val signal = openLibraryDetailSignal ?: return@LaunchedEffect
        if (signal.token <= handledOpenLibraryDetailToken) return@LaunchedEffect
        handledOpenLibraryDetailToken = signal.token
        onConsumeLibraryDetailEvent(signal.token)
        onCloseNowPlaying()
        activeDestination = RootDestination.LIBRARY
        val detailKey: NavKey = when (val target = signal.target) {
            is LibraryNavigationTarget.Album -> AlbumDetailKey(target.albumKey)
            is LibraryNavigationTarget.Artist -> ArtistDetailKey(
                artistName = target.artistName,
                albumArtistOnly = target.albumArtistOnly
            )
        }
        libraryBackStack.openDetail(detailKey)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (isNowPlayingOpen) {
                    Modifier.clearAndSetSemantics {}
                } else {
                    Modifier
                }
            )
    ) {
        NavigationSuiteScaffold(
            navigationSuiteType = navigationSuiteType,
            navigationItems = {
                NavigationSuiteItem(
                    selected = activeDestination == RootDestination.LIBRARY,
                    onClick = { selectRoot(RootDestination.LIBRARY) },
                    icon = {
                        Icon(
                            painter = painterResource(
                                DesignR.drawable.ic_library_music_rounded
                            ),
                            contentDescription = null
                        )
                    },
                    label = { Text(stringResource(R.string.nav_library)) },
                    modifier = Modifier.testTag("nav_library_item")
                )
                NavigationSuiteItem(
                    selected = activeDestination == RootDestination.STATS,
                    onClick = { selectRoot(RootDestination.STATS) },
                    icon = {
                        Icon(
                            painter = painterResource(
                                DesignR.drawable.ic_bar_chart_rounded
                            ),
                            contentDescription = null
                        )
                    },
                    label = { Text(stringResource(R.string.nav_stats)) },
                    modifier = Modifier.testTag("nav_stats_item")
                )
                NavigationSuiteItem(
                    selected = activeDestination == RootDestination.SETTINGS,
                    onClick = { selectRoot(RootDestination.SETTINGS) },
                    icon = {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_settings_rounded),
                            contentDescription = null
                        )
                    },
                    label = { Text(stringResource(R.string.nav_settings)) },
                    modifier = Modifier.testTag("nav_settings_item")
                )
            }
        ) {
            val density = LocalDensity.current
            var miniPlayerHeightPx by remember { mutableIntStateOf(0) }
            val miniPlayerPadding = with(density) { miniPlayerHeightPx.toDp() }
            LaunchedEffect(isNowPlayingOpen, currentTrack) {
                if (!isNowPlayingOpen && currentTrack == null) {
                    miniPlayerHeightPx = 0
                }
            }
            val singlePaneStrategy = remember { SinglePaneSceneStrategy<NavKey>() }
            val activeSceneStrategies = remember(listDetailStrategy, singlePaneStrategy) {
                listOf(listDetailStrategy, singlePaneStrategy)
            }
            Box(modifier = Modifier.fillMaxSize()) {
                val entriesForNavigation: (NavKey) -> NavEntry<NavKey> =
                    remember {
                        entryProvider {
                            entry(
                                key = LibraryHomeKey,
                                contentKey = LIBRARY_ROOT_CONTENT_KEY,
                                metadata = ListDetailSceneStrategy.listPane()
                            ) {
                                val animatedScope = if (currentIsSinglePane) {
                                    LocalNavAnimatedContentScope.current
                                } else {
                                    null
                                }
                                CompositionLocalProvider(
                                    LocalAnimatedVisibilityScope provides animatedScope
                                ) {
                                    val inLibrary = activeDestination == RootDestination.LIBRARY
                                    LibraryScreen(
                                        viewModel = libraryViewModel,
                                        atLibraryRoot = inLibrary &&
                                            libraryBackStack.lastOrNull() == LibraryHomeKey &&
                                            rootBackStack.lastOrNull() == ShellKey,
                                        onOpenAlbum = {
                                            libraryBackStack.openDetail(AlbumDetailKey(it))
                                        },
                                        onOpenArtist = { artistName, albumArtistOnly ->
                                            libraryBackStack.openDetail(
                                                ArtistDetailKey(
                                                    artistName = artistName,
                                                    albumArtistOnly = albumArtistOnly
                                                )
                                            )
                                        },
                                        onOpenFolder = {
                                            libraryBackStack.openDetail(FolderDetailKey(it))
                                        },
                                        onOpenPlaylist = {
                                            libraryBackStack.openDetail(PlaylistDetailKey(it))
                                        },
                                        onOpenSettings = {
                                            while (settingsBackStack.size > 1) {
                                                settingsBackStack.removeLastOrNull()
                                            }
                                            activeDestination = RootDestination.SETTINGS
                                        }
                                    )
                                }
                            }
                            entry(
                                key = StatsHomeKey,
                                contentKey = STATS_ROOT_CONTENT_KEY
                            ) {
                                StatsScreen(
                                    onOpenSettings = {
                                        activeDestination = RootDestination.SETTINGS
                                    }
                                )
                            }
                            entry(
                                key = SettingsHomeKey,
                                contentKey = SETTINGS_ROOT_CONTENT_KEY
                            ) {
                                SettingsScreen(
                                    onOpenFilterAudit = {
                                        settingsBackStack.openDetail(FilterAuditKey)
                                    },
                                    onOpenLyricsManagement = {
                                        settingsBackStack.openDetail(LyricsManagementKey)
                                    },
                                    onOpenAddons = {
                                        settingsBackStack.openAddons()
                                    }
                                )
                            }
                            entry<AlbumDetailKey>(
                                metadata = ListDetailSceneStrategy.detailPane()
                            ) { key ->
                                val animatedScope = if (currentIsSinglePane) {
                                    LocalNavAnimatedContentScope.current
                                } else {
                                    null
                                }
                                CompositionLocalProvider(
                                    LocalAnimatedVisibilityScope provides animatedScope
                                ) {
                                    AlbumDetailScreen(
                                        key = key,
                                        onBack = { libraryBackStack.removeLastOrNull() },
                                        onOpenArtist = { artistName, albumArtistOnly ->
                                            libraryBackStack.openDetail(
                                                ArtistDetailKey(
                                                    artistName = artistName,
                                                    albumArtistOnly = albumArtistOnly
                                                )
                                            )
                                        }
                                    )
                                }
                            }
                            entry<ArtistDetailKey>(
                                metadata = ListDetailSceneStrategy.detailPane()
                            ) { key ->
                                ArtistDetailScreen(
                                    key = key,
                                    onBack = { libraryBackStack.removeLastOrNull() },
                                    onOpenAlbum = { albumKey ->
                                        libraryBackStack.openDetail(AlbumDetailKey(albumKey))
                                    },
                                    onOpenArtist = { artistName, albumArtistOnly ->
                                        libraryBackStack.openDetail(
                                            ArtistDetailKey(
                                                artistName = artistName,
                                                albumArtistOnly = albumArtistOnly
                                            )
                                        )
                                    }
                                )
                            }
                            entry<FolderDetailKey>(
                                metadata = ListDetailSceneStrategy.detailPane()
                            ) { key ->
                                FolderDetailScreen(
                                    key = key,
                                    onBack = { libraryBackStack.removeLastOrNull() },
                                    onOpenAlbum = { albumKey ->
                                        libraryBackStack.openDetail(AlbumDetailKey(albumKey))
                                    },
                                    onOpenArtist = { artistName, albumArtistOnly ->
                                        libraryBackStack.openDetail(
                                            ArtistDetailKey(
                                                artistName = artistName,
                                                albumArtistOnly = albumArtistOnly
                                            )
                                        )
                                    }
                                )
                            }
                            entry<PlaylistDetailKey>(
                                metadata = ListDetailSceneStrategy.detailPane()
                            ) { key ->
                                PlaylistDetailScreen(
                                    key = key,
                                    onBack = { libraryBackStack.removeLastOrNull() },
                                    onOpenAlbum = { albumKey ->
                                        libraryBackStack.openDetail(AlbumDetailKey(albumKey))
                                    },
                                    onOpenArtist = { artistName, albumArtistOnly ->
                                        libraryBackStack.openDetail(
                                            ArtistDetailKey(
                                                artistName = artistName,
                                                albumArtistOnly = albumArtistOnly
                                            )
                                        )
                                    }
                                )
                            }
                            entry<FilterAuditKey> {
                                FilterAuditScreen(
                                    onBack = { settingsBackStack.removeLastOrNull() }
                                )
                            }
                            entry<LyricsManagementKey> {
                                LyricsManagementScreen(
                                    onBack = { settingsBackStack.removeLastOrNull() }
                                )
                            }
                            entry(key = AddonsKey) {
                                AddonsScreen(
                                    onBack = { settingsBackStack.removeLastOrNull() },
                                    onOpenAddon = { packageName, addonId ->
                                        settingsBackStack.openAddonDetail(
                                            packageName,
                                            addonId
                                        )
                                    }
                                )
                            }
                            entry<AddonDetailKey> { key ->
                                AddonDetailScreen(
                                    packageName = key.packageName,
                                    addonId = key.addonId,
                                    onBack = { settingsBackStack.removeLastOrNull() }
                                )
                            }
                        }
                    }
                val libraryEntries = rememberDecoratedEntries(
                    libraryBackStack,
                    entriesForNavigation
                )
                val statsEntries = rememberDecoratedEntries(
                    statsBackStack,
                    entriesForNavigation
                )
                val settingsEntries = rememberDecoratedEntries(
                    settingsBackStack,
                    entriesForNavigation
                )
                val activeEntries = when (activeDestination) {
                    RootDestination.LIBRARY -> libraryEntries
                    RootDestination.STATS -> statsEntries
                    RootDestination.SETTINGS -> settingsEntries
                }
                val handleBack: () -> Unit = {
                    when {
                        activeBackStack.size > 1 -> activeBackStack.removeLastOrNull()
                        activeDestination != RootDestination.LIBRARY -> {
                            activeDestination = RootDestination.LIBRARY
                        }
                        else -> activity?.finish()
                    }
                }
                SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
                    CompositionLocalProvider(
                        LocalMiniPlayerPadding provides miniPlayerPadding,
                        LocalSharedTransitionScope provides this@SharedTransitionLayout
                    ) {
                        NavDisplay<NavKey>(
                            entries = activeEntries,
                            onBack = handleBack,
                            sceneStrategies = activeSceneStrategies,
                            transitionSpec = {
                                when {
                                    targetState.endsAtRootDestination() ->
                                        tabSwitchTransition()
                                    else -> pushTransition()
                                }
                            },
                            popTransitionSpec = { popTransition() },
                            predictivePopTransitionSpec = { popTransition() },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .onSizeChanged { size ->
                            // The pill is not composed while Now Playing covers it; keep
                            // the measured height so the content below does not reflow.
                            if (!isNowPlayingOpen) {
                                miniPlayerHeightPx = size.height
                            }
                        }
                ) {
                    if (!isNowPlayingOpen) {
                        ShellMiniPlayer(
                            rootViewModel = rootViewModel,
                            onExpand = onOpenNowPlaying,
                            compactHeight = isCompactHeight,
                            modifier = Modifier.testTag("mini_player")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShellMiniPlayer(
    rootViewModel: RootViewModel,
    onExpand: () -> Unit,
    compactHeight: Boolean,
    modifier: Modifier = Modifier
) {
    val playbackState by rootViewModel.playbackState.collectAsStateWithLifecycle()
    MiniPlayer(
        state = playbackState,
        onExpand = onExpand,
        onTogglePlayPause = rootViewModel::togglePlayPause,
        onSkipNext = rootViewModel::skipNext,
        compactHeight = compactHeight,
        modifier = modifier
    )
}

private enum class RootDestination {
    LIBRARY,
    STATS,
    SETTINGS
}

private const val LIBRARY_ROOT_CONTENT_KEY = "root:library"
private const val STATS_ROOT_CONTENT_KEY = "root:stats"
private const val SETTINGS_ROOT_CONTENT_KEY = "root:settings"

private val ROOT_CONTENT_KEYS: Set<Any> = setOf(
    LIBRARY_ROOT_CONTENT_KEY,
    STATS_ROOT_CONTENT_KEY,
    SETTINGS_ROOT_CONTENT_KEY
)

private fun NavBackStack<NavKey>.openDetail(key: NavKey) {
    if (lastOrNull() == key) return
    while (lastOrNull()?.isDetailKey() == true) {
        removeAt(lastIndex)
    }
    add(key)
}

private fun NavBackStack<NavKey>.openAddons() {
    while (lastOrNull()?.isDetailKey() == true) {
        removeAt(lastIndex)
    }
    if (lastOrNull() !is AddonsKey) {
        add(AddonsKey)
    }
}

private fun NavBackStack<NavKey>.openAddonDetail(packageName: String, addonId: String) {
    val current = lastOrNull()
    if (current is AddonDetailKey &&
        current.packageName == packageName &&
        current.addonId == addonId
    ) {
        return
    }
    openAddons()
    add(AddonDetailKey(packageName, addonId))
}

private const val OPEN_NOW_PLAYING_WAIT_TIMEOUT_MS = 2_000L

private fun NavKey.isDetailKey(): Boolean = this is AlbumDetailKey ||
    this is ArtistDetailKey ||
    this is FolderDetailKey ||
    this is PlaylistDetailKey ||
    this is FilterAuditKey ||
    this is LyricsManagementKey ||
    this is AddonDetailKey

private fun Scene<NavKey>.endsAtRootDestination(): Boolean {
    val contentKey = entries.lastOrNull()?.contentKey ?: return false
    return contentKey in ROOT_CONTENT_KEYS
}

private fun AnimatedContentTransitionScope<Scene<NavKey>>.tabSwitchTransition(): ContentTransform =
    fadeIn(tween(220)) togetherWith fadeOut(tween(160))

private fun AnimatedContentTransitionScope<Scene<NavKey>>.pushTransition(): ContentTransform = (
    slideIntoContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.Start,
        animationSpec = tween(320)
    ) + fadeIn(tween(220))
    ) togetherWith
    (
        slideOutOfContainer(
            towards = AnimatedContentTransitionScope.SlideDirection.Start,
            animationSpec = tween(320)
        ) + fadeOut(tween(160))
        )

private fun AnimatedContentTransitionScope<Scene<NavKey>>.popTransition(): ContentTransform = (
    slideIntoContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.End,
        animationSpec = tween(320)
    ) + fadeIn(tween(220))
    ) togetherWith
    (
        slideOutOfContainer(
            towards = AnimatedContentTransitionScope.SlideDirection.End,
            animationSpec = tween(320)
        ) + fadeOut(tween(160))
        )
