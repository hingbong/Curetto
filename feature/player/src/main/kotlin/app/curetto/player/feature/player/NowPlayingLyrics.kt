package app.curetto.player.feature.player

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.LyricTimeline
import app.curetto.player.core.designsystem.component.MarqueeText
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.PlayOrderMode
import app.curetto.player.core.model.TrackSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private const val LYRICS_SCROLL_GRACE_MS = 3_000L
private const val WAIT_FOR_USER_SCROLL = -1L

internal fun remainingLyricsScrollDelay(deadlineMs: Long, nowMs: Long): Long =
    if (deadlineMs == WAIT_FOR_USER_SCROLL) {
        LYRICS_SCROLL_GRACE_MS
    } else {
        (deadlineMs - nowMs).coerceIn(0L, LYRICS_SCROLL_GRACE_MS)
    }

/**
 * Full-bleed lyrics page shown on top of the player. It owns a `LazyColumn` so it must never be
 * placed inside a vertically scrolling container. Auto-scroll pauses while the user scrolls the
 * list (drag or fling) and for a short grace period afterwards; a position the user parked with
 * the active line still in view is not overwritten.
 */
@Composable
internal fun ExpandedLyricsContent(
    track: TrackSummary,
    lyrics: List<LrcLine>,
    durationMs: Long,
    shownPositionMs: Long,
    shownFraction: Float,
    animateFraction: Boolean,
    isPlaying: Boolean,
    playOrderMode: PlayOrderMode,
    onCollapseLyrics: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekToPosition: (Long) -> Unit,
    onDragUpdate: (Float?) -> Unit,
    onSeekToFraction: (Float) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onCyclePlayOrderMode: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenLyricsManager: () -> Unit = {}
) {
    val scheme = MaterialTheme.colorScheme
    val onLineClick: (LrcLine) -> Unit = remember(onSeekToPosition) {
        { line: LrcLine -> onSeekToPosition(line.startTimeMs) }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val compact = maxHeight < COMPACT_LANDSCAPE_MAX_HEIGHT
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = if (compact) 0.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onCollapseLyrics) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_keyboard_arrow_down),
                        contentDescription = stringResource(R.string.lyrics_back_to_artwork),
                        tint = scheme.onSurface
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    MarqueeText(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurface
                    )
                    MarqueeText(
                        text = formatArtistsLocalized(track),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onOpenLyricsManager,
                    modifier = Modifier.testTag("lyrics_manage_button")
                ) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_tune),
                        contentDescription = stringResource(R.string.lyrics_manage),
                        tint = scheme.onSurface
                    )
                }
                IconButton(onClick = onCollapseLyrics) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_lyrics),
                        contentDescription = stringResource(R.string.lyrics_collapse),
                        tint = scheme.onSurface
                    )
                }
            }
            FullLyricsPane(
                trackFileId = track.fileId,
                lines = lyrics,
                currentTimeMs = shownPositionMs,
                onLineClick = onLineClick,
                onOpenLyricsManager = onOpenLyricsManager,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
            PlaybackProgressSection(
                trackFileId = track.fileId,
                durationMs = durationMs,
                shownPositionMs = shownPositionMs,
                shownFraction = shownFraction,
                isPlaying = isPlaying,
                onDragUpdate = onDragUpdate,
                onSeekToFraction = onSeekToFraction,
                animateFraction = animateFraction
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = if (compact) 4.dp else 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlayOrderButton(
                    mode = playOrderMode,
                    onClick = onCyclePlayOrderMode
                )
                IconButton(onClick = onSkipPrevious) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_skip_previous),
                        contentDescription = stringResource(R.string.action_previous)
                    )
                }
                PlayPauseButton(
                    isPlaying = isPlaying,
                    onClick = onTogglePlayPause,
                    size = if (compact) 48.dp else 56.dp,
                    iconSize = if (compact) 26.dp else 30.dp
                )
                IconButton(onClick = onSkipNext) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_skip_next),
                        contentDescription = stringResource(R.string.action_next)
                    )
                }
                IconButton(onClick = onOpenQueue) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_queue_music),
                        contentDescription = stringResource(R.string.action_queue)
                    )
                }
            }
        }
    }
}

/**
 * Lyrics list with an active-line highlight. Untimed lyrics (every `startTimeMs == 0L`) stay plain
 * and never fake a highlighted line or scroll themselves.
 */
@Composable
private fun FullLyricsPane(
    trackFileId: Long,
    lines: List<LrcLine>,
    currentTimeMs: Long,
    onLineClick: (LrcLine) -> Unit,
    onOpenLyricsManager: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    if (lines.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(DesignR.string.no_lyrics),
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                FilledTonalButton(onClick = onOpenLyricsManager) {
                    Text(stringResource(R.string.lyrics_manage))
                }
            }
        }
        return
    }
    val timeline = remember(lines) { LyricTimeline(lines) }
    val isTimed = timeline.isTimed
    val activeIndex = remember(timeline, currentTimeMs, isTimed) {
        if (!isTimed) {
            -1
        } else {
            timeline.activeIndexAt(currentTimeMs)
        }
    }
    FullLyricsList(
        trackFileId = trackFileId,
        lines = lines,
        isTimed = isTimed,
        activeIndex = activeIndex,
        onLineClick = onLineClick,
        modifier = modifier
    )
}

