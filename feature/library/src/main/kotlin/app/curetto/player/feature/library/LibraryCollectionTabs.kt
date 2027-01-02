package app.curetto.player.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.animation.curettoSharedElement
import app.curetto.player.core.designsystem.component.HiResBadge
import app.curetto.player.core.designsystem.component.TrackArtistTargets
import app.curetto.player.core.designsystem.component.fixedLineHeightSlot
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.designsystem.theme.LocalMiniPlayerPadding
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.AlbumSummary
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtistSummary
import app.curetto.player.core.model.FolderSummary
import app.curetto.player.core.model.GenreSummary
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.feature.library.components.DraggableFastScrollbar
import app.curetto.player.feature.library.components.FAST_SCROLLBAR_TOUCH_GUTTER
import app.curetto.player.feature.library.components.TrackOverflowMenu
import app.curetto.player.feature.library.components.TrackRow
import app.curetto.player.feature.library.components.formatYearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun AlbumsTab(
    albums: List<AlbumSummary>,
    query: String,
    sortField: AlbumSortField,
    gridMinSize: Dp,
    gridDensity: GridDensity,
    onOpenAlbum: (String) -> Unit,
    onScrollableChange: (Boolean) -> Unit,
    bottomPadding: Dp = LocalMiniPlayerPadding.current + 16.dp
) {
    val cacheWindow = remember { LazyLayoutCacheWindow(ahead = 480.dp, behind = 240.dp) }
    val gridState = rememberLazyGridState()
    val gridMetrics = gridDensity.gridMetrics(bottomPadding)
    val canScroll by remember(gridState) {
        derivedStateOf { gridState.canScrollForward || gridState.canScrollBackward }
    }
    LaunchedEffect(canScroll) {
        onScrollableChange(canScroll)
    }
    if (albums.isEmpty()) {
        EmptyTabMessage(
            text = if (query.isNotBlank()) {
                stringResource(R.string.library_search_no_match)
            } else {
                stringResource(R.string.albums_empty)
            }
        )
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                state = gridState,
                cacheWindow = cacheWindow,
                columns = GridCells.Adaptive(minSize = gridMinSize),
                modifier = Modifier.fillMaxSize(),
                contentPadding = gridMetrics.contentPadding,
                horizontalArrangement = Arrangement.spacedBy(gridMetrics.spacing),
                verticalArrangement = Arrangement.spacedBy(gridMetrics.spacing)
            ) {
                gridItems(items = albums, key = { it.albumKey }) { album ->
                    AlbumCard(
                        album = album,
                        contentPadding = gridMetrics.cardPadding,
                        onClick = { onOpenAlbum(album.albumKey) }
                    )
                }
            }
            DraggableFastScrollbar(
                gridState = gridState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(top = 8.dp, bottom = bottomPadding, end = 4.dp),
                labelForIndex = { index ->
                    albums.getOrNull(index)?.let { album ->
                        when (sortField) {
                            AlbumSortField.TITLE -> album.albumName
                            AlbumSortField.ARTIST -> album.displayArtist.ifBlank { album.albumName }
                            AlbumSortField.YEAR -> album.year?.toString()
                            AlbumSortField.TRACK_COUNT -> album.trackCount.toString()
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun AlbumCard(album: AlbumSummary, contentPadding: PaddingValues, onClick: () -> Unit) {
    val titleStyle = MaterialTheme.typography.titleSmall
    val subtitleStyle = MaterialTheme.typography.bodySmall
    val labelSmallStyle = MaterialTheme.typography.labelSmall
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column {
            CurettoArtwork(
                contentUri = album.artworkUri,
                albumKey = album.albumKey,
                contentDescription = album.albumName,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .curettoSharedElement(key = "album_art_${album.albumKey}")
            )
            Column(modifier = Modifier.padding(contentPadding)) {
                Row(
                    modifier = Modifier.fixedLineHeightSlot(titleStyle),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = album.albumName,
                        style = titleStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .fixedLineHeightSlot(titleStyle)
                    )
                    if (album.hasHiResTrack) {
                        HiResBadge(modifier = Modifier.padding(start = 6.dp))
                    }
                }
                val subtitle = listOfNotNull(
                    album.displayArtist.takeIf { it.isNotBlank() },
                    album.year?.toString()
                ).joinToString(separator = " · ")
                // Always reserve the subtitle slot so card heights stay aligned even without one.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .fixedLineHeightSlot(subtitleStyle)
                ) {
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = subtitleStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(
                    text = pluralStringResource(
                        R.plurals.track_count,
                        album.trackCount,
                        album.trackCount
                    ),
                    style = labelSmallStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fixedLineHeightSlot(labelSmallStyle)
                )
            }
        }
    }
}

@Composable
internal fun ArtistsTab(
    artists: List<ArtistSummary>,
    query: String,
    sortField: ArtistSortField,
    gridMinSize: Dp,
    gridDensity: GridDensity,
    onOpenArtist: (String) -> Unit,
    onScrollableChange: (Boolean) -> Unit,
    bottomPadding: Dp = LocalMiniPlayerPadding.current + 16.dp
) {
    val cacheWindow = remember { LazyLayoutCacheWindow(ahead = 480.dp, behind = 240.dp) }
    val gridState = rememberLazyGridState()
    val gridMetrics = gridDensity.gridMetrics(bottomPadding)
    val canScroll by remember(gridState) {
        derivedStateOf { gridState.canScrollForward || gridState.canScrollBackward }
    }
    LaunchedEffect(canScroll) {
        onScrollableChange(canScroll)
    }
    if (artists.isEmpty()) {
        EmptyTabMessage(
            text = if (query.isNotBlank()) {
                stringResource(R.string.library_search_no_match)
            } else {
                stringResource(R.string.artists_empty)
            }
        )
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                state = gridState,
                cacheWindow = cacheWindow,
                columns = GridCells.Adaptive(minSize = gridMinSize),
                modifier = Modifier.fillMaxSize(),
                contentPadding = gridMetrics.contentPadding,
                horizontalArrangement = Arrangement.spacedBy(gridMetrics.spacing),
                verticalArrangement = Arrangement.spacedBy(gridMetrics.spacing)
            ) {
                gridItems(items = artists, key = { it.name }) { artist ->
                    ArtistCard(
                        artist = artist,
                        contentPadding = gridMetrics.artistCardPadding,
                        onClick = { onOpenArtist(artist.name) }
                    )
                }
            }
            DraggableFastScrollbar(
                gridState = gridState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(top = 8.dp, bottom = bottomPadding, end = 4.dp),
                labelForIndex = { index ->
                    artists.getOrNull(index)?.let { artist ->
                        when (sortField) {
                            ArtistSortField.NAME -> artist.name
                            ArtistSortField.TRACK_COUNT -> artist.trackCount.toString()
                            ArtistSortField.ALBUM_COUNT -> artist.albumCount.toString()
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun ArtistCard(artist: ArtistSummary, contentPadding: PaddingValues, onClick: () -> Unit) {
    val titleStyle = MaterialTheme.typography.titleSmall
    val summaryStyle = MaterialTheme.typography.labelSmall
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CurettoArtwork(
                contentUri = artist.artworkUri,
                albumKey = "",
                contentDescription = artist.name,
                modifier = Modifier
                    .fillMaxWidth(0.8f)
                    .aspectRatio(1f),
                shape = CircleShape
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = artist.name,
                style = titleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .fixedLineHeightSlot(titleStyle)
            )
            Text(
                text = stringResource(
                    R.string.artist_summary_format,
                    pluralStringResource(
                        R.plurals.track_count,
                        artist.trackCount,
                        artist.trackCount
                    ),
                    pluralStringResource(
                        R.plurals.album_count,
                        artist.albumCount,
                        artist.albumCount
                    )
                ),
                style = summaryStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fixedLineHeightSlot(summaryStyle)
            )
        }
    }
}

@Composable
internal fun FoldersTab(
    folders: List<FolderSummary>,
    query: String,
    onOpenFolder: (String) -> Unit,
    onScrollableChange: (Boolean) -> Unit,
    bottomPadding: Dp = LocalMiniPlayerPadding.current + 16.dp
) {
    val cacheWindow = remember { LazyLayoutCacheWindow(ahead = 400.dp, behind = 200.dp) }
    val listState = rememberLazyListState()
    val canScroll by remember(listState) {
        derivedStateOf { listState.canScrollForward || listState.canScrollBackward }
    }
    LaunchedEffect(canScroll) {
        onScrollableChange(canScroll)
    }
    if (folders.isEmpty()) {
        EmptyTabMessage(
            text = if (query.isNotBlank()) {
                stringResource(R.string.library_search_no_match)
            } else {
                stringResource(R.string.folders_empty)
            }
        )
        return
    }
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            cacheWindow = cacheWindow,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                end = if (canScroll) FAST_SCROLLBAR_TOUCH_GUTTER else 0.dp,
                bottom = bottomPadding
            )
        ) {
            listItems(items = folders, key = { it.relativePath }) { folder ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenFolder(folder.relativePath) }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_folder),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp)
                    ) {
                        Text(
                            text = folder.folderName.ifBlank { folder.relativePath },
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = folder.relativePath,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = pluralStringResource(
                            R.plurals.track_count,
                            folder.trackCount,
                            folder.trackCount
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        DraggableFastScrollbar(
            listState = listState,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .padding(top = 8.dp, bottom = bottomPadding, end = 4.dp),
            labelForIndex = { index ->
                folders.getOrNull(index)?.let { folder ->
                    folder.folderName.ifBlank { folder.relativePath }
                }
            }
        )
    }
}

@Composable
internal fun PlaylistsTab(
    playlists: List<PlaylistSummary>,
    query: String,
    sortField: PlaylistSortField,
    gridMinSize: Dp,
    gridDensity: GridDensity,
    onOpenPlaylist: (Long) -> Unit,
    onScrollableChange: (Boolean) -> Unit,
    bottomPadding: Dp = LocalMiniPlayerPadding.current + 16.dp
) {
    val cacheWindow = remember { LazyLayoutCacheWindow(ahead = 480.dp, behind = 240.dp) }
    val gridState = rememberLazyGridState()
    val gridMetrics = gridDensity.gridMetrics(bottomPadding)
    val canScroll by remember(gridState) {
        derivedStateOf { gridState.canScrollForward || gridState.canScrollBackward }
    }
    LaunchedEffect(canScroll) {
        onScrollableChange(canScroll)
    }
    if (playlists.isEmpty()) {
        EmptyTabMessage(
            text = if (query.isNotBlank()) {
                stringResource(R.string.library_search_no_match)
            } else {
                stringResource(R.string.playlists_empty)
            }
        )
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                state = gridState,
                cacheWindow = cacheWindow,
                columns = GridCells.Adaptive(minSize = gridMinSize),
                modifier = Modifier.fillMaxSize(),
                contentPadding = gridMetrics.contentPadding,
                horizontalArrangement = Arrangement.spacedBy(gridMetrics.spacing),
                verticalArrangement = Arrangement.spacedBy(gridMetrics.spacing)
            ) {
                gridItems(items = playlists, key = { it.id }) { playlist ->
                    PlaylistCard(
                        playlist = playlist,
                        contentPadding = gridMetrics.cardPadding,
                        onClick = { onOpenPlaylist(playlist.id) }
                    )
                }
            }
            DraggableFastScrollbar(
                gridState = gridState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(top = 8.dp, bottom = bottomPadding, end = 4.dp),
                labelForIndex = { index ->
                    playlists.getOrNull(index)?.let { playlist ->
                        when (sortField) {
                            PlaylistSortField.NAME -> playlist.name
                            PlaylistSortField.UPDATED_AT ->
                                playlist.updatedAtMs.takeIf { it > 0L }?.let { formatYearMonth(it) }
                            PlaylistSortField.TRACK_COUNT -> playlist.trackCount.toString()
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun PlaylistCard(
    playlist: PlaylistSummary,
    contentPadding: PaddingValues,
    onClick: () -> Unit
) {
    val titleStyle = MaterialTheme.typography.titleSmall
    val labelSmallStyle = MaterialTheme.typography.labelSmall
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column {
            CurettoArtwork(
                contentUri = playlist.artworkUri,
                albumKey = "",
                contentDescription = playlist.name,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
            )
            Column(modifier = Modifier.padding(contentPadding)) {
                Row(
                    modifier = Modifier.fixedLineHeightSlot(titleStyle),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_queue_music),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = playlist.name,
                        style = titleStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .fixedLineHeightSlot(titleStyle)
                    )
                }
                Text(
                    text = pluralStringResource(
                        R.plurals.track_count,
                        playlist.trackCount,
                        playlist.trackCount
                    ),
                    style = labelSmallStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fixedLineHeightSlot(labelSmallStyle)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GenresTab(
    genres: List<GenreSummary>,
    query: String,
    onLoadGenreTracks: suspend (String) -> List<TrackSummary>,
    onLoadGenreTracksFailed: () -> Unit,
    onPlayTracks: (List<TrackSummary>, Int) -> Unit,
    onEnqueueNext: (TrackSummary) -> Unit,
    onAddToPlaylist: (TrackSummary) -> Unit,
    onViewArtist: (TrackArtistTargets) -> Unit,
    onViewAlbum: (String) -> Unit,
    onManageLyrics: (TrackSummary) -> Unit,
    onOpenTrackDetail: (TrackSummary) -> Unit,
    onScrollableChange: (Boolean) -> Unit,
    bottomPadding: Dp = LocalMiniPlayerPadding.current + 16.dp
) {
    var pendingGenre by remember { mutableStateOf<GenreSummary?>(null) }
    var sheetGenre by remember { mutableStateOf<GenreSummary?>(null) }
    var sheetTracks by remember { mutableStateOf<List<TrackSummary>?>(null) }
    var sheetGeneration by remember { mutableIntStateOf(0) }
    var hideJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val cacheWindow = remember { LazyLayoutCacheWindow(ahead = 400.dp, behind = 200.dp) }
    val listState = rememberLazyListState()
    val canScroll by remember(listState) {
        derivedStateOf { listState.canScrollForward || listState.canScrollBackward }
    }
    LaunchedEffect(canScroll) {
        onScrollableChange(canScroll)
    }
    LaunchedEffect(genres.isEmpty(), query.isBlank()) {
        if (genres.isEmpty() && query.isBlank()) {
            hideJob?.cancel()
            pendingGenre = null
            sheetGenre = null
            sheetTracks = null
        }
    }
    val pending = pendingGenre
    LaunchedEffect(pending) {
        if (pending != null) {
            hideJob?.cancel()
            sheetGeneration += 1
            try {
                val loaded = onLoadGenreTracks(pending.name)
                if (pendingGenre == pending) {
                    sheetTracks = loaded
                    sheetGenre = pending
                    pendingGenre = null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (pendingGenre == pending) {
                    pendingGenre = null
                    onLoadGenreTracksFailed()
                }
            }
        }
    }
    LaunchedEffect(sheetGenre, sheetGeneration) {
        if (sheetGenre != null) {
            sheetState.show()
        }
    }
    val hideSheet: () -> Unit = {
        val generation = sheetGeneration
        hideJob?.cancel()
        hideJob = scope.launch {
            try {
                sheetState.hide()
            } finally {
                if (sheetGeneration == generation) {
                    sheetGenre = null
                    sheetTracks = null
                }
            }
        }
    }
    if (genres.isEmpty()) {
        EmptyTabMessage(
            text = if (query.isNotBlank()) {
                stringResource(R.string.library_search_no_match)
            } else {
                stringResource(R.string.genres_empty)
            }
        )
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                cacheWindow = cacheWindow,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    end = if (canScroll) FAST_SCROLLBAR_TOUCH_GUTTER else 0.dp,
                    bottom = bottomPadding
                )
            ) {
                listItems(items = genres, key = { it.name }) { genre ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { pendingGenre = genre }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_music_note),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = genre.name,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp)
                        )
                        Text(
                            text = pluralStringResource(
                                R.plurals.track_count,
                                genre.trackCount,
                                genre.trackCount
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            DraggableFastScrollbar(
                listState = listState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(top = 8.dp, bottom = bottomPadding, end = 4.dp),
                labelForIndex = { index -> genres.getOrNull(index)?.name }
            )
        }
    }
    val genre = sheetGenre
    val loadedTracks = sheetTracks
    if (genre != null && loadedTracks != null) {
        ModalBottomSheet(
            onDismissRequest = { hideSheet() },
            sheetState = sheetState
        ) {
            Text(
                text = stringResource(R.string.genre_sheet_title, genre.name),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            if (loadedTracks.isEmpty()) {
                Text(
                    text = stringResource(R.string.genre_sheet_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                ) {
                    itemsIndexed(items = loadedTracks, key = { _, track ->
                        track.fileId
                    }) { index, track ->
                        TrackRow(
                            track = track,
                            onClick = {
                                onPlayTracks(loadedTracks, index)
                                hideSheet()
                            },
                            trailing = {
                                TrackOverflowMenu(
                                    track = track,
                                    onEnqueueNext = { onEnqueueNext(track) },
                                    onAddToPlaylist = { onAddToPlaylist(track) },
                                    onViewArtist = { targets ->
                                        hideSheet()
                                        onViewArtist(targets)
                                    },
                                    onViewAlbum = {
                                        hideSheet()
                                        onViewAlbum(track.albumKey)
                                    },
                                    onManageLyrics = { onManageLyrics(track) },
                                    onOpenTrackDetail = { onOpenTrackDetail(track) }
                                )
                            }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
