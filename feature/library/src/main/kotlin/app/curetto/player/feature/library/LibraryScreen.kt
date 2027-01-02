package app.curetto.player.feature.library

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.window.core.layout.WindowSizeClass
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.CurettoSnackbarHost
import app.curetto.player.core.designsystem.text.resolve
import app.curetto.player.core.designsystem.theme.LocalMiniPlayerPadding
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ScanProgress
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.feature.library.components.AddToPlaylistDialog
import app.curetto.player.feature.library.components.CreatePlaylistDialog
import app.curetto.player.feature.library.components.TrackInspectorHost
import app.curetto.player.feature.library.components.rememberTrackInspectorState
import kotlin.math.roundToInt

/**
 * Top-level library destination with a unified pinned title row and collapsible controls region
 * (search field, category chips, and active tab action/sort bar) shared across portrait and
 * landscape orientations.
 */
@Composable
fun LibraryScreen(
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (artistName: String, albumArtistOnly: Boolean) -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: LibraryViewModel,
    modifier: Modifier = Modifier,
    atLibraryRoot: Boolean = false
) {
    val libraryEmpty by viewModel.libraryEmpty.collectAsStateWithLifecycle()
    val isLibraryLoaded = libraryEmpty != null
    val isLibraryEmpty = libraryEmpty == true
    val isLibraryHasTracks = libraryEmpty == false
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val activeSongsQuery by viewModel.activeSongsQuery.collectAsStateWithLifecycle()
    val currentPlayingFileId by viewModel.currentPlayingFileId.collectAsStateWithLifecycle()
    val locateRequest by viewModel.locateRequest.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableStateOf(LibraryTab.SONGS) }
    val showSetup = isLibraryEmpty && selectedTab != LibraryTab.PLAYLISTS
    var addToPlaylistTargetFileId by rememberSaveable { mutableStateOf<Long?>(null) }
    var addToPlaylistTarget by remember { mutableStateOf<TrackSummary?>(null) }
    var showCreatePlaylistDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(showSetup) {
        if (showSetup && query.isNotEmpty()) {
            viewModel.onQueryChange("")
        }
    }

    LaunchedEffect(addToPlaylistTargetFileId) {
        val id = addToPlaylistTargetFileId
        if (id == null) {
            addToPlaylistTarget = null
        } else if (addToPlaylistTarget?.fileId != id) {
            val resolved = runSuspendCatching { viewModel.resolveTrackSummary(id) }.getOrNull()
            if (resolved != null) {
                addToPlaylistTarget = resolved
            } else {
                addToPlaylistTarget = null
                addToPlaylistTargetFileId = null
            }
        }
    }
    val context = LocalContext.current
    val layoutDirection = LocalLayoutDirection.current
    val snackbarHostState = remember { SnackbarHostState() }
    val trackInspector = rememberTrackInspectorState(onOpenArtist = onOpenArtist)
    val tabStateHolder = rememberSaveableStateHolder()
    val tabScrollable = remember { mutableStateMapOf<LibraryTab, Boolean>() }

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message.resolve(context))
        }
    }

    val headerState = rememberCollapsibleHeaderState(
        isCollapseEnabled = { isLibraryLoaded && !showSetup && query.isEmpty() },
        canCollapse = { tabScrollable[selectedTab] ?: false }
    )

    LaunchedEffect(selectedTab, isLibraryEmpty, query.isNotEmpty()) {
        headerState.expand(animate = true)
    }

    val gridMinSize = preferences.gridDensity.gridCellMinSize()
    val windowSizeClass = currentWindowAdaptiveInfoV2().windowSizeClass
    val isCompactHeight = !windowSizeClass.isHeightAtLeastBreakpoint(
        WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND
    )
    val surfaceColor = MaterialTheme.colorScheme.background
    val miniPlayerPadding = LocalMiniPlayerPadding.current

    Scaffold(
        modifier = modifier,
        snackbarHost = { CurettoSnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        val contentBottomPadding = innerPadding.calculateBottomPadding() + miniPlayerPadding + 16.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    top = innerPadding.calculateTopPadding(),
                    end = innerPadding.calculateEndPadding(layoutDirection)
                )
                .windowInsetsPadding(
                    WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
                )
                .nestedScroll(headerState.nestedScrollConnection)
        ) {
            LibraryPinnedHeader(
                showLocateButton = isLibraryHasTracks && currentPlayingFileId != null,
                onLocateClick = {
                    selectedTab = LibraryTab.SONGS
                    headerState.expand(animate = true)
                    viewModel.requestLocateCurrentTrack()
                },
                compactHeight = isCompactHeight,
                modifier = Modifier.background(surfaceColor)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(surfaceColor)
                    .clipToBounds()
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(minHeight = 0))
                        val fullHeight = placeable.height
                        headerState.updateMeasuredHeight(fullHeight.toFloat())
                        val clampedOffset = headerState.offsetPx
                            .coerceIn(-fullHeight.toFloat(), 0f)
                        val visibleHeight = (fullHeight + clampedOffset.roundToInt())
                            .coerceIn(0, fullHeight)
                        layout(placeable.width, visibleHeight) {
                            placeable.placeRelative(0, clampedOffset.roundToInt())
                        }
                    }
            ) header@{
                if (!isLibraryLoaded || showSetup) return@header

                LibrarySearchField(
                    query = query,
                    onQueryChange = viewModel::onQueryChange,
                    compactHeight = isCompactHeight,
                    modifier = Modifier.padding(
                        horizontal = 16.dp,
                        vertical = if (isCompactHeight) 4.dp else 6.dp
                    ),
                    atLibraryRoot = atLibraryRoot
                )
                LibraryTabChips(
                    selected = selectedTab,
                    onSelect = { selectedTab = it },
                    compactHeight = isCompactHeight
                )
                when (selectedTab) {
                    LibraryTab.SONGS -> SongsActionBar(
                        sortField = preferences.trackSortField,
                        sortDirection = preferences.trackSortDirection,
                        onPlayAll = viewModel::playAll,
                        onPlayRandom = { viewModel.playRandom(smartPick = false) },
                        onSmartPick = { viewModel.playRandom(smartPick = true) },
                        onSortSelect = viewModel::setTrackSort,
                        compactHeight = isCompactHeight
                    )
                    LibraryTab.ALBUMS -> CollectionSortBar(
                        field = preferences.albumSortField,
                        direction = preferences.albumSortDirection,
                        options = AlbumSortField.entries,
                        labelFor = { field -> stringResource(albumSortLabelRes(field)) },
                        onSelect = viewModel::setAlbumSort,
                        compactHeight = isCompactHeight
                    )
                    LibraryTab.ARTISTS,
                    LibraryTab.ALBUM_ARTISTS -> CollectionSortBar(
                        field = preferences.artistSortField,
                        direction = preferences.artistSortDirection,
                        options = ArtistSortField.entries,
                        labelFor = { field -> stringResource(artistSortLabelRes(field)) },
                        onSelect = viewModel::setArtistSort,
                        compactHeight = isCompactHeight
                    )
                    LibraryTab.PLAYLISTS -> PlaylistsActionBar(
                        sortField = preferences.playlistSortField,
                        sortDirection = preferences.playlistSortDirection,
                        onSortSelect = viewModel::setPlaylistSort,
                        onCreateClick = { showCreatePlaylistDialog = true },
                        compactHeight = isCompactHeight
                    )
                    LibraryTab.FOLDERS,
                    LibraryTab.GENRES -> Unit
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .imePadding()
                    .clipToBounds()
            ) {
                when {
                    !isLibraryLoaded -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = contentBottomPadding),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                    showSetup -> {
                        val scanProgress by viewModel.scanProgress.collectAsStateWithLifecycle()
                        EmptyLibraryCard(
                            hasFolders = preferences.whitelistPaths.isNotEmpty(),
                            scanProgress = scanProgress,
                            onTriggerScan = viewModel::triggerScan,
                            onOpenSettings = onOpenSettings,
                            onPermissionGranted = viewModel::onPermissionGranted,
                            onOpenPlaylists = { selectedTab = LibraryTab.PLAYLISTS },
                            bottomPadding = contentBottomPadding,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp, vertical = 16.dp)
                        )
                    }
                    else -> {
                        val pagedTracks = viewModel.pagedTracks.collectAsLazyPagingItems()
                        val sectionStarts by viewModel.sectionStarts.collectAsStateWithLifecycle()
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
                                    SongsTab(
                                        pagingItems = pagedTracks,
                                        sectionStarts = sectionStarts,
                                        query = query,
                                        activeSongsQuery = activeSongsQuery,
                                        currentPlayingFileId = currentPlayingFileId,
                                        locateRequest = locateRequest,
                                        onLocateConsumed = viewModel::consumeLocateRequest,
                                        onPlay = { track, songQuery ->
                                            viewModel.playAt(track, songQuery)
                                        },
                                        sortField = preferences.trackSortField,
                                        onEnqueueNext = viewModel::enqueueNext,
                                        onAddToPlaylist = { track ->
                                            addToPlaylistTargetFileId = track.fileId
                                            addToPlaylistTarget = track
                                        },
                                        onViewArtist = trackInspector::openArtist,
                                        onViewAlbum = onOpenAlbum,
                                        onManageLyrics = trackInspector::openLyricsManager,
                                        onOpenTrackDetail = trackInspector::openTrackDetail,
                                        onScrollableChange = { canScroll ->
                                            tabScrollable[LibraryTab.SONGS] = canScroll
                                        },
                                        bottomPadding = contentBottomPadding,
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
                                        sortField = preferences.albumSortField,
                                        gridMinSize = gridMinSize,
                                        gridDensity = preferences.gridDensity,
                                        onOpenAlbum = onOpenAlbum,
                                        onScrollableChange = { canScroll ->
                                            tabScrollable[LibraryTab.ALBUMS] = canScroll
                                        },
                                        bottomPadding = contentBottomPadding
                                    )
                                }
                                LibraryTab.ARTISTS -> tabStateHolder.SaveableStateProvider(
                                    targetTab.name
                                ) {
                                    val artists by viewModel.artists.collectAsStateWithLifecycle()
                                    ArtistsTab(
                                        artists = artists,
                                        query = query,
                                        sortField = preferences.artistSortField,
                                        gridMinSize = gridMinSize,
                                        gridDensity = preferences.gridDensity,
                                        onOpenArtist = { artistName ->
                                            onOpenArtist(artistName, false)
                                        },
                                        onScrollableChange = { canScroll ->
                                            tabScrollable[LibraryTab.ARTISTS] = canScroll
                                        },
                                        bottomPadding = contentBottomPadding
                                    )
                                }
                                LibraryTab.ALBUM_ARTISTS -> tabStateHolder.SaveableStateProvider(
                                    targetTab.name
                                ) {
                                    val artists by
                                        viewModel.albumArtists.collectAsStateWithLifecycle()
                                    ArtistsTab(
                                        artists = artists,
                                        query = query,
                                        sortField = preferences.artistSortField,
                                        gridMinSize = gridMinSize,
                                        gridDensity = preferences.gridDensity,
                                        onOpenArtist = { artistName ->
                                            onOpenArtist(artistName, true)
                                        },
                                        onScrollableChange = { canScroll ->
                                            tabScrollable[LibraryTab.ALBUM_ARTISTS] = canScroll
                                        },
                                        bottomPadding = contentBottomPadding
                                    )
                                }
                                LibraryTab.FOLDERS -> tabStateHolder.SaveableStateProvider(
                                    targetTab.name
                                ) {
                                    val folders by viewModel.folders.collectAsStateWithLifecycle()
                                    FoldersTab(
                                        folders = folders,
                                        query = query,
                                        onOpenFolder = onOpenFolder,
                                        onScrollableChange = { canScroll ->
                                            tabScrollable[LibraryTab.FOLDERS] = canScroll
                                        },
                                        bottomPadding = contentBottomPadding
                                    )
                                }
                                LibraryTab.PLAYLISTS -> tabStateHolder.SaveableStateProvider(
                                    targetTab.name
                                ) {
                                    val playlists by
                                        viewModel.playlists.collectAsStateWithLifecycle()
                                    PlaylistsTab(
                                        playlists = playlists,
                                        query = query,
                                        sortField = preferences.playlistSortField,
                                        gridMinSize = gridMinSize,
                                        gridDensity = preferences.gridDensity,
                                        onOpenPlaylist = onOpenPlaylist,
                                        onScrollableChange = { canScroll ->
                                            tabScrollable[LibraryTab.PLAYLISTS] = canScroll
                                        },
                                        bottomPadding = contentBottomPadding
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
                                        onLoadGenreTracksFailed =
                                        viewModel::onGenreTracksLoadFailed,
                                        onPlayTracks = viewModel::playTracks,
                                        onEnqueueNext = viewModel::enqueueNext,
                                        onAddToPlaylist = { track ->
                                            addToPlaylistTargetFileId = track.fileId
                                            addToPlaylistTarget = track
                                        },
                                        onViewArtist = trackInspector::openArtist,
                                        onViewAlbum = onOpenAlbum,
                                        onManageLyrics = trackInspector::openLyricsManager,
                                        onOpenTrackDetail = trackInspector::openTrackDetail,
                                        onScrollableChange = { canScroll ->
                                            tabScrollable[LibraryTab.GENRES] = canScroll
                                        },
                                        bottomPadding = contentBottomPadding
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreatePlaylistDialog) {
        CreatePlaylistDialog(
            onDismiss = { showCreatePlaylistDialog = false },
            onCreate = { name ->
                showCreatePlaylistDialog = false
                viewModel.createPlaylist(name)
            }
        )
    }

    val target = addToPlaylistTarget
    if (target != null) {
        val playlists by viewModel.allPlaylists.collectAsStateWithLifecycle()
        val fallbackPlaylistName = stringResource(R.string.playlist_default_name)
        AddToPlaylistDialog(
            playlists = playlists,
            onDismiss = {
                addToPlaylistTargetFileId = null
                addToPlaylistTarget = null
            },
            onSelectPlaylist = { playlistId ->
                val playlistName = playlists.firstOrNull { it.id == playlistId }?.name
                    ?: fallbackPlaylistName
                addToPlaylistTargetFileId = null
                addToPlaylistTarget = null
                viewModel.addToPlaylist(playlistId, playlistName, target)
            },
            onCreatePlaylist = { name ->
                addToPlaylistTargetFileId = null
                addToPlaylistTarget = null
                viewModel.createPlaylistAndAdd(name, target)
            }
        )
    }

    TrackInspectorHost(
        state = trackInspector,
        snackbarHostState = snackbarHostState
    )
}

@Composable
private fun EmptyLibraryCard(
    hasFolders: Boolean,
    scanProgress: ScanProgress,
    onTriggerScan: () -> Unit,
    onOpenSettings: () -> Unit,
    onPermissionGranted: () -> Unit,
    onOpenPlaylists: () -> Unit,
    bottomPadding: Dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val permission = Manifest.permission.READ_MEDIA_AUDIO
    var hasPermission by rememberSaveable {
        mutableStateOf(hasAudioPermission(context, permission))
    }
    var denied by rememberSaveable { mutableStateOf(false) }
    var settingsFailed by rememberSaveable { mutableStateOf(false) }
    fun updatePermission(granted: Boolean) {
        val newlyGranted = granted && !hasPermission
        hasPermission = granted
        if (granted) {
            denied = false
            settingsFailed = false
        }
        if (newlyGranted && hasFolders) onPermissionGranted()
    }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            updatePermission(granted || hasAudioPermission(context, permission))
            denied = !hasPermission
        }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        updatePermission(hasAudioPermission(context, permission))
    }
    LibrarySetupCard(
        step = librarySetupStep(hasFolders, hasPermission, denied),
        scanProgress = scanProgress,
        settingsFailed = settingsFailed,
        onGrant = { launcher.launch(permission) },
        onAppSettings = {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                "package:${context.packageName}".toUri()
            )
            settingsFailed = try {
                context.startActivity(intent)
                false
            } catch (_: ActivityNotFoundException) {
                true
            } catch (_: SecurityException) {
                true
            }
        },
        onTriggerScan = onTriggerScan,
        onOpenSettings = onOpenSettings,
        onOpenPlaylists = onOpenPlaylists,
        bottomPadding = bottomPadding,
        modifier = modifier
    )
}

