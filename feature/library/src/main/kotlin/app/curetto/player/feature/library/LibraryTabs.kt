package app.curetto.player.feature.library

import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import app.curetto.player.core.designsystem.component.HiResBadge
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.AlbumSummary
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtistSummary
import app.curetto.player.core.model.FolderSummary
import app.curetto.player.core.model.GenreSummary
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.feature.library.components.CreatePlaylistDialog
import app.curetto.player.feature.library.components.DraggableFastIndexBar
import app.curetto.player.feature.library.components.TrackOverflowMenu
import app.curetto.player.feature.library.components.TrackRow
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach

internal fun GridDensity.gridCellMinSize(): Dp = when (this) {
    GridDensity.COMPACT -> 100.dp
    GridDensity.STANDARD -> 156.dp
    GridDensity.RELAXED -> 220.dp
}

private data class LibraryGridMetrics(
    val contentPadding: PaddingValues,
    val spacing: Dp,
    val cardPadding: PaddingValues,
    val artistCardPadding: PaddingValues
)

private fun GridDensity.gridMetrics(): LibraryGridMetrics = when (this) {
    GridDensity.COMPACT -> LibraryGridMetrics(
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 96.dp),
        spacing = 8.dp,
        cardPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        artistCardPadding = PaddingValues(8.dp)
    )
    GridDensity.STANDARD, GridDensity.RELAXED -> LibraryGridMetrics(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        spacing = 12.dp,
        cardPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        artistCardPadding = PaddingValues(12.dp)
    )
}

@Composable
internal fun EmptyTabMessage(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/** Section label for a track sort key (A-Z, kana, kanji for unresolved kanji, or #). */
internal fun sectionKeyFor(sortKey: String?): String = JapaneseSorting.sectionKey(sortKey)

@StringRes
private fun trackSortLabelRes(field: TrackSortField): Int = when (field) {
    TrackSortField.TITLE -> R.string.sort_field_title
    TrackSortField.ARTIST -> R.string.sort_field_artist
    TrackSortField.ALBUM -> R.string.sort_field_album
    TrackSortField.DATE_ADDED -> R.string.sort_field_date_added
    TrackSortField.DURATION -> R.string.sort_field_duration
}

@StringRes
private fun albumSortLabelRes(field: AlbumSortField): Int = when (field) {
    AlbumSortField.TITLE -> R.string.sort_field_title
    AlbumSortField.ARTIST -> R.string.sort_field_artist
    AlbumSortField.YEAR -> R.string.sort_field_year
    AlbumSortField.TRACK_COUNT -> R.string.sort_field_track_count
}

@StringRes
private fun artistSortLabelRes(field: ArtistSortField): Int = when (field) {
    ArtistSortField.NAME -> R.string.sort_field_name
    ArtistSortField.TRACK_COUNT -> R.string.sort_field_track_count
    ArtistSortField.ALBUM_COUNT -> R.string.sort_field_album_count
}

@StringRes
private fun playlistSortLabelRes(field: PlaylistSortField): Int = when (field) {
    PlaylistSortField.NAME -> R.string.sort_field_name
    PlaylistSortField.UPDATED_AT -> R.string.sort_field_updated_at
    PlaylistSortField.TRACK_COUNT -> R.string.sort_field_track_count
}

@Composable
private fun <T> SortSelectorChip(
    field: T,
    direction: SortDirection,
    options: List<T>,
    labelFor: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val directionLabel = stringResource(
        if (direction == SortDirection.ASCENDING) {
            R.string.sort_ascending
        } else {
            R.string.sort_descending
        }
    )
    val directionIcon = if (direction == SortDirection.ASCENDING) {
        Icons.Filled.ArrowUpward
    } else {
        Icons.Filled.ArrowDownward
    }
    Box(modifier = modifier) {
        FilterChip(
            selected = true,
            onClick = { expanded = true },
            label = {
                Text(
                    text = labelFor(field),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Filled.Sort,
                    contentDescription = stringResource(R.string.sort_by)
                )
            },
            trailingIcon = {
                Icon(
                    imageVector = directionIcon,
                    contentDescription = directionLabel
                )
            }
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { option ->
                val selected = option == field
                DropdownMenuItem(
                    text = {
                        Text(
                            text = labelFor(option),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                    trailingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = directionIcon,
                                contentDescription = directionLabel,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else {
                        null
                    }
                )
            }
        }
    }
}

@Composable
private fun SongsActionButton(text: String, icon: ImageVector, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 36.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = text, maxLines = 1)
    }
}

/**
 * Fades the viewport edges of a horizontally scrollable row while it can scroll in that direction.
 * Apply this before the scroll modifier so the fades stay pinned to the viewport, not the content.
 */
private fun Modifier.horizontalFadeEdge(scrollState: ScrollState): Modifier =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .drawWithContent {
            drawContent()
            val leftFadeWidth = 12.dp.toPx()
            val rightFadeWidth = 16.dp.toPx()
            if (scrollState.canScrollBackward) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, Color.Black),
                        startX = 0f,
                        endX = leftFadeWidth
                    ),
                    size = Size(leftFadeWidth, size.height),
                    blendMode = BlendMode.DstIn
                )
            }
            if (scrollState.canScrollForward) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Black, Color.Transparent),
                        startX = size.width - rightFadeWidth,
                        endX = size.width
                    ),
                    topLeft = Offset(size.width - rightFadeWidth, 0f),
                    size = Size(rightFadeWidth, size.height),
                    blendMode = BlendMode.DstIn
                )
            }
        }

