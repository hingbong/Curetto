package app.curetto.player.feature.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.HiResBadge
import app.curetto.player.core.designsystem.component.TwoLineLyricsView
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
import app.curetto.player.core.designsystem.format.formatAudioSpec
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.PlaybackState
import app.curetto.player.core.model.RepeatMode
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.TrackSummary

/**
 * Full-screen now playing destination. It owns [NowPlayingViewModel] and only talks to
 * `PlayerGateway` (never to ExoPlayer / MediaController); the app-level theme derives the cover
 * colors. Predictive back and system back are handled by the app's Nav3 back stack, which pops
 * NowPlayingKey; the collapse button calls [onCollapse].
 */
@Composable
fun NowPlayingScreen(
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    isPresented: Boolean = true
) {
    val viewModel: NowPlayingViewModel = hiltViewModel()
    val state by viewModel.playbackState.collectAsStateWithLifecycle()
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    val trackDetail by viewModel.trackDetail.collectAsStateWithLifecycle()
    NowPlayingContent(
        state = state,
        lyrics = lyrics,
        isPresented = isPresented,
        onCollapse = onCollapse,
        trackDetail = trackDetail,
        onOpenTrackDetail = viewModel::openTrackDetail,
        onDismissTrackDetail = viewModel::dismissTrackDetail,
        onTogglePlayPause = viewModel::togglePlayPause,
        onSeek = viewModel::seekTo,
        onSkipNext = viewModel::skipNext,
        onSkipPrevious = viewModel::skipPrevious,
        onCyclePlayOrderMode = viewModel::cyclePlayOrderMode,
        onCycleRepeatMode = viewModel::cycleRepeatMode,
        onSkipToQueueIndex = viewModel::skipToQueueIndex,
        onRemoveFromQueue = viewModel::removeFromQueue,
        onSetSleepMinutes = viewModel::setSleepTimerMinutes,
        onSleepAfterCurrentTrack = viewModel::setSleepAfterCurrentTrack,
        onCancelSleepTimer = viewModel::cancelSleepTimer,
        modifier = modifier
    )
}