@Composable
internal fun LibrarySetupCard(
    step: LibrarySetupStep,
    scanProgress: ScanProgress,
    settingsFailed: Boolean,
    onGrant: () -> Unit,
    onAppSettings: () -> Unit,
    onTriggerScan: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPlaylists: () -> Unit,
    bottomPadding: Dp,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.padding(bottom = (bottomPadding - 16.dp).coerceAtLeast(0.dp))) {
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
                text = stringResource(
                    when (step) {
                        LibrarySetupStep.FOLDERS -> R.string.library_no_folders
                        LibrarySetupStep.REQUEST -> R.string.library_empty_body
                        LibrarySetupStep.RECOVER -> R.string.library_permission_help
                        LibrarySetupStep.SCAN -> R.string.library_permission_granted_body
                    }
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            when (step) {
                LibrarySetupStep.FOLDERS -> {
                    Button(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("setup_folders")
                    ) {
                        Text(stringResource(R.string.library_setup_allowlist))
                    }
                }
                LibrarySetupStep.REQUEST, LibrarySetupStep.RECOVER -> {
                    Button(onClick = onGrant) {
                        Text(stringResource(R.string.library_grant_permission))
                    }
                    if (step == LibrarySetupStep.RECOVER) {
                        OutlinedButton(
                            onClick = onAppSettings,
                            modifier = Modifier.testTag("setup_app_settings")
                        ) {
                            Text(stringResource(R.string.library_app_settings))
                        }
                        if (settingsFailed) {
                            Text(
                                text = stringResource(R.string.library_app_settings_failed),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    TextButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.library_setup_allowlist))
                    }
                }
                LibrarySetupStep.SCAN -> {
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
            TextButton(
                onClick = onOpenPlaylists,
                modifier = Modifier.testTag("setup_playlists")
            ) {
                Text(stringResource(R.string.tab_playlists))
            }
        }
    }
}

private fun hasAudioPermission(context: Context, permission: String): Boolean =
    context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
