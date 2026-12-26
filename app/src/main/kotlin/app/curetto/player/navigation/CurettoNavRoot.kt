package app.curetto.player.navigation

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigation3.rememberListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.ui.NavDisplay
import androidx.window.core.layout.WindowSizeClass
import app.curetto.player.R
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.image.AudioArtwork
import app.curetto.player.core.designsystem.theme.CurettoTheme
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
import app.curetto.player.feature.player.NowPlayingScreen
import app.curetto.player.feature.settings.AddonDetailScreen
import app.curetto.player.feature.settings.AddonsScreen
import app.curetto.player.feature.settings.FilterAuditScreen
import app.curetto.player.feature.settings.SettingsScreen
import app.curetto.player.feature.settings.navigation.AddonDetailKey
import app.curetto.player.feature.settings.navigation.AddonsKey
import app.curetto.player.feature.settings.navigation.FilterAuditKey
import app.curetto.player.feature.stats.StatsScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/** One-shot request to open a specific add-on in Settings, produced by an external intent. */
data class OpenAddonEvent(val token: Long, val packageName: String, val addonId: String)

@Serializable
data object LibraryHomeKey : NavKey

@Serializable
data object StatsHomeKey : NavKey

@Serializable
data object SettingsHomeKey : NavKey

/**
 * App shell: a Material 3 [NavigationSuiteScaffold] for the Library / Stats / Settings
 * destinations around a Navigation 3 [NavDisplay]. [ListDetailSceneStrategy] arranges the
 * library entries in the adaptive Material 3 ListDetailPaneScaffold when the window is wide
 * enough, and the default single-pane strategy handles compact layouts.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun CurettoNavRoot(
    openNowPlayingEvents: StateFlow<Long>,
    openAddonEvents: StateFlow<OpenAddonEvent?>
) {
    val rootViewModel: RootViewModel = hiltViewModel()
    // Hoist the library state to the activity so tab switches and returning from Now Playing
    // reuse warm lists instead of rebuilding the library data on every visit.
    val libraryViewModel: LibraryViewModel = hiltViewModel()
    val currentTrack by rootViewModel.currentTrack.collectAsStateWithLifecycle()
    val isPlaying by rootViewModel.isPlaying.collectAsStateWithLifecycle()
    val preferences by rootViewModel.preferences.collectAsStateWithLifecycle()
    val openNowPlayingSignal by openNowPlayingEvents.collectAsStateWithLifecycle()
    val openAddonSignal by openAddonEvents.collectAsStateWithLifecycle()

    val artwork = currentTrack?.let { track ->
        AudioArtwork(contentUri = track.contentUri, albumKey = track.albumKey)
    }

    CurettoTheme(
        artwork = artwork,
        artworkColorMode = preferences.artworkColorMode
    ) {
        val windowAdaptiveInfo = currentWindowAdaptiveInfoV2()
        val listDetailDirective = remember(windowAdaptiveInfo) {
            val defaultDirective = calculatePaneScaffoldDirective(windowAdaptiveInfo)
            val hasMediumHeight = windowAdaptiveInfo.windowSizeClass.isHeightAtLeastBreakpoint(
                WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND
            )
            if (hasMediumHeight) {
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
        val activity = context.findActivity()
        var isNowPlayingOpen by rememberSaveable { mutableStateOf(false) }
        var handledOpenNowPlayingSignal by rememberSaveable { mutableLongStateOf(0L) }
        var handledOpenAddonToken by rememberSaveable { mutableLongStateOf(0L) }
        var notificationPrompted by rememberSaveable { mutableStateOf(false) }
        val notificationPermissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { }
        val openNowPlaying: () -> Unit = { isNowPlayingOpen = true }
        var predictiveBackProgress by remember { mutableFloatStateOf(0f) }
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
            if (
                isPlaying &&
                !notificationPrompted &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            ) {
                notificationPrompted = true
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }

        LaunchedEffect(openNowPlayingSignal, currentTrack) {
            if (openNowPlayingSignal > handledOpenNowPlayingSignal && currentTrack != null) {
                handledOpenNowPlayingSignal = openNowPlayingSignal
                isNowPlayingOpen = true
            }
        }

        LaunchedEffect(openAddonSignal) {
            isNowPlayingOpen = false
            val signal = openAddonSignal ?: return@LaunchedEffect
            if (signal.token <= handledOpenAddonToken) return@LaunchedEffect
            handledOpenAddonToken = signal.token
            while (settingsBackStack.size > 1) {
                settingsBackStack.removeLastOrNull()
            }
            activeDestination = RootDestination.SETTINGS
            settingsBackStack.openAddonDetail(signal.packageName, signal.addonId)
        }

        LaunchedEffect(isNowPlayingOpen) {
            if (isNowPlayingOpen) predictiveBackProgress = 0f
        }

        Box(modifier = Modifier.fillMaxSize()) {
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
                    },
                    modifier = if (isNowPlayingOpen) {
                        Modifier.clearAndSetSemantics {}
                    } else {
                        Modifier
                    }
                ) {
                    val density = LocalDensity.current
                    var miniPlayerHeightPx by remember { mutableIntStateOf(0) }
                    val miniPlayerPadding = with(density) { miniPlayerHeightPx.toDp() }
                    Box(modifier = Modifier.fillMaxSize()) {
                        val entriesForNavigation: (NavKey) -> NavEntry<NavKey> = entryProvider {
                            entry(
                                key = LibraryHomeKey,
                                contentKey = LIBRARY_ROOT_CONTENT_KEY,
                                metadata = ListDetailSceneStrategy.listPane()
                            ) {
                                LibraryScreen(
                                    viewModel = libraryViewModel,
                                    onOpenAlbum = {
                                        libraryBackStack.openDetail(AlbumDetailKey(it))
                                    },
                                    onOpenArtist = {
                                        libraryBackStack.openDetail(ArtistDetailKey(it))
                                    },
                                    onOpenFolder = {
                                        libraryBackStack.openDetail(FolderDetailKey(it))
                                    },
                                    onOpenPlaylist = {
                                        libraryBackStack.openDetail(PlaylistDetailKey(it))
                                    },
                                    onOpenSettings = {
                                        activeDestination = RootDestination.SETTINGS
                                    }
                                )
                            }
                            entry(
                                key = StatsHomeKey,
                                contentKey = STATS_ROOT_CONTENT_KEY
                            ) {
                                StatsScreen()
                            }
                            entry(
                                key = SettingsHomeKey,
                                contentKey = SETTINGS_ROOT_CONTENT_KEY
                            ) {
                                SettingsScreen(
                                    onOpenFilterAudit = {
                                        settingsBackStack.openDetail(FilterAuditKey)
                                    },
                                    onOpenAddons = {
                                        settingsBackStack.openAddons()
                                    }
                                )
                            }
                            entry<AlbumDetailKey>(
                                metadata = ListDetailSceneStrategy.detailPane()
                            ) { key ->
                                AlbumDetailScreen(
                                    key = key,
                                    onBack = { libraryBackStack.removeLastOrNull() },
                                    onOpenArtist = {
                                        libraryBackStack.openDetail(ArtistDetailKey(it))
                                    }
                                )
                            }
                            entry<ArtistDetailKey>(
                                metadata = ListDetailSceneStrategy.detailPane()
                            ) { key ->
                                ArtistDetailScreen(
                                    key = key,
                                    onBack = { libraryBackStack.removeLastOrNull() }
                                )
                            }
                            entry<FolderDetailKey>(
                                metadata = ListDetailSceneStrategy.detailPane()
                            ) { key ->
                                FolderDetailScreen(
                                    key = key,
                                    onBack = { libraryBackStack.removeLastOrNull() }
                                )
                            }
                            entry<PlaylistDetailKey>(
                                metadata = ListDetailSceneStrategy.detailPane()
                            ) { key ->
                                PlaylistDetailScreen(
                                    key = key,
                                    onBack = { libraryBackStack.removeLastOrNull() }
                                )
                            }
                            entry<FilterAuditKey> {
                                FilterAuditScreen(
                                    onBack = { settingsBackStack.removeLastOrNull() }
                                )
                            }
                            entry(key = AddonsKey) {
                                AddonsScreen(
                                    onBack = { settingsBackStack.removeLastOrNull() },
                                    onOpenAddon = { packageName, addonId ->
                                        settingsBackStack.openAddonDetail(packageName, addonId)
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
                        CompositionLocalProvider(
                            LocalMiniPlayerPadding provides miniPlayerPadding
                        ) {
                            NavDisplay<NavKey>(
                                entries = activeEntries,
                                onBack = handleBack,
                                sceneStrategies = listOf(
                                    listDetailStrategy,
                                    SinglePaneSceneStrategy<NavKey>()
                                ),
                                transitionSpec = {
                                    when {
                                        targetState.endsAtRootDestination() -> tabSwitchTransition()
                                        else -> pushTransition()
                                    }
                                },
                                popTransitionSpec = { popTransition() },
                                predictivePopTransitionSpec = { popTransition() },
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .onSizeChanged { size -> miniPlayerHeightPx = size.height }
                        ) {
                            MiniPlayer(
                                onExpand = openNowPlaying,
                                modifier = Modifier
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                                    .testTag("mini_player")
                            )
                        }
                    }
                }
            }

            PredictiveBackHandler(enabled = isNowPlayingOpen) { progressFlow ->
                try {
                    progressFlow.collect { event ->
                        predictiveBackProgress = event.progress
                    }
                    isNowPlayingOpen = false
                } catch (_: CancellationException) {
                    predictiveBackProgress = 0f
                }
            }

            AnimatedVisibility(
                visible = isNowPlayingOpen,
                enter = slideInVertically(
                    animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing)
                ) { fullHeight -> fullHeight },
                exit = slideOutVertically(
                    animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
                ) { fullHeight -> fullHeight },
                modifier = Modifier.fillMaxSize()
            ) {
                val containerHeightPx = remember { mutableIntStateOf(0) }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { containerHeightPx.intValue = it.height }
                        .graphicsLayer {
                            translationY =
                                predictiveBackProgress * containerHeightPx.intValue * 0.2f
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent().changes.forEach { it.consume() }
                                    }
                                }
                            }
                    )
                    NowPlayingScreen(
                        onCollapse = { isNowPlayingOpen = false },
                        isPresented = isNowPlayingOpen
                    )
                }
            }
        }
    }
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

@Composable
private fun rememberDecoratedEntries(
    backStack: NavBackStack<NavKey>,
    entryProvider: (NavKey) -> NavEntry<NavKey>
): List<NavEntry<NavKey>> {
    val decorators = listOf(
        rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
        rememberViewModelStoreNavEntryDecorator<NavKey>()
    )
    return rememberDecoratedNavEntries(
        backStack = backStack,
        entryDecorators = decorators,
        entryProvider = entryProvider
    )
}

private fun NavBackStack<NavKey>.openDetail(key: NavKey) {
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
    openAddons()
    val current = lastOrNull()
    if (current is AddonDetailKey &&
        current.packageName == packageName &&
        current.addonId == addonId
    ) {
        return
    }
    add(AddonDetailKey(packageName, addonId))
}

private fun NavKey.isDetailKey(): Boolean = this is AlbumDetailKey ||
    this is ArtistDetailKey ||
    this is FolderDetailKey ||
    this is PlaylistDetailKey ||
    this is FilterAuditKey ||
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

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
