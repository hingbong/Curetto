package app.curetto.player.feature.library

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.window.core.layout.WindowSizeClass
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.CurettoSnackbarHost
import app.curetto.player.core.designsystem.text.resolve
import app.curetto.player.core.model.ScanProgress
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.feature.library.components.AddToPlaylistDialog

/**
 * Top-level library destination with chips for songs, albums, artists, album artists, folders,
 * playlists and genres.
 *
 * The app root is expected to show this as the list pane of a Nav3 list-detail scene and open the
 * detail screens for the keys built from these callbacks.
 */
@Composable
fun LibraryScreen(
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: LibraryViewModel,
    modifier: Modifier = Modifier
) {
    val libraryEmpty by viewModel.libraryEmpty.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val scanProgress by viewModel.scanProgress.collectAsStateWithLifecycle()
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val currentPlayingFileId by viewModel.currentPlayingFileId.collectAsStateWithLifecycle()
    val locateRequest by viewModel.locateRequest.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableStateOf(LibraryTab.SONGS) }
    var addToPlaylistTarget by remember { mutableStateOf<TrackSummary?>(null) }
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val tabStateHolder = rememberSaveableStateHolder()
    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message.resolve(context))
        }
    }
    val gridMinSize = preferences.gridDensity.gridCellMinSize()
    val windowSizeClass = currentWindowAdaptiveInfoV2().windowSizeClass
    val isCompactHeight = !windowSizeClass.isHeightAtLeastBreakpoint(
        WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND
    )

    Scaffold(
        modifier = modifier,
        snackbarHost = { CurettoSnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isCompactHeight) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.library_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    LibrarySearchField(
                        query = query,
                        onQueryChange = viewModel::onQueryChange,
                        modifier = Modifier.weight(1f)
                    )
                    if (currentPlayingFileId != null) {
                        IconButton(
                            onClick = {
                                selectedTab = LibraryTab.SONGS
                                viewModel.requestLocateCurrentTrack()
                            }
                        ) {
                            Icon(
                                painter = painterResource(DesignR.drawable.ic_my_location_rounded),
                                contentDescription = stringResource(
                                    R.string.library_locate_current_playing
                                )
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.library_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f)
                    )
                    if (currentPlayingFileId != null) {
                        FilledTonalButton(
                            onClick = {
                                selectedTab = LibraryTab.SONGS
                                viewModel.requestLocateCurrentTrack()
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                painter = painterResource(
                                    DesignR.drawable.ic_my_location_rounded
                                ),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.library_locate_current_playing),
                                modifier = Modifier.padding(start = 6.dp)
                            )
                        }
                    }
                }
                LibrarySearchField(
                    query = query,
                    onQueryChange = viewModel::onQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            LibraryTabChips(
                selected = selectedTab,
                onSelect = { selectedTab = it },
                compactHeight = isCompactHeight
            )
            Box(modifier = Modifier.fillMaxSize()) {
                if (libraryEmpty) {
                    EmptyLibraryCard(
                        scanProgress = scanProgress,
                        onTriggerScan = viewModel::triggerScan,
                        onOpenSettings = onOpenSettings,
                        onPermissionGranted = viewModel::onPermissionGranted,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp)
                    )
                } else {
                    AnimatedContent(
                        targetState = selectedTab,
                        transitionSpec = {
                            fadeIn(tween(180)) togetherWith fadeOut(tween(120))
                        },
                        label = "libraryTab",
                        modifier = Modifier.fillMaxSize()
                    ) { targetTab ->
                        when (targetTab) {
                            LibraryTab.SONGS -> tabStateHolder.SaveableStateProvider(
                                targetTab.name
                            ) {
                                val pagedTracks = viewModel.pagedTracks.collectAsLazyPagingItems()
                                val sectionStarts by
                                    viewModel.sectionStarts.collectAsStateWithLifecycle()
                                SongsTab(
                                    pagingItems = pagedTracks,
                                    sectionStarts = sectionStarts,
                                    query = query,
                                    currentPlayingFileId = currentPlayingFileId,
                                    locateRequest = locateRequest,
                                    onLocateConsumed = viewModel::consumeLocateRequest,
                                    onPlay = { track -> viewModel.playAt(track) },
                                    onPlayAll = viewModel::playAll,
                                    onPlayRandom = { viewModel.playRandom(smartPick = false) },
                                    onSmartPick = { viewModel.playRandom(smartPick = true) },
                                    sortField = preferences.trackSortField,
                                    sortDirection = preferences.trackSortDirection,
                                    onSortSelect = viewModel::setTrackSort,
                                    onEnqueueNext = viewModel::enqueueNext,
                                    onAddToPlaylist = { track -> addToPlaylistTarget = track },
                                    isCompactHeight = isCompactHeight
                                )
                            }
                            LibraryTab.ALBUMS -> tabStateHolder.SaveableStateProvider(
                                targetTab.name
                            ) {
                                val albums by viewModel.albums.collectAsStateWithLifecycle()
                                AlbumsTab(
                                    albums = albums,
                                    query = query,
                                    gridMinSize = gridMinSize,
                                    gridDensity = preferences.gridDensity,
                                    sortField = preferences.albumSortField,
                                    sortDirection = preferences.albumSortDirection,
                                    onSortSelect = viewModel::setAlbumSort,
                                    onOpenAlbum = onOpenAlbum
                                )
                            }
                            LibraryTab.ARTISTS -> tabStateHolder.SaveableStateProvider(
                                targetTab.name
                            ) {
                                val artists by viewModel.artists.collectAsStateWithLifecycle()
                                ArtistsTab(
                                    artists = artists,
                                    query = query,
                                    gridMinSize = gridMinSize,
                                    gridDensity = preferences.gridDensity,
                                    sortField = preferences.artistSortField,
                                    sortDirection = preferences.artistSortDirection,
                                    onSortSelect = viewModel::setArtistSort,
                                    onOpenArtist = onOpenArtist
                                )
                            }
                            LibraryTab.ALBUM_ARTISTS -> tabStateHolder.SaveableStateProvider(
                                targetTab.name
                            ) {
                                val artists by viewModel.albumArtists.collectAsStateWithLifecycle()
                                ArtistsTab(
                                    artists = artists,
                                    query = query,
                                    gridMinSize = gridMinSize,
                                    gridDensity = preferences.gridDensity,
                                    sortField = preferences.artistSortField,
                                    sortDirection = preferences.artistSortDirection,
                                    onSortSelect = viewModel::setArtistSort,
                                    onOpenArtist = onOpenArtist
                                )
                            }
                            LibraryTab.FOLDERS -> tabStateHolder.SaveableStateProvider(
                                targetTab.name
                            ) {
                                val folders by viewModel.folders.collectAsStateWithLifecycle()
                                FoldersTab(
                                    folders = folders,
                                    query = query,
                                    onOpenFolder = onOpenFolder
                                )
                            }
                            LibraryTab.PLAYLISTS -> tabStateHolder.SaveableStateProvider(
                                targetTab.name
                            ) {
                                val playlists by viewModel.playlists.collectAsStateWithLifecycle()
                                PlaylistsTab(
                                    playlists = playlists,
                                    query = query,
                                    gridMinSize = gridMinSize,
                                    gridDensity = preferences.gridDensity,
                                    sortField = preferences.playlistSortField,
                                    sortDirection = preferences.playlistSortDirection,
                                    onSortSelect = viewModel::setPlaylistSort,
                                    onOpenPlaylist = onOpenPlaylist,
                                    onCreatePlaylist = viewModel::createPlaylist
                                )
                            }
                            LibraryTab.GENRES -> tabStateHolder.SaveableStateProvider(
                                targetTab.name
                            ) {
                                val genres by viewModel.genres.collectAsStateWithLifecycle()
                                GenresTab(
                                    genres = genres,
                                    query = query,
                                    onLoadGenreTracks = viewModel::loadGenreTracks,
                                    onPlayTracks = viewModel::playTracks
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val target = addToPlaylistTarget
    if (target != null) {
        val playlists by viewModel.allPlaylists.collectAsStateWithLifecycle()
        val fallbackPlaylistName = stringResource(R.string.playlist_default_name)
        AddToPlaylistDialog(
            playlists = playlists,
            onDismiss = { addToPlaylistTarget = null },
            onSelectPlaylist = { playlistId ->
                val playlistName = playlists.firstOrNull { it.id == playlistId }?.name
                    ?: fallbackPlaylistName
                addToPlaylistTarget = null
                viewModel.addToPlaylist(playlistId, playlistName, target)
            },
            onCreatePlaylist = { name ->
                addToPlaylistTarget = null
                viewModel.createPlaylistAndAdd(name, target)
            }
        )
    }
}

@Composable
private fun LibrarySearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier,
        singleLine = true,
        placeholder = { Text(stringResource(R.string.library_search_placeholder)) },
        leadingIcon = {
            Icon(
                painter = painterResource(DesignR.drawable.ic_search),
                contentDescription = null
            )
        },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_close),
                        contentDescription = stringResource(R.string.library_clear_search)
                    )
                }
            }
        } else {
            null
        }
    )
}