@Composable
private fun NowPlayingContent(
    state: PlaybackState,
    lyrics: List<LrcLine>,
    isPresented: Boolean,
    trackDetail: TrackDetail?,
    onCollapse: () -> Unit,
    onOpenTrackDetail: () -> Unit,
    onDismissTrackDetail: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onCyclePlayOrderMode: () -> Unit,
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
    var isLyricsExpanded by rememberSaveable { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val scrollState = rememberScrollState()
    val backgroundBrush = Brush.verticalGradient(
        colors = listOf(
            scheme.primary.copy(alpha = 0.55f),
            scheme.surface,
            scheme.surfaceContainerLowest
        )
    )
    val track = state.currentTrack
    val durationMs = state.durationMs.takeIf { it > 0L } ?: track?.durationMs ?: 0L
    val positionMs = if (durationMs > 0L) {
        state.positionMs.coerceIn(0L, durationMs)
    } else {
        0L
    }
    var dragFraction by remember(track?.fileId) { mutableStateOf<Float?>(null) }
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
    val onDragUpdate: (Float?) -> Unit = { dragFraction = it }
    val onSeekToFraction: (Float) -> Unit = { fraction ->
        if (durationMs > 0L) onSeek((fraction * durationMs).toLong())
    }
    val collapseDrag = rememberCollapseDragState(
        enabled = track != null && !isLyricsExpanded,
        isPresented = isPresented,
        scrollState = scrollState,
        onCollapse = onCollapse
    )
    LaunchedEffect(isLyricsExpanded) {
        if (isLyricsExpanded) collapseDrag.offset.snapTo(0f)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(collapseDrag.hostModifier)
            .then(collapseDrag.modifier)
    ) {
        AnimatedContent(
            targetState = track != null && isLyricsExpanded,
            transitionSpec = {
                fadeIn(tween(220)) togetherWith fadeOut(tween(160))
            },
            label = "nowPlayingMode",
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = if (track != null && !isLyricsExpanded &&
                        !(isPresented && collapseDrag.isCollapsing)
                    ) {
                        collapseDrag.offset.value
                    } else {
                        0f
                    }
                }
                .background(backgroundBrush)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) { showLyrics ->
            if (showLyrics && track != null) {
                ExpandedLyricsContent(
                    state = state,
                    track = track,
                    lyrics = lyrics,
                    durationMs = durationMs,
                    shownPositionMs = shownPositionMs,
                    shownFraction = shownFraction,
                    onCollapseLyrics = { isLyricsExpanded = false },
                    onTogglePlayPause = onTogglePlayPause,
                    onSeek = onSeek,
                    onDragUpdate = onDragUpdate,
                    onSeekToFraction = onSeekToFraction,
                    onSkipNext = onSkipNext,
                    onSkipPrevious = onSkipPrevious,
                    onCyclePlayOrderMode = onCyclePlayOrderMode,
                    onOpenQueue = { showQueue = true }
                )
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val isWideLayout = maxWidth >= 600.dp && track != null
                    val artworkMaxSize = if (isWideLayout) {
                        360.dp
                    } else if (maxHeight < 760.dp) {
                        248.dp
                    } else if (maxHeight < 840.dp) {
                        276.dp
                    } else {
                        312.dp
                    }
                    if (isWideLayout) {
                        ExpandedNowPlayingLayout(
                            state = state,
                            track = track,
                            lyrics = lyrics,
                            durationMs = durationMs,
                            shownPositionMs = shownPositionMs,
                            shownFraction = shownFraction,
                            artworkMaxSize = artworkMaxSize,
                            collapseDrag = collapseDrag,
                            onCollapse = onCollapse,
                            onExpandLyrics = { isLyricsExpanded = true },
                            onOpenTrackDetail = onOpenTrackDetail,
                            onTogglePlayPause = onTogglePlayPause,
                            onSeek = onSeek,
                            onDragUpdate = onDragUpdate,
                            onSeekToFraction = onSeekToFraction,
                            onSkipNext = onSkipNext,
                            onSkipPrevious = onSkipPrevious,
                            onCyclePlayOrderMode = onCyclePlayOrderMode,
                            onCycleRepeatMode = onCycleRepeatMode,
                            onOpenQueue = { showQueue = true },
                            onOpenSleepTimer = { showSleepTimer = true }
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(scrollState)
                                .padding(horizontal = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            NowPlayingTopBar(
                                hasTrack = track != null,
                                topBarModifier = collapseDrag.topBarModifier,
                                onCollapse = onCollapse,
                                onExpandLyrics = { isLyricsExpanded = true },
                                onOpenTrackDetail = onOpenTrackDetail
                            )

                            if (track == null) {
                                Spacer(modifier = Modifier.height(48.dp))
                                Text(
                                    text = stringResource(R.string.now_playing_empty),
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
                                    .widthIn(max = artworkMaxSize)
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .then(collapseDrag.artworkModifier),
                                shape = RoundedCornerShape(28.dp)
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            TrackMetadataAndControls(
                                state = state,
                                track = track,
                                lyrics = lyrics,
                                durationMs = durationMs,
                                shownPositionMs = shownPositionMs,
                                shownFraction = shownFraction,
                                onOpenTrackDetail = onOpenTrackDetail,
                                onExpandLyrics = { isLyricsExpanded = true },
                                onSeek = onSeek,
                                onDragUpdate = onDragUpdate,
                                onSeekToFraction = onSeekToFraction,
                                onTogglePlayPause = onTogglePlayPause,
                                onSkipNext = onSkipNext,
                                onSkipPrevious = onSkipPrevious,
                                onCyclePlayOrderMode = onCyclePlayOrderMode,
                                onCycleRepeatMode = onCycleRepeatMode,
                                onOpenQueue = { showQueue = true },
                                onOpenSleepTimer = { showSleepTimer = true }
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                        }
                    }
                }
            }
        }
    }

    if (showQueue) {
        QueueBottomSheet(
            queue = state.queue,
            currentIndex = state.currentIndex,
            playOrderMode = state.playOrderMode,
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
    val detail = trackDetail
    if (detail != null) {
        TrackDetailBottomSheet(detail = detail, onDismiss = onDismissTrackDetail)
    }
}

@Composable
private fun NowPlayingTopBar(
    hasTrack: Boolean,
    topBarModifier: Modifier,
    onCollapse: () -> Unit,
    onExpandLyrics: () -> Unit,
    onOpenTrackDetail: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .then(topBarModifier)
    ) {
        IconButton(
            onClick = onCollapse,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .testTag("player_collapse_button")
        ) {
            Icon(
                painter = painterResource(DesignR.drawable.ic_keyboard_arrow_down),
                contentDescription = stringResource(R.string.player_collapse)
            )
        }
        Text(
            text = stringResource(R.string.now_playing_title),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 96.dp)
        )
        // Detail sits to the left of the lyrics toggle so the toggle keeps the same top-end slot
        // in both the artwork layout and the expanded lyrics page.
        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onOpenTrackDetail,
                enabled = hasTrack,
                modifier = Modifier.testTag("player_track_detail_button")
            ) {
                Icon(
                    painter = painterResource(DesignR.drawable.ic_info_outlined),
                    contentDescription = stringResource(R.string.track_detail_title)
                )
            }
            IconButton(
                onClick = onExpandLyrics,
                enabled = hasTrack,
                modifier = Modifier.testTag("player_lyrics_button")
            ) {
                Icon(
                    painter = painterResource(DesignR.drawable.ic_lyrics),
                    contentDescription = stringResource(R.string.lyrics_expand)
                )
            }
        }
    }
}

@Composable
private fun ExpandedNowPlayingLayout(
    state: PlaybackState,
    track: TrackSummary,
    lyrics: List<LrcLine>,
    durationMs: Long,
    shownPositionMs: Long,
    shownFraction: Float,
    artworkMaxSize: androidx.compose.ui.unit.Dp,
    collapseDrag: CollapseDragState,
    onCollapse: () -> Unit,
    onExpandLyrics: () -> Unit,
    onOpenTrackDetail: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onDragUpdate: (Float?) -> Unit,
    onSeekToFraction: (Float) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onCyclePlayOrderMode: () -> Unit,
    onCycleRepeatMode: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenSleepTimer: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp)
    ) {
        NowPlayingTopBar(
            hasTrack = true,
            topBarModifier = collapseDrag.topBarModifier,
            onCollapse = onCollapse,
            onExpandLyrics = onExpandLyrics,
            onOpenTrackDetail = onOpenTrackDetail
        )
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) {
                val artworkSize = minOf(maxWidth, maxHeight, artworkMaxSize).coerceAtLeast(0.dp)
                CurettoArtwork(
                    contentUri = track.contentUri,
                    albumKey = track.albumKey,
                    contentDescription = track.title,
                    modifier = Modifier
                        .size(artworkSize)
                        .then(collapseDrag.artworkModifier),
                    shape = RoundedCornerShape(28.dp)
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                TrackMetadataAndControls(
                    state = state,
                    track = track,
                    lyrics = lyrics,
                    durationMs = durationMs,
                    shownPositionMs = shownPositionMs,
                    shownFraction = shownFraction,
                    onOpenTrackDetail = onOpenTrackDetail,
                    onExpandLyrics = onExpandLyrics,
                    onSeek = onSeek,
                    onDragUpdate = onDragUpdate,
                    onSeekToFraction = onSeekToFraction,
                    onTogglePlayPause = onTogglePlayPause,
                    onSkipNext = onSkipNext,
                    onSkipPrevious = onSkipPrevious,
                    onCyclePlayOrderMode = onCyclePlayOrderMode,
                    onCycleRepeatMode = onCycleRepeatMode,
                    onOpenQueue = onOpenQueue,
                    onOpenSleepTimer = onOpenSleepTimer
                )
            }
        }
    }
}