@Composable
internal fun SongsTab(
    pagingItems: LazyPagingItems<SongListItem>,
    sectionStarts: Map<String, Int>,
    query: String,
    currentPlayingFileId: Long?,
    locateRequest: LocateTrackRequest?,
    onLocateConsumed: (Long) -> Unit,
    onPlay: (TrackSummary) -> Unit,
    onPlayAll: () -> Unit,
    onPlayRandom: () -> Unit,
    onSmartPick: () -> Unit,
    sortField: TrackSortField,
    sortDirection: SortDirection,
    onSortSelect: (TrackSortField) -> Unit,
    onEnqueueNext: (TrackSummary) -> Unit,
    onAddToPlaylist: (TrackSummary) -> Unit
) {
    val listState = rememberLazyListState()
    val actionsScrollState = rememberScrollState()
    if (pagingItems.itemCount == 0) {
        if (pagingItems.loadState.refresh is LoadState.Loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            EmptyTabMessage(
                if (query.isBlank()) {
                    stringResource(R.string.songs_empty)
                } else {
                    stringResource(R.string.songs_no_match)
                }
            )
        }
        return
    }
    val albumFallback = stringResource(R.string.unknown_album)
    var highlightedFileId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(locateRequest, pagingItems.loadState.refresh, pagingItems.itemCount) {
        val request = locateRequest ?: return@LaunchedEffect
        if (pagingItems.loadState.refresh !is LoadState.NotLoading) return@LaunchedEffect
        val targetIndex = request.itemIndex
        if (targetIndex !in 0 until pagingItems.itemCount) return@LaunchedEffect

        suspend fun scrollToTarget() {
            if (abs(listState.firstVisibleItemIndex - targetIndex) > 30) {
                listState.scrollToItem(targetIndex, scrollOffset = -120)
            } else {
                listState.animateScrollToItem(targetIndex, scrollOffset = -120)
            }
        }

        // Only highlight and consume once the row currently presented at targetIndex is the
        // requested track. peek() is null for placeholders (a far target page is still loading),
        // and it may be a different track or a section header while Paging still holds the old
        // filtered data after a queued query clear; neither state may consume the request.
        // snapshotFlow observes the presented row so the effect resumes when Paging publishes
        // new data (page load, query clearing, refresh); the LaunchedEffect keys restart it on
        // refresh/item count changes.
        //
        // A placeholder scroll is what makes Paging fetch the page containing a far target. Do
        // not scroll for a stale non-matching row; wait for the Paging data to catch up instead.
        snapshotFlow {
            if (targetIndex !in 0 until pagingItems.itemCount) {
                null
            } else {
                pagingItems.peek(targetIndex)
            }
        }
            .onEach { row ->
                when {
                    targetIndex !in 0 until pagingItems.itemCount -> Unit
                    row == null -> scrollToTarget()
                    row is SongListItem.Track && row.summary.fileId == request.fileId ->
                        scrollToTarget()
                }
            }
            .first { row ->
                row is SongListItem.Track && row.summary.fileId == request.fileId
            }

        highlightedFileId = request.fileId
        onLocateConsumed(request.token)
    }

    LaunchedEffect(highlightedFileId) {
        val highlighted = highlightedFileId ?: return@LaunchedEffect
        delay(1_800L)
        if (highlightedFileId == highlighted) {
            highlightedFileId = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalFadeEdge(actionsScrollState)
                    .horizontalScroll(actionsScrollState),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SongsActionButton(
                    text = stringResource(R.string.play_all),
                    icon = Icons.Filled.PlayArrow,
                    onClick = onPlayAll
                )
                SongsActionButton(
                    text = stringResource(R.string.play_random),
                    icon = Icons.Filled.Shuffle,
                    onClick = onPlayRandom
                )
                SongsActionButton(
                    text = stringResource(R.string.songs_play_smart),
                    icon = Icons.Filled.AutoAwesome,
                    onClick = onSmartPick
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            SortSelectorChip(
                field = sortField,
                direction = sortDirection,
                options = TrackSortField.entries,
                labelFor = { field -> stringResource(trackSortLabelRes(field)) },
                onSelect = onSortSelect
            )
        }
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize()
            ) {
                items(
                    count = pagingItems.itemCount,
                    key = pagingItems.itemKey { item ->
                        when (item) {
                            is SongListItem.Header -> "header_${item.anchorFileId}"
                            is SongListItem.Track -> item.summary.fileId
                        }
                    },
                    contentType = pagingItems.itemContentType { item ->
                        when (item) {
                            is SongListItem.Header -> "header"
                            is SongListItem.Track -> "track"
                        }
                    }
                ) { index ->
                    when (val item = pagingItems[index]) {
                        null -> SongPlaceholderRow()
                        is SongListItem.Header -> SectionTitle(
                            text = item.sectionKey.ifBlank { albumFallback }
                        )
                        is SongListItem.Track -> {
                            val track = item.summary
                            SongTrackRow(
                                track = track,
                                onClick = { onPlay(track) },
                                isCurrentPlaying = track.fileId == currentPlayingFileId,
                                isHighlighted = track.fileId == highlightedFileId,
                                onEnqueueNext = { onEnqueueNext(track) },
                                onAddToPlaylist = { onAddToPlaylist(track) }
                            )
                        }
                    }
                }
                item(key = "songs_end_spacer") {
                    Spacer(modifier = Modifier.height(96.dp))
                }
            }
            val showFastIndex = sortField == TrackSortField.TITLE ||
                sortField == TrackSortField.ARTIST
            if (showFastIndex && sectionStarts.isNotEmpty()) {
                DraggableFastIndexBar(
                    sections = sectionStarts.keys.toList(),
                    sectionStarts = sectionStarts,
                    listState = listState,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .padding(top = 8.dp, bottom = 92.dp, end = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
    )
}

@Composable
private fun SongTrackRow(
    track: TrackSummary,
    onClick: () -> Unit,
    isCurrentPlaying: Boolean,
    isHighlighted: Boolean,
    onEnqueueNext: () -> Unit,
    onAddToPlaylist: () -> Unit
) {
    TrackRow(
        track = track,
        onClick = onClick,
        isCurrentPlaying = isCurrentPlaying,
        isHighlighted = isHighlighted,
        trailing = {
            TrackOverflowMenu(
                onEnqueueNext = onEnqueueNext,
                onAddToPlaylist = onAddToPlaylist
            )
        }
    )
}

/** Fixed-height stand-in for an unloaded paging row so scroll positions stay stable. */
@Composable
private fun SongPlaceholderRow() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
    )
}

@Composable
internal fun AlbumsTab(
    albums: List<AlbumSummary>,
    query: String,
    gridMinSize: Dp,
    gridDensity: GridDensity,
    sortField: AlbumSortField,
    sortDirection: SortDirection,
    onSortSelect: (AlbumSortField) -> Unit,
    onOpenAlbum: (String) -> Unit
) {
    val gridState = rememberLazyGridState()
    val gridMetrics = gridDensity.gridMetrics()
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            SortSelectorChip(
                field = sortField,
                direction = sortDirection,
                options = AlbumSortField.entries,
                labelFor = { field -> stringResource(albumSortLabelRes(field)) },
                onSelect = onSortSelect
            )
        }
        if (albums.isEmpty()) {
            EmptyTabMessage(
                text = if (query.isNotBlank()) {
                    stringResource(R.string.library_search_no_match)
                } else {
                    stringResource(R.string.albums_empty)
                },
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = gridMinSize),
                modifier = Modifier.weight(1f),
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
        }
    }
}

