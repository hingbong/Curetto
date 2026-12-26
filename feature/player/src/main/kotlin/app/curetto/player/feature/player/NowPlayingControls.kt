package app.curetto.player.feature.player

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.fixedLineHeightSlot
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.model.PlayOrderMode

@Composable
internal fun PlaybackProgressSection(
    durationMs: Long,
    shownPositionMs: Long,
    shownFraction: Float,
    isPlaying: Boolean,
    onDragUpdate: (Float?) -> Unit,
    onSeekToFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth()) {
        PlaybackScrubber(
            durationMs = durationMs,
            shownFraction = shownFraction,
            isPlaying = isPlaying,
            onDragUpdate = onDragUpdate,
            onSeekToFraction = onSeekToFraction,
            compact = compact
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatDurationMs(shownPositionMs),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant
            )
            Text(
                text = formatDurationMs(durationMs),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PlaybackScrubber(
    durationMs: Long,
    shownFraction: Float,
    isPlaying: Boolean,
    onDragUpdate: (Float?) -> Unit,
    onSeekToFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    var barWidthPx by remember { mutableIntStateOf(0) }
    val fractionAt: (Float) -> Float = { x ->
        if (barWidthPx > 0) (x / barWidthPx.toFloat()).coerceIn(0f, 1f) else 0f
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(if (compact) 36.dp else 48.dp)
            .onSizeChanged { barWidthPx = it.width }
            .pointerInput(durationMs) {
                var currentFraction: Float? = null
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val fraction = fractionAt(offset.x)
                        currentFraction = fraction
                        onDragUpdate(fraction)
                    },
                    onHorizontalDrag = { change, _ ->
                        val fraction = fractionAt(change.position.x)
                        currentFraction = fraction
                        onDragUpdate(fraction)
                    },
                    onDragEnd = {
                        val fraction = currentFraction
                        currentFraction = null
                        onDragUpdate(null)
                        if (fraction != null && durationMs > 0L) onSeekToFraction(fraction)
                    },
                    onDragCancel = {
                        currentFraction = null
                        onDragUpdate(null)
                    }
                )
            }
            .pointerInput(durationMs) {
                detectTapGestures { offset ->
                    if (durationMs > 0L) onSeekToFraction(fractionAt(offset.x))
                }
            },
        contentAlignment = Alignment.Center
    ) {
        LinearWavyProgressIndicator(
            progress = { shownFraction },
            modifier = Modifier.fillMaxWidth(),
            color = scheme.primary,
            trackColor = scheme.surfaceVariant,
            amplitude = { if (isPlaying) 1f else 0f }
        )
    }
}

@Composable
internal fun PlayOrderButton(
    mode: PlayOrderMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val labelSmallStyle = MaterialTheme.typography.labelSmall
    val iconRes = when (mode) {
        PlayOrderMode.SEQUENTIAL -> DesignR.drawable.ic_shuffle
        PlayOrderMode.SHUFFLE -> DesignR.drawable.ic_shuffle_on
        PlayOrderMode.SMART_PICK -> DesignR.drawable.ic_auto_awesome
    }
    val description = when (mode) {
        PlayOrderMode.SEQUENTIAL -> stringResource(R.string.order_desc_sequential)
        PlayOrderMode.SHUFFLE -> stringResource(R.string.order_desc_shuffle)
        PlayOrderMode.SMART_PICK -> stringResource(R.string.order_desc_smart)
    }
    val badge = when (mode) {
        PlayOrderMode.SEQUENTIAL -> null
        PlayOrderMode.SHUFFLE, PlayOrderMode.SMART_PICK -> stringResource(mode.displayLabelRes())
    }
    val tint = if (mode == PlayOrderMode.SEQUENTIAL) {
        scheme.onSurfaceVariant
    } else {
        scheme.primary
    }
    Box(
        modifier = modifier
            .size(48.dp)
            .testTag("player_order_button"),
        contentAlignment = Alignment.Center
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.fillMaxSize()
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = description,
                tint = tint,
                modifier = Modifier.padding(bottom = if (badge != null) 8.dp else 0.dp)
            )
        }
        if (badge != null) {
            Text(
                text = badge,
                style = labelSmallStyle,
                color = scheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp)
                    .fixedLineHeightSlot(labelSmallStyle)
            )
        }
    }
}

@Composable
internal fun PlayPauseButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 72.dp,
    iconSize: Dp = 36.dp
) {
    FilledIconButton(
        onClick = onClick,
        modifier = modifier.size(size),
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        )
    ) {
        Icon(
            painter = painterResource(
                if (isPlaying) {
                    DesignR.drawable.ic_pause
                } else {
                    DesignR.drawable.ic_play_arrow
                }
            ),
            contentDescription = if (isPlaying) {
                stringResource(R.string.action_pause)
            } else {
                stringResource(R.string.action_play)
            },
            modifier = Modifier.size(iconSize)
        )
    }
}
