package app.curetto.player.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import app.curetto.player.core.designsystem.component.TrackArtistTargets
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.theme.LocalMiniPlayerPadding
import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.feature.library.components.DraggableFastIndexBar
import app.curetto.player.feature.library.components.DraggableFastScrollbar
import app.curetto.player.feature.library.components.FAST_SCROLLBAR_TOUCH_GUTTER
import app.curetto.player.feature.library.components.TrackOverflowMenu
import app.curetto.player.feature.library.components.TrackRow
import app.curetto.player.feature.library.components.formatYearMonth
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// Right-hand slot reserved for the fast index touch target so it never overlaps row actions:
// 4.dp outer end margin + 48.dp rail touch width (FastIndexBar RAIL_TOUCH_WIDTH).
private val FAST_INDEX_TOUCH_GUTTER = 52.dp
private const val LOCATE_TIMEOUT_MS = 5_000L

@Composable
internal fun SongsTab(
    pagingItems: LazyPagingItems<SongsPagingItem>,
    sectionStarts: Map<String, Int>,
    query: String,
    activeSongsQuery: String,
    currentPlayingFileId: Long?,
    locateRequest: LocateTrackRequest?,
    onLocateConsumed: (Long) -> Unit,
    onPlay: (TrackSummary, String) -> Unit,
    sortField: TrackSortField,
    onEnqueueNext: (TrackSummary) -> Unit,
    onAddToPlaylist: (TrackSummary) -> Unit,
    onViewArtist: (TrackArtistTargets) -> Unit,
    onViewAlbum: (String) -> Unit,
    onManageLyrics: (TrackSummary) -> Unit,
    onOpenTrackDetail: (TrackSummary) -> Unit,
    onScrollableChange: (Boolean) -> Unit,
    bottomPadding: Dp = LocalMiniPlayerPadding.current + 16.dp,
    isCompactHeight: Boolean = false
) {
    val cacheWindow = remember { LazyLayoutCacheWindow(ahead = 400.dp, behind = 200.dp) }
    val listState = rememberLazyListState()
    val currentActiveSongsQuery by rememberUpdatedState(activeSongsQuery)
    val currentOnLocateConsumed by rememberUpdatedState(onLocateConsumed)
    val canScroll by remember(listState) {
        derivedStateOf { listState.canScrollForward || listState.canScrollBackward }
    }
    LaunchedEffect(canScroll) {
        onScrollableChange(canScroll)
    }

    var highlightedFileId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(locateRequest) {
        val request = locateRequest ?: return@LaunchedEffect

        suspend fun scrollTo(index: Int) {
            if (abs(listState.firstVisibleItemIndex - index) > 30) {
                listState.scrollToItem(index, scrollOffset = -120)
            } else {
                listState.animateScrollToItem(index, scrollOffset = -120)
            }
        }

        try {
            withTimeoutOrNull(LOCATE_TIMEOUT_MS) {
                while (true) {
                    snapshotFlow {
                        val snapshot = pagingItems.itemSnapshotList
                        val loadedGeneration = snapshot.firstOrNull { it != null }?.queryGeneration
                        Triple(
                            currentActiveSongsQuery.isEmpty() &&
                                pagingItems.loadState.refresh is LoadState.NotLoading,
                            loadedGeneration,
                            snapshot
                        )
                    }.first { (ready, loadedGeneration, snapshot) ->
                        ready &&
                            snapshot.isNotEmpty() &&
                            loadedGeneration == request.requiredQueryGeneration
                    }
                    val count = pagingItems.itemCount
                    if (count == 0) continue
                    val snapshotBefore = pagingItems.itemSnapshotList
                    if (request.itemIndex !in 0 until count) {
                        val fallbackIndex = (0 until count).firstOrNull { index ->
                            val entry = pagingItems.peek(index)
                            entry != null &&
                                entry.queryGeneration == request.requiredQueryGeneration &&
                                entry.item.track.fileId == request.fileId
                        }
                        if (fallbackIndex != null) {
                            scrollTo(fallbackIndex)
                            highlightedFileId = request.fileId
                            return@withTimeoutOrNull
                        }
                        snapshotFlow { pagingItems.itemSnapshotList }
                            .first { snapshot -> snapshot !== snapshotBefore }
                        continue
                    }
                    val targetIndex = request.itemIndex
                    if (pagingItems.peek(targetIndex) == null) {
                        scrollTo(targetIndex)
                    }
                    val settledState = snapshotFlow {
                        val snapshot = pagingItems.itemSnapshotList
                        val loadedGeneration = snapshot.firstOrNull { it != null }?.queryGeneration
                        val inBounds = targetIndex in snapshot.indices
                        val row = if (inBounds) snapshot[targetIndex] else null
                        Triple(loadedGeneration, inBounds, row)
                    }.first { (loadedGeneration, inBounds, row) ->
                        loadedGeneration != request.requiredQueryGeneration ||
                            !inBounds ||
                            row != null
                    }
                    val (settledGeneration, inBounds, settledRow) = settledState
                    if (settledGeneration != request.requiredQueryGeneration || !inBounds) {
                        continue
                    }
                    val currentCount = pagingItems.itemCount
                    val matchedIndex = if (
                        settledRow != null &&
                        settledRow.queryGeneration == request.requiredQueryGeneration &&
                        settledRow.item.track.fileId == request.fileId
                    ) {
                        targetIndex
                    } else {
                        (0 until currentCount).firstOrNull { index ->
                            val entry = pagingItems.peek(index)
                            entry != null &&
                                entry.queryGeneration == request.requiredQueryGeneration &&
                                entry.item.track.fileId == request.fileId
                        }
                    }
                    if (matchedIndex != null) {
                        scrollTo(matchedIndex)
                        highlightedFileId = request.fileId
                        return@withTimeoutOrNull
                    }
                    snapshotFlow { pagingItems.itemSnapshotList }
                        .first { snapshot -> snapshot !== snapshotBefore }
                }
            }
        } finally {
            currentOnLocateConsumed(request.token)
        }
    }

    LaunchedEffect(highlightedFileId) {
        val highlighted = highlightedFileId ?: return@LaunchedEffect
        delay(1_800L)
        if (highlightedFileId == highlighted) {
            highlightedFileId = null
        }
    }

    if (pagingItems.itemCount == 0) {
        when (pagingItems.loadState.refresh) {
            is LoadState.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            is LoadState.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.songs_load_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Button(onClick = { pagingItems.retry() }) {
                        Text(text = stringResource(R.string.songs_retry))
                    }
                }
            }
            is LoadState.NotLoading -> {
                EmptyTabMessage(
                    if (query.isBlank()) {
                        stringResource(R.string.songs_empty)
                    } else {
                        stringResource(R.string.songs_no_match)
                    }
                )
            }
        }
        return
    }
    val albumFallback = stringResource(R.string.unknown_album)

    Box(modifier = Modifier.fillMaxSize()) {
        val showFastIndex = sortField == TrackSortField.TITLE ||
            sortField == TrackSortField.ARTIST
        val showFastIndexRail = showFastIndex && sectionStarts.isNotEmpty()
        val showFastScrollbar = !showFastIndexRail && canScroll
        LazyColumn(
            state = listState,
            cacheWindow = cacheWindow,
            modifier = Modifier.fillMaxSize(),
            // End-only inset keeps the rail touch strip clear of rows and their trailing
            // overflow buttons without changing top/bottom spacing or item indices.
            contentPadding = PaddingValues(
                end = when {
                    showFastIndexRail -> FAST_INDEX_TOUCH_GUTTER
                    showFastScrollbar -> FAST_SCROLLBAR_TOUCH_GUTTER
                    else -> 0.dp
                },
                bottom = bottomPadding
            )
        ) {
            items(
                count = pagingItems.itemCount,
                key = pagingItems.itemKey { entry -> entry.item.track.fileId },
                contentType = pagingItems.itemContentType { entry ->
                    if (entry.item.sectionHeader != null) "track_with_header" else "track"
                }
            ) { index ->
                val entry = pagingItems[index]
                if (entry == null) {
                    SongPlaceholderRow()
                } else {
                    val item = entry.item
                    val track = item.track
                    Column(modifier = Modifier.fillMaxWidth()) {
                        val header = item.sectionHeader
                        if (header != null) {
                            SectionTitle(
                                text = header.ifBlank { albumFallback },
                                compactHeight = isCompactHeight
                            )
                        }
                        SongTrackRow(
                            track = track,
                            onClick = { onPlay(track, entry.query) },
                            isCurrentPlaying = track.fileId == currentPlayingFileId,
                            isHighlighted = track.fileId == highlightedFileId,
                            onEnqueueNext = { onEnqueueNext(track) },
                            onAddToPlaylist = { onAddToPlaylist(track) },
                            onViewArtist = onViewArtist,
                            onViewAlbum = { onViewAlbum(track.albumKey) },
                            onManageLyrics = { onManageLyrics(track) },
                            onOpenTrackDetail = { onOpenTrackDetail(track) }
                        )
                    }
                }
            }
        }
        if (showFastIndexRail) {
            DraggableFastIndexBar(
                sections = sectionStarts.keys.toList(),
                sectionStarts = sectionStarts,
                listState = listState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(top = 8.dp, bottom = bottomPadding, end = 4.dp)
            )
        } else {
            DraggableFastScrollbar(
                listState = listState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(top = 8.dp, bottom = bottomPadding, end = 4.dp),
                labelForIndex = { index ->
                    val item = index.takeIf { it in 0 until pagingItems.itemCount }
                        ?.let { pagingItems.peek(it)?.item }
                        ?: listState.layoutInfo.visibleItemsInfo.firstOrNull()?.index
                            ?.takeIf { it in 0 until pagingItems.itemCount }
                            ?.let { pagingItems.peek(it)?.item }
                    when (sortField) {
                        TrackSortField.ALBUM ->
                            item?.sectionHeader?.ifBlank { albumFallback }
                                ?: item?.track?.albumName?.ifBlank { albumFallback }
                        TrackSortField.DATE_ADDED ->
                            item?.track?.dateAddedMs?.takeIf { it > 0L }
                                ?.let { formatYearMonth(it) }
                        TrackSortField.DURATION ->
                            item?.track?.let { formatDurationMs(it.durationMs) }
                        TrackSortField.TITLE,
                        TrackSortField.ARTIST -> item?.track?.title
                    }
                }
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String, compactHeight: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = if (compactHeight) 6.dp else 12.dp,
                bottom = if (compactHeight) 2.dp else 4.dp
            )
    )
}

@Composable
private fun SongTrackRow(
    track: TrackSummary,
    onClick: () -> Unit,
    isCurrentPlaying: Boolean,
    isHighlighted: Boolean,
    onEnqueueNext: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onViewArtist: (TrackArtistTargets) -> Unit,
    onViewAlbum: () -> Unit,
    onManageLyrics: () -> Unit,
    onOpenTrackDetail: () -> Unit
) {
    TrackRow(
        track = track,
        onClick = onClick,
        isCurrentPlaying = isCurrentPlaying,
        isHighlighted = isHighlighted,
        trailing = {
            TrackOverflowMenu(
                track = track,
                onEnqueueNext = onEnqueueNext,
                onAddToPlaylist = onAddToPlaylist,
                onViewArtist = onViewArtist,
                onViewAlbum = onViewAlbum,
                onManageLyrics = onManageLyrics,
                onOpenTrackDetail = onOpenTrackDetail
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
