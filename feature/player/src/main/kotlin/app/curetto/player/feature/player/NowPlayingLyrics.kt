package app.curetto.player.feature.player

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.MarqueeText
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.PlaybackState
import app.curetto.player.core.model.TrackSummary
import kotlinx.coroutines.delay

/**
 * Full-bleed lyrics page shown on top of the player. It owns a `LazyColumn` so it must never be
 * placed inside a vertically scrolling container. Auto-scroll pauses while the user drags the list
 * and for a short grace period after the drag ends.
 */
@Composable
internal fun ExpandedLyricsContent(
    state: PlaybackState,
    track: TrackSummary,
    lyrics: List<LrcLine>,
    durationMs: Long,
    shownPositionMs: Long,
    shownFraction: Float,
    onCollapseLyrics: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onDragUpdate: (Float?) -> Unit,
    onSeekToFraction: (Float) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onCyclePlayOrderMode: () -> Unit,
    onOpenQueue: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val compact = maxHeight < 520.dp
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
                        contentDescription = stringResource(R.string.lyrics_back_to_artwork)
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    MarqueeText(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium
                    )
                    MarqueeText(
                        text = formatArtistsLocalized(track),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.primary
                    )
                }
                IconButton(onClick = onCollapseLyrics) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_lyrics),
                        contentDescription = stringResource(R.string.lyrics_collapse)
                    )
                }
            }
            FullLyricsPane(
                lines = lyrics,
                currentTimeMs = shownPositionMs,
                onLineClick = { line -> onSeek(line.startTimeMs) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
            PlaybackProgressSection(
                durationMs = durationMs,
                shownPositionMs = shownPositionMs,
                shownFraction = shownFraction,
                isPlaying = state.isPlaying,
                onDragUpdate = onDragUpdate,
                onSeekToFraction = onSeekToFraction,
                compact = compact
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = if (compact) 4.dp else 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlayOrderButton(
                    mode = state.playOrderMode,
                    onClick = onCyclePlayOrderMode
                )
                IconButton(onClick = onSkipPrevious) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_skip_previous),
                        contentDescription = stringResource(R.string.action_previous)
                    )
                }
                PlayPauseButton(
                    isPlaying = state.isPlaying,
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
    lines: List<LrcLine>,
    currentTimeMs: Long,
    onLineClick: (LrcLine) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    if (lines.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(DesignR.string.no_lyrics),
                style = MaterialTheme.typography.bodyLarge,
                color = scheme.onSurfaceVariant
            )
        }
        return
    }
    val isTimed = remember(lines) { lines.any { it.startTimeMs > 0L } }
    val activeIndex = remember(lines, currentTimeMs, isTimed) {
        if (!isTimed) {
            -1
        } else {
            lines.indexOfLast { it.startTimeMs <= currentTimeMs }.coerceAtLeast(0)
        }
    }
    val listState = rememberLazyListState()
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    var autoScrollPaused by remember { mutableStateOf(false) }
    LaunchedEffect(isDragged) {
        if (isDragged) {
            autoScrollPaused = true
        } else if (autoScrollPaused) {
            delay(3_000L)
            autoScrollPaused = false
        }
    }
    LaunchedEffect(activeIndex, autoScrollPaused, isTimed) {
        if (!isTimed || activeIndex < 0 || autoScrollPaused) return@LaunchedEffect
        val viewportHeight = listState.layoutInfo.viewportSize.height
        val activeItem = listState.layoutInfo.visibleItemsInfo.firstOrNull {
            it.index == activeIndex
        }
        val itemHeight = activeItem?.size
            ?: listState.layoutInfo.visibleItemsInfo.firstOrNull()?.size
            ?: 0
        val centerOffset = if (viewportHeight > 0) {
            -(viewportHeight / 2 - itemHeight / 2)
        } else {
            0
        }
        listState.animateScrollToItem(index = activeIndex, scrollOffset = centerOffset)
    }
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        itemsIndexed(
            items = lines,
            key = { index, line -> "${line.startTimeMs}_$index" }
        ) { index, line ->
            FullLyricLine(
                line = line,
                isActive = isTimed && index == activeIndex,
                isTimed = isTimed,
                onClick = { onLineClick(line) }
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
            .clickable(enabled = isTimed, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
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