@Composable
private fun LibraryTabChips(
    selected: LibraryTab,
    onSelect: (LibraryTab) -> Unit,
    compactHeight: Boolean = false
) {
    LazyRow(
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = if (compactHeight) 0.dp else 4.dp,
            bottom = if (compactHeight) 0.dp else 4.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(items = LibraryTab.entries.toList(), key = { it.name }) { tab ->
            FilterChip(
                selected = tab == selected,
                onClick = { onSelect(tab) },
                label = { Text(stringResource(tab.labelRes)) }
            )
        }
    }
}

@Composable
private fun EmptyLibraryCard(
    scanProgress: ScanProgress,
    onTriggerScan: () -> Unit,
    onOpenSettings: () -> Unit,
    onPermissionGranted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val permission = remember { audioReadPermission() }
    var hasPermission by remember { mutableStateOf(hasAudioPermission(context, permission)) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val nowGranted = granted || hasAudioPermission(context, permission)
            hasPermission = nowGranted
            if (nowGranted) onPermissionGranted()
        }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasPermission = hasAudioPermission(context, permission)
    }
    Card(modifier = modifier) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                painter = painterResource(DesignR.drawable.ic_library_music),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = stringResource(R.string.library_empty_title),
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                text = stringResource(R.string.library_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!hasPermission) {
                Button(onClick = { launcher.launch(permission) }) {
                    Text(stringResource(R.string.library_grant_permission))
                }
                TextButton(onClick = onOpenSettings) {
                    Text(stringResource(R.string.library_setup_allowlist))
                }
            } else {
                Text(
                    text = stringResource(R.string.library_permission_granted_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(onClick = onTriggerScan, enabled = !scanProgress.isScanning) {
                        Text(
                            if (scanProgress.isScanning) {
                                stringResource(R.string.library_scanning)
                            } else {
                                stringResource(R.string.library_rescan)
                            }
                        )
                    }
                    OutlinedButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.library_reselect_folders))
                    }
                }
            }
            if (scanProgress.isScanning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(
                        R.string.library_scan_progress,
                        scanProgress.scannedCount,
                        scanProgress.totalFound
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val error = scanProgress.lastScanError
            if (!error.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.library_scan_failed, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

private fun audioReadPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        legacyExternalStoragePermission()
    }

/** Android 10-12 (API 29-32) still gate audio access behind READ_EXTERNAL_STORAGE. */
@Suppress("DEPRECATION")
private fun legacyExternalStoragePermission(): String = Manifest.permission.READ_EXTERNAL_STORAGE

private fun hasAudioPermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
