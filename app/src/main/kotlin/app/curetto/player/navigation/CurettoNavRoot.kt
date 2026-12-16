package app.curetto.player.navigation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigation3.rememberListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.rememberNavigationSuiteScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.ui.NavDisplay
import app.curetto.player.R
import app.curetto.player.core.designsystem.image.AudioArtwork
import app.curetto.player.core.designsystem.theme.CurettoTheme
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
import app.curetto.player.feature.player.navigation.NowPlayingKey
import app.curetto.player.feature.settings.FilterAuditScreen
import app.curetto.player.feature.settings.SettingsScreen
import app.curetto.player.feature.settings.navigation.FilterAuditKey
import app.curetto.player.feature.stats.StatsScreen
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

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
fun CurettoNavRoot(openNowPlayingEvents: StateFlow<Long>) {
    val rootViewModel: RootViewModel = hiltViewModel()
    // Hoist the library state to the activity so tab switches and returning from Now Playing
    // reuse warm lists instead of rebuilding the library data on every visit.
    val libraryViewModel: LibraryViewModel = hiltViewModel()
    val currentTrack by rootViewModel.currentTrack.collectAsStateWithLifecycle()
    val preferences by rootViewModel.preferences.collectAsStateWithLifecycle()
    val openNowPlayingSignal by openNowPlayingEvents.collectAsStateWithLifecycle()

    val artwork = currentTrack?.let { track ->
        AudioArtwork(contentUri = track.contentUri, albumKey = track.albumKey)
    }

    CurettoTheme(
        artwork = artwork,
        artworkColorMode = preferences.artworkColorMode
    ) {
        val backStack = rememberNavBackStack(LibraryHomeKey)
        val activity = LocalContext.current.findActivity()
        val navigationState = rememberNavigationSuiteScaffoldState()
        val nowPlaying = backStack.lastOrNull() is NowPlayingKey
        val selectedRoot = backStack.firstOrNull { key ->
            key is LibraryHomeKey || key is StatsHomeKey || key is SettingsHomeKey
        }
        var handledOpenNowPlayingSignal by rememberSaveable { mutableStateOf(0L) }

        LaunchedEffect(openNowPlayingSignal, currentTrack) {
            if (openNowPlayingSignal > handledOpenNowPlayingSignal && currentTrack != null) {
                handledOpenNowPlayingSignal = openNowPlayingSignal
                if (backStack.lastOrNull() !is NowPlayingKey) {
                    backStack.add(NowPlayingKey)
                }
            }
        }

        LaunchedEffect(nowPlaying) {
            if (nowPlaying) {
                navigationState.hide()
            } else {
                navigationState.show()
            }
        }

        NavigationSuiteScaffold(
            navigationItems = {
                NavigationSuiteItem(
                    selected = selectedRoot is LibraryHomeKey,
                    onClick = { backStack.switchToRoot(LibraryHomeKey) },
                    icon = { Icon(Icons.Rounded.LibraryMusic, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_library)) }
                )
                NavigationSuiteItem(
                    selected = selectedRoot is StatsHomeKey,
                    onClick = { backStack.switchToRoot(StatsHomeKey) },
                    icon = { Icon(Icons.Rounded.BarChart, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_stats)) }
                )
                NavigationSuiteItem(
                    selected = selectedRoot is SettingsHomeKey,
                    onClick = { backStack.switchToRoot(SettingsHomeKey) },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_settings)) }
                )
            },
            state = navigationState
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                NavDisplay<NavKey>(
                    backStack = backStack,
                    onBack = {
                        if (backStack.size > 1) {
                            backStack.removeLastOrNull()
                        } else {
                            activity?.finish()
                        }
                    },
                    entryDecorators = listOf(
                        rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
                        rememberViewModelStoreNavEntryDecorator<NavKey>()
                    ),
                    sceneStrategies = listOf(
                        rememberListDetailSceneStrategy<NavKey>(),
                        SinglePaneSceneStrategy<NavKey>()
                    ),
                    entryProvider = entryProvider {
                        entry<LibraryHomeKey>(
                            metadata = ListDetailSceneStrategy.listPane()
                        ) {
                            LibraryScreen(
                                viewModel = libraryViewModel,
                                onOpenAlbum = { backStack.openLibraryDetail(AlbumDetailKey(it)) },
                                onOpenArtist = {
                                    backStack.openLibraryDetail(ArtistDetailKey(it))
                                },
                                onOpenFolder = {
                                    backStack.openLibraryDetail(FolderDetailKey(it))
                                },
                                onOpenPlaylist = {
                                    backStack.openLibraryDetail(PlaylistDetailKey(it))
                                },
                                onOpenSettings = { backStack.switchToRoot(SettingsHomeKey) }
                            )
                        }
                        entry<StatsHomeKey> {
                            StatsScreen()
                        }
                        entry<SettingsHomeKey> {
                            SettingsScreen(
                                onOpenFilterAudit = {
                                    backStack.openLibraryDetail(FilterAuditKey)
                                }
                            )
                        }
                        entry<AlbumDetailKey>(
                            metadata = ListDetailSceneStrategy.detailPane()
                        ) { key ->
                            AlbumDetailScreen(
                                key = key,
                                onBack = { backStack.removeLastOrNull() },
                                onOpenArtist = {
                                    backStack.openLibraryDetail(ArtistDetailKey(it))
                                }
                            )
                        }
                        entry<ArtistDetailKey>(
                            metadata = ListDetailSceneStrategy.detailPane()
                        ) { key ->
                            ArtistDetailScreen(
                                key = key,
                                onBack = { backStack.removeLastOrNull() }
                            )
                        }
                        entry<FolderDetailKey>(
                            metadata = ListDetailSceneStrategy.detailPane()
                        ) { key ->
                            FolderDetailScreen(
                                key = key,
                                onBack = { backStack.removeLastOrNull() }
                            )
                        }
                        entry<PlaylistDetailKey>(
                            metadata = ListDetailSceneStrategy.detailPane()
                        ) { key ->
                            PlaylistDetailScreen(
                                key = key,
                                onBack = { backStack.removeLastOrNull() }
                            )
                        }
                        entry<FilterAuditKey> {
                            FilterAuditScreen(
                                onBack = { backStack.removeLastOrNull() }
                            )
                        }
                        entry<NowPlayingKey> {
                            NowPlayingScreen(
                                onCollapse = { backStack.removeLastOrNull() }
                            )
                        }
                    }
                )

                if (!nowPlaying) {
                    MiniPlayer(
                        onExpand = { backStack.add(NowPlayingKey) },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}

private fun NavBackStack<NavKey>.switchToRoot(key: NavKey) {
    if (size == 1 && firstOrNull() == key) return
    clear()
    add(key)
}

private fun NavBackStack<NavKey>.openLibraryDetail(key: NavKey) {
    while (lastOrNull()?.isLibraryDetailKey() == true) {
        removeAt(lastIndex)
    }
    add(key)
}

private fun NavKey.isLibraryDetailKey(): Boolean = this is AlbumDetailKey ||
    this is ArtistDetailKey ||
    this is FolderDetailKey ||
    this is PlaylistDetailKey

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
