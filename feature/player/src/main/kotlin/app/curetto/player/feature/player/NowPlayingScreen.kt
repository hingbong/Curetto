package app.curetto.player.feature.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.ShuffleOn
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.HiResBadge
import app.curetto.player.core.designsystem.component.TwoLineLyricsView
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
import app.curetto.player.core.designsystem.format.formatAudioSpec
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.image.AudioArtwork
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.designsystem.theme.CurettoTheme
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.PlayOrderMode
import app.curetto.player.core.model.PlaybackState
import app.curetto.player.core.model.RepeatMode
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.TrackSummary
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full-screen now playing destination. It owns [NowPlayingViewModel], derives cover colors through
 * [CurettoTheme] and only talks to `PlayerGateway` (never to ExoPlayer / MediaController).
 * Predictive back and system back are handled by the app's Nav3 back stack, which pops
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
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    val trackDetail by viewModel.trackDetail.collectAsStateWithLifecycle()
    val artwork = state.currentTrack?.let { track ->
        AudioArtwork(contentUri = track.contentUri, albumKey = track.albumKey)
    }
    CurettoTheme(artwork = artwork, artworkColorMode = preferences.artworkColorMode) {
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
                    val artworkMaxSize = if (maxHeight < 760.dp) {
                        248.dp
                    } else if (maxHeight < 840.dp) {
                        276.dp
                    } else {
                        312.dp
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scrollState)
                            .padding(horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .then(collapseDrag.topBarModifier),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = onCollapse) {
                                Icon(
                                    imageVector = Icons.Filled.KeyboardArrowDown,
                                    contentDescription = stringResource(R.string.player_collapse)
                                )
                            }
                            Text(
                                text = stringResource(R.string.now_playing_title),
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { isLyricsExpanded = true },
                                enabled = track != null
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Lyrics,
                                    contentDescription = stringResource(R.string.lyrics_expand)
                                )
                            }
                            IconButton(
                                onClick = onOpenTrackDetail,
                                enabled = track != null
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = stringResource(R.string.track_detail_title)
                                )
                            }
                        }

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
                            IconButton(onClick = onSkipPrevious) {
                                Icon(
                                    imageVector = Icons.Filled.SkipPrevious,
                                    contentDescription = stringResource(R.string.action_previous),
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                            PlayPauseButton(
                                isPlaying = state.isPlaying,
                                onClick = onTogglePlayPause,
                                size = 72.dp,
                                iconSize = 36.dp
                            )
                            IconButton(onClick = onSkipNext) {
                                Icon(
                                    imageVector = Icons.Filled.SkipNext,
                                    contentDescription = stringResource(R.string.action_next),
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
                                        RepeatMode.OFF -> stringResource(R.string.repeat_enable_all)
                                        RepeatMode.ALL -> stringResource(
                                            R.string.repeat_switch_to_one
                                        )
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
                                .clickable { isLyricsExpanded = true }
                                .background(
                                    scheme.surfaceContainerLow.copy(alpha = 0.6f)
                                )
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
                            TextButton(onClick = { showQueue = true }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                    contentDescription = null
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.queue_title, state.queue.size))
                            }
                            TextButton(onClick = { showSleepTimer = true }) {
                                Icon(imageVector = Icons.Filled.Timer, contentDescription = null)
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
                        Spacer(modifier = Modifier.height(12.dp))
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

private class CollapseDragState(
    val offset: Animatable<Float, AnimationVector1D>,
    val modifier: Modifier,
    val hostModifier: Modifier,
    val topBarModifier: Modifier,
    val artworkModifier: Modifier,
    private val isCollapsingState: State<Boolean>
) {
    // Exposed as state so the draw-time offset check reacts without recomposing the screen.
    val isCollapsing: Boolean
        get() = isCollapsingState.value
}

/**
 * Resolves drag handles in the coordinate space of the fixed host. The stored [LayoutCoordinates]
 * are live, so `contains` measures the current position of the top bar and artwork even while the
 * page is translated by the collapse drag.
 */
private class CollapseDragBounds {
    private var hostCoordinates: LayoutCoordinates? = null
    private var topBarCoordinates: LayoutCoordinates? = null
    private var artworkCoordinates: LayoutCoordinates? = null

    val hostModifier: Modifier = Modifier.onGloballyPositioned { hostCoordinates = it }
    val topBarModifier: Modifier = Modifier.onGloballyPositioned { topBarCoordinates = it }
    val artworkModifier: Modifier = Modifier.onGloballyPositioned { artworkCoordinates = it }

    fun contains(position: Offset): Boolean {
        val host = hostCoordinates
        if (host == null || !host.isAttached) return false
        return host.containsTarget(topBarCoordinates, position) ||
            host.containsTarget(artworkCoordinates, position)
    }
}

private fun LayoutCoordinates.containsTarget(
    target: LayoutCoordinates?,
    position: Offset
): Boolean {
    if (target == null || !target.isAttached) return false
    val topLeft = localPositionOf(target, Offset.Zero)
    return Rect(topLeft, target.size.toSize()).contains(position)
}

/**
 * Tracks a downward drag on the artwork or top bar while the regular player page is showing.
 * The page follows the finger, then either collapses at [onCollapse] or springs back.
 *
 * The pointer input is attached once to a host that never translates, so pointer positions stay
 * in a fixed coordinate space. It runs on the initial pass so a downward drag can be claimed
 * before the inner vertical scroll consumes it; upward drags and downward drags while the list is
 * scrolled are left to that scroll container.
 */
@Composable
private fun rememberCollapseDragState(
    enabled: Boolean,
    isPresented: Boolean,
    scrollState: ScrollState,
    onCollapse: () -> Unit
): CollapseDragState {
    val offset = remember { Animatable(0f) }
    val bounds = remember { CollapseDragBounds() }
    val isCollapsingState = remember { mutableStateOf(false) }
    var isCollapsing by isCollapsingState
    val currentOnCollapse by rememberUpdatedState(onCollapse)
    val currentIsPresented by rememberUpdatedState(isPresented)
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val collapseThreshold = with(density) { 120.dp.toPx() }
    val flingThreshold = with(density) { 600.dp.toPx() }

    LaunchedEffect(enabled) {
        if (!enabled) {
            offset.snapTo(0f)
            isCollapsing = false
        }
    }

    LaunchedEffect(isPresented, lifecycleState) {
        if (isPresented && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)) {
            offset.snapTo(0f)
            isCollapsing = false
        }
    }

    val modifier = if (!enabled) {
        Modifier
    } else {
        Modifier.pointerInput(collapseThreshold, flingThreshold, touchSlop) {
            coroutineScope {
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial
                    )
                    if (!currentIsPresented || isCollapsing || !bounds.contains(down.position)) {
                        return@awaitEachGesture
                    }
                    var dragging = false
                    var lastY = down.position.y
                    var lastTime = down.uptimeMillis
                    var dragOffset = 0f
                    var velocityY = 0f

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (change.uptimeMillis - lastTime > 100L) velocityY = 0f
                            break
                        }
                        val dy = change.position.y - lastY
                        val dt = change.uptimeMillis - lastTime
                        if (!dragging) {
                            if (change.isConsumed) break
                            val totalDy = change.position.y - down.position.y
                            if (totalDy < -touchSlop) break
                            if (totalDy > touchSlop) {
                                if (scrollState.value > 0) break
                                dragging = true
                                dragOffset = offset.value
                            }
                        }
                        if (dragging) {
                            change.consume()
                            dragOffset = (dragOffset + dy).coerceAtLeast(0f)
                            launch(start = CoroutineStart.UNDISPATCHED) {
                                offset.snapTo(dragOffset)
                            }
                            if (dt > 0L) {
                                val instantVelocity = dy * 1000f / dt
                                velocityY = if (velocityY == 0f) {
                                    instantVelocity
                                } else {
                                    velocityY * 0.6f + instantVelocity * 0.4f
                                }
                            }
                        }
                        lastY = change.position.y
                        lastTime = change.uptimeMillis
                    }

                    if (dragging) {
                        if (dragOffset >= collapseThreshold || velocityY >= flingThreshold) {
                            isCollapsing = true
                            currentOnCollapse()
                        } else {
                            launch {
                                offset.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    return CollapseDragState(
        offset = offset,
        modifier = modifier,
        hostModifier = bounds.hostModifier,
        topBarModifier = bounds.topBarModifier,
        artworkModifier = bounds.artworkModifier,
        isCollapsingState = isCollapsingState
    )
}

/**
 * Full-bleed lyrics page shown on top of the player. It owns a `LazyColumn` so it must never be
 * placed inside a vertically scrolling container. Auto-scroll pauses while the user drags the list
 * and for a short grace period after the drag ends.
 */
@Composable
private fun ExpandedLyricsContent(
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onCollapseLyrics) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.lyrics_back_to_artwork)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formatArtistsLocalized(track),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onCollapseLyrics) {
                Icon(
                    imageVector = Icons.Filled.Lyrics,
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
            onSeekToFraction = onSeekToFraction
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PlayOrderButton(
                mode = state.playOrderMode,
                onClick = onCyclePlayOrderMode
            )
            IconButton(onClick = onSkipPrevious) {
                Icon(
                    imageVector = Icons.Filled.SkipPrevious,
                    contentDescription = stringResource(R.string.action_previous)
                )
            }
            PlayPauseButton(
                isPlaying = state.isPlaying,
                onClick = onTogglePlayPause,
                size = 56.dp,
                iconSize = 30.dp
            )
            IconButton(onClick = onSkipNext) {
                Icon(
                    imageVector = Icons.Filled.SkipNext,
                    contentDescription = stringResource(R.string.action_next)
                )
            }
            IconButton(onClick = onOpenQueue) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                    contentDescription = stringResource(R.string.action_queue)
                )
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
    val activeScale by animateFloatAsState(
        targetValue = if (isActive) 1.06f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "lyricScale"
    )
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
            color = primaryColor,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = activeScale
                    scaleY = activeScale
                }
        )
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

@Composable
private fun PlaybackProgressSection(
    durationMs: Long,
    shownPositionMs: Long,
    shownFraction: Float,
    isPlaying: Boolean,
    onDragUpdate: (Float?) -> Unit,
    onSeekToFraction: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth()) {
        PlaybackScrubber(
            durationMs = durationMs,
            shownFraction = shownFraction,
            isPlaying = isPlaying,
            onDragUpdate = onDragUpdate,
            onSeekToFraction = onSeekToFraction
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
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    var barWidthPx by remember { mutableIntStateOf(0) }
    val fractionAt: (Float) -> Float = { x ->
        if (barWidthPx > 0) (x / barWidthPx.toFloat()).coerceIn(0f, 1f) else 0f
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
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
private fun PlayOrderButton(
    mode: PlayOrderMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val icon = when (mode) {
        PlayOrderMode.SEQUENTIAL -> Icons.Filled.Shuffle
        PlayOrderMode.SHUFFLE -> Icons.Filled.ShuffleOn
        PlayOrderMode.SMART_PICK -> Icons.Filled.AutoAwesome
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
        modifier = modifier.size(48.dp),
        contentAlignment = Alignment.Center
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.fillMaxSize()
        ) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = tint,
                modifier = Modifier.padding(bottom = if (badge != null) 8.dp else 0.dp)
            )
        }
        if (badge != null) {
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.primary,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp)
            )
        }
    }
}

@Composable
private fun PlayPauseButton(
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
            imageVector = if (isPlaying) {
                Icons.Filled.Pause
            } else {
                Icons.Filled.PlayArrow
            },
            contentDescription = if (isPlaying) {
                stringResource(R.string.action_pause)
            } else {
                stringResource(R.string.action_play)
            },
            modifier = Modifier.size(iconSize)
        )
    }
}