@Composable
private fun AlbumCard(album: AlbumSummary, contentPadding: PaddingValues, onClick: () -> Unit) {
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
            )
            Column(modifier = Modifier.padding(contentPadding)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = album.albumName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (album.hasHiResTrack) {
                        HiResBadge(modifier = Modifier.padding(start = 6.dp))
                    }
                }
                val subtitle = listOfNotNull(
                    album.displayArtist.takeIf { it.isNotBlank() },
                    album.year?.toString()
                ).joinToString(separator = " · ")
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.track_count, album.trackCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun ArtistsTab(
    artists: List<ArtistSummary>,
    query: String,
    gridMinSize: Dp,
    gridDensity: GridDensity,
    sortField: ArtistSortField,
    sortDirection: SortDirection,
    onSortSelect: (ArtistSortField) -> Unit,
    onOpenArtist: (String) -> Unit
) {
    val gridState = rememberLazyGridState()
    val gridMetrics = gridDensity.gridMetrics()
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            SortSelectorChip(
                field = sortField,
                direction = sortDirection,
                options = ArtistSortField.entries,
                labelFor = { field -> stringResource(artistSortLabelRes(field)) },
                onSelect = onSortSelect
            )
        }
        if (artists.isEmpty()) {
            EmptyTabMessage(
                text = if (query.isNotBlank()) {
                    stringResource(R.string.library_search_no_match)
                } else {
                    stringResource(R.string.artists_empty)
                },
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = gridMinSize),
                modifier = Modifier.weight(1f),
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
        }
    }
}