@Composable
private fun FullLyricsList(
    trackFileId: Long,
    lines: List<LrcLine>,
    isTimed: Boolean,
    activeIndex: Int,
    onLineClick: (LrcLine) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    val isScrollInProgress = listState.isScrollInProgress
    var resumeFollowAtMs by rememberSaveable(trackFileId) { mutableLongStateOf(0L) }
    val autoScrollPaused = resumeFollowAtMs != 0L
    var preserveUserPosition by rememberSaveable(trackFileId) { mutableStateOf(false) }
    var programmaticScroll by remember(trackFileId) { mutableStateOf(false) }
    var lastScrolledTrackId by rememberSaveable { mutableStateOf(trackFileId) }
    LaunchedEffect(trackFileId) {
        if (lastScrolledTrackId != trackFileId) {
            lastScrolledTrackId = trackFileId
            listState.scrollToItem(0)
        }
    }
    LaunchedEffect(trackFileId, isDragged, isScrollInProgress, programmaticScroll) {
        val userScrolling = isDragged || (isScrollInProgress && !programmaticScroll)
        if (userScrolling) {
            resumeFollowAtMs = WAIT_FOR_USER_SCROLL
            preserveUserPosition = true
        } else if (!isScrollInProgress && autoScrollPaused) {
            val now = SystemClock.elapsedRealtime()
            val remaining = remainingLyricsScrollDelay(resumeFollowAtMs, now)
            resumeFollowAtMs = now + remaining
            delay(remaining)
            resumeFollowAtMs = 0L
        }
    }
    LaunchedEffect(trackFileId, activeIndex, autoScrollPaused, isTimed) {
        if (!isTimed || activeIndex < 0 || autoScrollPaused) return@LaunchedEffect
        val layoutInfo = snapshotFlow { listState.layoutInfo }.first {
            it.viewportSize.height > 0 && it.visibleItemsInfo.isNotEmpty()
        }
        val viewportHeight = layoutInfo.viewportSize.height
        val activeItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIndex }
        if (preserveUserPosition && activeItem != null &&
            activeItem.offset >= layoutInfo.viewportStartOffset &&
            activeItem.offset + activeItem.size <= layoutInfo.viewportEndOffset
        ) {
            return@LaunchedEffect
        }
        val itemHeight = activeItem?.size ?: layoutInfo.visibleItemsInfo.first().size
        val centerOffset = -((viewportHeight - itemHeight).coerceAtLeast(0) / 2)
        programmaticScroll = true
        try {
            listState.animateScrollToItem(index = activeIndex, scrollOffset = centerOffset)
            preserveUserPosition = false
        } finally {
            programmaticScroll = false
        }
    }
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        itemsIndexed(
            items = lines,
            key = { index, line -> "${trackFileId}_${line.startTimeMs}_$index" }
        ) { index, line ->
            val onClick = remember(line, onLineClick) { { onLineClick(line) } }
            FullLyricLine(
                line = line,
                isActive = isTimed && index == activeIndex,
                isTimed = isTimed,
                onClick = onClick
            )
        }
    }
}

@Composable
private fun FullLyricLine(
    line: LrcLine,
    isActive: Boolean,
    isTimed: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val primaryColor by animateColorAsState(
        targetValue = when {
            !isTimed -> scheme.onSurface
            isActive -> scheme.primary
            else -> scheme.onSurface.copy(alpha = 0.45f)
        },
        animationSpec = tween(220),
        label = "lyricPrimaryColor"
    )
    val secondaryColor by animateColorAsState(
        targetValue = when {
            !isTimed -> scheme.onSurfaceVariant
            isActive -> scheme.onSurfaceVariant
            else -> scheme.onSurfaceVariant.copy(alpha = 0.45f)
        },
        animationSpec = tween(220),
        label = "lyricSecondaryColor"
    )
    val transliterationColor by animateColorAsState(
        targetValue = when {
            !isTimed || isActive -> scheme.onSurfaceVariant.copy(alpha = 0.72f)
            else -> scheme.onSurfaceVariant.copy(alpha = 0.38f)
        },
        animationSpec = tween(220),
        label = "lyricTransliterationColor"
    )
    val activeScale by animateFloatAsState(
        targetValue = if (isActive) 1.06f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "lyricScale"
    )
    val transliteration = line.transliterationText?.takeIf { it.isNotBlank() }
    val secondary = line.secondaryText?.takeIf { it.isNotBlank() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(enabled = isTimed, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = line.primaryText,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (isActive) FontWeight.Bold else null,
            color = primaryColor,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = activeScale
                    scaleY = activeScale
                }
        )
        if (transliteration != null) {
            Text(
                text = transliteration,
                style = MaterialTheme.typography.bodySmall,
                color = transliterationColor,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp)
            )
        }
        if (secondary != null) {
            Text(
                text = secondary,
                style = MaterialTheme.typography.bodyMedium,
                color = secondaryColor,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp)
            )
        }
    }
}
