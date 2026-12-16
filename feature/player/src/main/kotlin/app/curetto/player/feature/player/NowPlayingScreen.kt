package app.curetto.player.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.player.core.designsystem.component.HiResBadge
import app.curetto.player.core.designsystem.component.TwoLineLyricsView
import app.curetto.player.core.designsystem.format.formatArtists
import app.curetto.player.core.designsystem.format.formatAudioSpec
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.image.AudioArtwork
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.designsystem.theme.CurettoTheme
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.PlaybackState
import app.curetto.player.core.model.RepeatMode

/**
 * Full-screen now playing destination. It owns [NowPlayingViewModel], derives cover colors through
 * [CurettoTheme] and only talks to `PlayerGateway` (never to ExoPlayer / MediaController).
 * Predictive back and system back are handled by the app's Nav3 back stack, which pops
 * NowPlayingKey; the collapse button calls [onCollapse].
 */
@Composable
fun NowPlayingScreen(onCollapse: () -> Unit, modifier: Modifier = Modifier) {
    val viewModel: NowPlayingViewModel = hiltViewModel()
    val state by viewModel.playbackState.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    val artwork = state.currentTrack?.let { track ->
        AudioArtwork(contentUri = track.contentUri, albumKey = track.albumKey)
    }
    CurettoTheme(artwork = artwork, artworkColorMode = preferences.artworkColorMode) {
        NowPlayingContent(
            state = state,
            lyrics = lyrics,
            onCollapse = onCollapse,
            onTogglePlayPause = viewModel::togglePlayPause,
            onSeek = viewModel::seekTo,
            onSkipNext = viewModel::skipNext,
            onSkipPrevious = viewModel::skipPrevious,
            onSetShuffle = viewModel::setShuffle,
            onCycleRepeatMode = viewModel::cycleRepeatMode,
            onSkipToQueueIndex = viewModel::skipToQueueIndex,
            onRemoveFromQueue = viewModel::removeFromQueue,
            onSetSleepMinutes = viewModel::setSleepTimerMinutes,
            onSleepAfterCurrentTrack = viewModel::setSleepAfterCurrentTrack,
            onCancelSleepTimer = viewModel::cancelSleepTimer,
            modifier = modifier
        )
    }
}

