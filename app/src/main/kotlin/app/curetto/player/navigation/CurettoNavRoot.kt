package app.curetto.player.navigation

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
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
import androidx.navigation3.scene.rememberNavigationEventState
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEventTransitionState.InProgress
import androidx.navigationevent.compose.NavigationBackHandler
import app.curetto.player.core.designsystem.image.AudioArtwork
import app.curetto.player.core.designsystem.theme.CurettoTheme
import app.curetto.player.core.model.AppThemeMode
import app.curetto.player.feature.library.LibraryViewModel
import app.curetto.player.feature.player.NowPlayingScreen
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal sealed interface LibraryNavigationTarget {
    data class Album(val albumKey: String) : LibraryNavigationTarget
    data class Artist(val artistName: String, val albumArtistOnly: Boolean) :
        LibraryNavigationTarget
}

internal data class OpenLibraryDetailEvent(val token: Long, val target: LibraryNavigationTarget)

/**
 * App root: a Navigation 3 [NavDisplay] that owns the shell and the Now Playing sheet.
 *
 * [NavDisplay] is deliberately hoisted above
 * [androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold] (which lives inside
 * the [ShellKey] entry) because an [androidx.navigation3.scene.OverlayScene] is rendered inside the
 * [NavDisplay] layout node; only from that position can Now Playing cover the navigation rail.
 * Predictive back for Now Playing is owned by [NavigationBackHandler], which is composed after
 * [NavDisplay] so it registers last and therefore wins over the shell's own back handler while the
 * sheet is open.
 */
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
    val preferences by rootViewModel.preferences.collectAsStateWithLifecycle()

    val artwork = currentTrack?.let { track ->
        AudioArtwork(contentUri = track.contentUri, albumKey = track.albumKey)
    }

    val darkTheme = when (preferences.themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }

    CurettoTheme(
        artwork = artwork,
        artworkColorMode = preferences.artworkColorMode,
        darkTheme = darkTheme
    ) {
        WindowAppearanceSync(darkTheme = darkTheme)

        val rootBackStack = rememberNavBackStack(ShellKey)
        val isNowPlayingOpen = rootBackStack.lastOrNull() is NowPlayingKey
        var isNowPlayingLyricsExpanded by rememberSaveable { mutableStateOf(false) }
        val setNowPlayingLyricsExpanded: (Boolean) -> Unit = remember {
            { expanded: Boolean -> isNowPlayingLyricsExpanded = expanded }
        }
        val currentIsNowPlayingOpen by rememberUpdatedState(isNowPlayingOpen)
        val currentIsLyricsExpanded by rememberUpdatedState(isNowPlayingLyricsExpanded)
        val skipNextNowPlayingEnter = remember { mutableStateOf(isNowPlayingOpen) }
        // Keeps the last gesture progress across back completion so onRemove() starts from the
        // gesture offset; reset on cancel, lyrics collapse, exit hand-off, and reopen.
        val predictiveBackProgress = remember { mutableFloatStateOf(0f) }
        val openNowPlaying: () -> Unit = {
            if (rootBackStack.lastOrNull() !is NowPlayingKey) {
                predictiveBackProgress.floatValue = 0f
                rootBackStack.add(NowPlayingKey)
            }
        }
        val closeNowPlaying: () -> Unit = {
            isNowPlayingLyricsExpanded = false
            if (rootBackStack.lastOrNull() is NowPlayingKey) rootBackStack.removeLastOrNull()
        }
        val openLibraryDetailEvents = remember { MutableStateFlow<OpenLibraryDetailEvent?>(null) }
        val libraryNavToken = remember { AtomicLong(0L) }
        val consumeLibraryDetailEvent: (Long) -> Unit = remember(openLibraryDetailEvents) {
            { token ->
                if (openLibraryDetailEvents.value?.token == token) {
                    openLibraryDetailEvents.value = null
                }
            }
        }
        val openLibraryDetailFromPlayer: (LibraryNavigationTarget) -> Unit = { target ->
            closeNowPlaying()
            openLibraryDetailEvents.value = OpenLibraryDetailEvent(
                token = libraryNavToken.incrementAndGet(),
                target = target
            )
        }
        val handleNowPlayingBack: () -> Unit = {
            if (isNowPlayingLyricsExpanded) {
                predictiveBackProgress.floatValue = 0f
                isNowPlayingLyricsExpanded = false
            } else {
                closeNowPlaying()
            }
        }

        val rootEntryProvider: (NavKey) -> NavEntry<NavKey> = remember {
            entryProvider {
                entry(key = ShellKey, contentKey = SHELL_CONTENT_KEY) {
                    CurettoShell(
                        rootViewModel = rootViewModel,
                        libraryViewModel = libraryViewModel,
                        rootBackStack = rootBackStack,
                        openNowPlayingEvents = openNowPlayingEvents,
                        openAddonEvents = openAddonEvents,
                        openLibraryDetailEvents = openLibraryDetailEvents,
                        onConsumeLibraryDetailEvent = consumeLibraryDetailEvent,
                        onOpenNowPlaying = openNowPlaying,
                        onCloseNowPlaying = closeNowPlaying
                    )
                }
                entry(key = NowPlayingKey, contentKey = NOW_PLAYING_CONTENT_KEY) {
                    NowPlayingScreen(
                        onCollapse = closeNowPlaying,
                        isPresented = rootBackStack.lastOrNull() is NowPlayingKey,
                        isLyricsExpanded = isNowPlayingLyricsExpanded,
                        onLyricsExpandedChange = setNowPlayingLyricsExpanded,
                        onOpenAlbum = { albumKey ->
                            openLibraryDetailFromPlayer(LibraryNavigationTarget.Album(albumKey))
                        },
                        onOpenArtist = { artistName, albumArtistOnly ->
                            openLibraryDetailFromPlayer(
                                LibraryNavigationTarget.Artist(
                                    artistName = artistName,
                                    albumArtistOnly = albumArtistOnly
                                )
                            )
                        }
                    )
                }
            }
        }
        val rootEntries = rememberDecoratedEntries(
            backStack = rootBackStack,
            entryProvider = rootEntryProvider
        )
        val nowPlayingStrategy = remember {
            NowPlayingOverlaySceneStrategy(
                predictiveBackProgress = predictiveBackProgress,
                skipNextEnter = skipNextNowPlayingEnter
            )
        }
        val rootSceneStrategies = remember(nowPlayingStrategy) { listOf(nowPlayingStrategy) }
        val sceneState = rememberSceneState(
            entries = rootEntries,
            sceneStrategies = rootSceneStrategies,
            onBack = handleNowPlayingBack
        )
        val navigationEventState = rememberNavigationEventState(sceneState)

        LaunchedEffect(isNowPlayingOpen) {
            if (isNowPlayingOpen) {
                predictiveBackProgress.floatValue = 0f
            } else {
                isNowPlayingLyricsExpanded = false
            }
        }
        // Read the gesture off the composition: the sheet translates through a graphicsLayer that
        // reads this state at draw time, so a swipe never recomposes the shell or the player.
        LaunchedEffect(navigationEventState) {
            snapshotFlow { navigationEventState.transitionState }
                .collect { transition ->
                    if (
                        transition is InProgress &&
                        currentIsNowPlayingOpen &&
                        !currentIsLyricsExpanded
                    ) {
                        predictiveBackProgress.floatValue = transition.latestEvent.progress
                    }
                }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            NavDisplay(
                sceneState = sceneState,
                navigationEventState = navigationEventState,
                modifier = Modifier.fillMaxSize()
            )
            // Composed after NavDisplay on purpose: NavigationEventDispatcher checks the most
            // recently registered enabled handler first, so this one has to be registered after the
            // shell's own handler to take over while Now Playing covers it.
            NavigationBackHandler(
                state = navigationEventState,
                isBackEnabled = isNowPlayingOpen,
                onBackCancelled = { predictiveBackProgress.floatValue = 0f },
                onBackCompleted = handleNowPlayingBack
            )
        }
    }
}

@Composable
internal fun rememberDecoratedEntries(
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