@Composable
private fun ArtistCard(artist: ArtistSummary, contentPadding: PaddingValues, onClick: () -> Unit) {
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
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = stringResource(
                    R.string.artist_summary,
                    artist.trackCount,
                    artist.albumCount
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun FoldersTab(
    folders: List<FolderSummary>,
    query: String,
    onOpenFolder: (String) -> Unit
) {
    val listState = rememberLazyListState()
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
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp)
    ) {
        listItems(items = folders, key = { it.relativePath }) { folder ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenFolder(folder.relativePath) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Folder,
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
                    text = stringResource(R.string.track_count, folder.trackCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun PlaylistsTab(
    playlists: List<PlaylistSummary>,
    query: String,
    gridMinSize: Dp,
    gridDensity: GridDensity,
    sortField: PlaylistSortField,
    sortDirection: SortDirection,
    onSortSelect: (PlaylistSortField) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onCreatePlaylist: (String) -> Unit
) {
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    val gridMetrics = gridDensity.gridMetrics()
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SortSelectorChip(
                field = sortField,
                direction = sortDirection,
                options = PlaylistSortField.entries,
                labelFor = { field -> stringResource(playlistSortLabelRes(field)) },
                onSelect = onSortSelect
            )
            FilledTonalButton(onClick = { showCreateDialog = true }) {
                Icon(imageVector = Icons.Filled.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.playlists_create))
            }
        }
        if (playlists.isEmpty()) {
            EmptyTabMessage(
                text = if (query.isNotBlank()) {
                    stringResource(R.string.library_search_no_match)
                } else {
                    stringResource(R.string.playlists_empty)
                },
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = gridMinSize),
                modifier = Modifier.weight(1f),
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
        }
    }
    if (showCreateDialog) {
        CreatePlaylistDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name ->
                showCreateDialog = false
                onCreatePlaylist(name)
            }
        )
    }
}

@Composable
private fun PlaylistCard(
    playlist: PlaylistSummary,
    contentPadding: PaddingValues,
    onClick: () -> Unit
) {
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = playlist.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    text = stringResource(R.string.track_count, playlist.trackCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
    onPlayTracks: (List<TrackSummary>, Int) -> Unit
) {
    var selectedGenre by remember { mutableStateOf<GenreSummary?>(null) }
    val listState = rememberLazyListState()
    if (genres.isEmpty()) {
        EmptyTabMessage(
            text = if (query.isNotBlank()) {
                stringResource(R.string.library_search_no_match)
            } else {
                stringResource(R.string.genres_empty)
            }
        )
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp)
    ) {
        listItems(items = genres, key = { it.name }) { genre ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { selectedGenre = genre }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.MusicNote,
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
                    text = stringResource(R.string.track_count, genre.trackCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    val genre = selectedGenre
    if (genre != null) {
        var genreTracks by remember(genre.name) {
            mutableStateOf<List<TrackSummary>?>(null)
        }
        LaunchedEffect(genre.name) {
            genreTracks = onLoadGenreTracks(genre.name)
        }
        ModalBottomSheet(onDismissRequest = { selectedGenre = null }) {
            Text(
                text = stringResource(R.string.genre_sheet_title, genre.name),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            val loadedTracks = genreTracks
            when {
                loadedTracks == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
                loadedTracks.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.genre_sheet_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
                else -> {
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
                                    selectedGenre = null
                                }
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