@Composable
private fun NowPlayingContent(
    state: PlaybackState,
    lyrics: List<LrcLine>,
    onCollapse: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSetShuffle: (Boolean) -> Unit,
    onCycleRepeatMode: () -> Unit,
    onSkipToQueueIndex: (Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onSetSleepMinutes: (Int) -> Unit,
    onSleepAfterCurrentTrack: () -> Unit,
    onCancelSleepTimer: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showQueue by rememberSaveable { mutableStateOf(false) }
    var showSleepTimer by rememberSaveable { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val backgroundBrush = Brush.verticalGradient(
        colors = listOf(
            scheme.primary.copy(alpha = 0.55f),
            scheme.surface,
            scheme.surfaceContainerLowest
        )
    )
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundBrush)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onCollapse) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = "收起播放页"
                    )
                }
                Text(
                    text = "正在播放",
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                // Keeps the title visually centered against the leading icon.
                Spacer(modifier = Modifier.width(48.dp))
            }

            val track = state.currentTrack
            if (track == null) {
                Spacer(modifier = Modifier.height(48.dp))
                Text(
                    text = "暂无正在播放的歌曲",
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(48.dp))
                return@Column
            }

            Spacer(modifier = Modifier.height(4.dp))
            CurettoArtwork(
                contentUri = track.contentUri,
                albumKey = track.albumKey,
                contentDescription = track.title,
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .fillMaxWidth()
                    .aspectRatio(1f),
                shape = RoundedCornerShape(28.dp)
            )
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = track.title,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = formatArtists(track),
                style = MaterialTheme.typography.titleMedium,
                color = scheme.primary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
            )
            val audioSpec = formatAudioSpec(track)
            if (track.isHiRes || audioSpec.isNotEmpty()) {
                Row(
                    modifier = Modifier.padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (track.isHiRes) {
                        HiResBadge()
                        if (audioSpec.isNotEmpty()) Spacer(modifier = Modifier.width(8.dp))
                    }
                    if (audioSpec.isNotEmpty()) {
                        Text(
                            text = audioSpec,
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }
            }

            val durationMs = state.durationMs.takeIf { it > 0L } ?: track.durationMs
            val positionMs = if (durationMs > 0L) {
                state.positionMs.coerceIn(0L, durationMs)
            } else {
                0L
            }
            var dragFraction by remember(track.fileId) { mutableStateOf<Float?>(null) }
            var barWidthPx by remember { mutableIntStateOf(0) }
            val fractionAt: (Float) -> Float = { x ->
                if (barWidthPx > 0) (x / barWidthPx.toFloat()).coerceIn(0f, 1f) else 0f
            }
            val baseFraction = if (durationMs > 0L) {
                positionMs.toFloat() / durationMs.toFloat()
            } else {
                0f
            }
            val shownFraction = dragFraction ?: baseFraction
            val shownPositionMs = if (dragFraction != null && durationMs > 0L) {
                (shownFraction * durationMs).toLong()
            } else {
                positionMs
            }

            Spacer(modifier = Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .onSizeChanged { barWidthPx = it.width }
                    .pointerInput(durationMs) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset -> dragFraction = fractionAt(offset.x) },
                            onHorizontalDrag = { change, _ ->
                                dragFraction = fractionAt(change.position.x)
                            },
                            onDragEnd = {
                                val fraction = dragFraction
                                dragFraction = null
                                if (fraction != null && durationMs > 0L) {
                                    onSeek((fraction * durationMs).toLong())
                                }
                            },
                            onDragCancel = { dragFraction = null }
                        )
                    }
                    .pointerInput(durationMs) {
                        detectTapGestures { offset ->
                            if (durationMs > 0L) {
                                onSeek((fractionAt(offset.x) * durationMs).toLong())
                            }
                        }
                    }
            ) {
                LinearWavyProgressIndicator(
                    progress = { shownFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    color = scheme.primary,
                    trackColor = scheme.surfaceVariant
                )
            }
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

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { onSetShuffle(!state.shuffleEnabled) }) {
                    Icon(
                        imageVector = Icons.Filled.Shuffle,
                        contentDescription = if (state.shuffleEnabled) "关闭随机播放" else "开启随机播放",
                        tint = if (state.shuffleEnabled) scheme.primary else scheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onSkipPrevious) {
                    Icon(
                        imageVector = Icons.Filled.SkipPrevious,
                        contentDescription = "上一首",
                        modifier = Modifier.size(36.dp)
                    )
                }
                FilledIconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(72.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = scheme.primary,
                        contentColor = scheme.onPrimary
                    )
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) {
                            Icons.Filled.Pause
                        } else {
                            Icons.Filled.PlayArrow
                        },
                        contentDescription = if (state.isPlaying) "暂停" else "播放",
                        modifier = Modifier.size(36.dp)
                    )
                }
                IconButton(onClick = onSkipNext) {
                    Icon(
                        imageVector = Icons.Filled.SkipNext,
                        contentDescription = "下一首",
                        modifier = Modifier.size(36.dp)
                    )
                }
                IconButton(onClick = onCycleRepeatMode) {
                    Icon(
                        imageVector = if (state.repeatMode == RepeatMode.ONE) {
                            Icons.Filled.RepeatOne
                        } else {
                            Icons.Filled.Repeat
                        },
                        contentDescription = when (state.repeatMode) {
                            RepeatMode.OFF -> "开启列表循环"
                            RepeatMode.ALL -> "切换单曲循环"
                            RepeatMode.ONE -> "关闭循环"
                        },
                        tint = if (state.repeatMode == RepeatMode.OFF) {
                            scheme.onSurfaceVariant
                        } else {
                            scheme.primary
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            TwoLineLyricsView(
                lines = lyrics,
                currentTimeMs = shownPositionMs,
                onLineClick = { line -> onSeek(line.startTimeMs) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { showQueue = true }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("播放队列 (${state.queue.size})")
                }
                TextButton(onClick = { showSleepTimer = true }) {
                    Icon(imageVector = Icons.Filled.Timer, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when {
                            state.sleepTimer.stopAfterCurrentTrack -> "播完当前曲目停止"
                            state.sleepTimer.isActive ->
                                "定时 ${formatDurationMs(state.sleepTimer.remainingMs)}"
                            else -> "睡眠定时"
                        }
                    )
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showQueue) {
        QueueBottomSheet(
            queue = state.queue,
            currentIndex = state.currentIndex,
            onDismiss = { showQueue = false },
            onSelect = { index ->
                showQueue = false
                onSkipToQueueIndex(index)
            },
            onRemove = onRemoveFromQueue
        )
    }
    if (showSleepTimer) {
        SleepTimerDialog(
            sleepTimer = state.sleepTimer,
            onDismiss = { showSleepTimer = false },
            onSetMinutes = { minutes ->
                showSleepTimer = false
                onSetSleepMinutes(minutes)
            },
            onStopAfterCurrentTrack = {
                showSleepTimer = false
                onSleepAfterCurrentTrack()
            },
            onCancel = {
                showSleepTimer = false
                onCancelSleepTimer()
            }
        )
    }
}