@Composable
private fun TrackMetadataAndControls(
    state: PlaybackState,
    track: TrackSummary,
    lyrics: List<LrcLine>,
    durationMs: Long,
    shownPositionMs: Long,
    shownFraction: Float,
    onOpenTrackDetail: () -> Unit,
    onExpandLyrics: () -> Unit,
    onSeek: (Long) -> Unit,
    onDragUpdate: (Float?) -> Unit,
    onSeekToFraction: (Float) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onCyclePlayOrderMode: () -> Unit,
    onCycleRepeatMode: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenSleepTimer: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text = track.title,
        style = MaterialTheme.typography.headlineSmall,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth()
    )
    Text(
        text = formatArtistsLocalized(track),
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
            modifier = Modifier
                .padding(top = 6.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onOpenTrackDetail)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (track.isHiRes) {
                HiResBadge()
                if (audioSpec.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(8.dp))
                }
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

    Spacer(modifier = Modifier.height(10.dp))
    PlaybackProgressSection(
        durationMs = durationMs,
        shownPositionMs = shownPositionMs,
        shownFraction = shownFraction,
        isPlaying = state.isPlaying,
        onDragUpdate = onDragUpdate,
        onSeekToFraction = onSeekToFraction
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlayOrderButton(
            mode = state.playOrderMode,
            onClick = onCyclePlayOrderMode
        )
        IconButton(
            onClick = onSkipPrevious,
            modifier = Modifier.testTag("player_previous_button")
        ) {
            Icon(
                painter = painterResource(DesignR.drawable.ic_skip_previous),
                contentDescription = stringResource(R.string.action_previous),
                modifier = Modifier.size(36.dp)
            )
        }
        PlayPauseButton(
            isPlaying = state.isPlaying,
            onClick = onTogglePlayPause,
            size = 72.dp,
            iconSize = 36.dp,
            modifier = Modifier.testTag("player_play_pause_button")
        )
        IconButton(
            onClick = onSkipNext,
            modifier = Modifier.testTag("player_next_button")
        ) {
            Icon(
                painter = painterResource(DesignR.drawable.ic_skip_next),
                contentDescription = stringResource(R.string.action_next),
                modifier = Modifier.size(36.dp)
            )
        }
        IconButton(
            onClick = onCycleRepeatMode,
            modifier = Modifier.testTag("player_repeat_button")
        ) {
            Icon(
                painter = painterResource(
                    if (state.repeatMode == RepeatMode.ONE) {
                        DesignR.drawable.ic_repeat_one
                    } else {
                        DesignR.drawable.ic_repeat
                    }
                ),
                contentDescription = when (state.repeatMode) {
                    RepeatMode.OFF -> stringResource(R.string.repeat_enable_all)
                    RepeatMode.ALL -> stringResource(R.string.repeat_switch_to_one)
                    RepeatMode.ONE -> stringResource(R.string.repeat_disable)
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onExpandLyrics)
            .background(scheme.surfaceContainerLow.copy(alpha = 0.6f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TwoLineLyricsView(
            lines = lyrics,
            currentTimeMs = shownPositionMs,
            onLineClick = { line -> onSeek(line.startTimeMs) },
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = stringResource(R.string.lyrics_tap_to_expand),
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(
            onClick = onOpenQueue,
            modifier = Modifier.testTag("player_queue_button")
        ) {
            Icon(
                painter = painterResource(DesignR.drawable.ic_queue_music),
                contentDescription = null
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(stringResource(R.string.queue_title, state.queue.size))
        }
        TextButton(
            onClick = onOpenSleepTimer,
            modifier = Modifier.testTag("player_sleep_timer_button")
        ) {
            Icon(
                painter = painterResource(DesignR.drawable.ic_timer),
                contentDescription = null
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = when {
                    state.sleepTimer.stopAfterCurrentTrack ->
                        stringResource(R.string.sleep_timer_stop_after_track)
                    state.sleepTimer.isActive -> stringResource(
                        R.string.sleep_timer_remaining,
                        formatDurationMs(state.sleepTimer.remainingMs)
                    )
                    else -> stringResource(R.string.sleep_timer_title)
                }
            )
        }
    }
}
