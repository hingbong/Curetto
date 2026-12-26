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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.HiResBadge
import app.curetto.player.core.designsystem.component.MarqueeText
import app.curetto.player.core.designsystem.component.TwoLineLyricsView
import app.curetto.player.core.designsystem.component.fixedLineHeightSlot
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
import app.curetto.player.core.designsystem.format.formatAudioSpec
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.PlaybackState
import app.curetto.player.core.model.RepeatMode
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.TrackSummary

private val WIDE_ARTWORK_MAX_SIZE = 360.dp
private val PORTRAIT_ARTWORK_MIN_SIZE = 160.dp
private val PORTRAIT_ARTWORK_MAX_SIZE = 312.dp
private val SECONDARY_ACTIONS_ROW_HEIGHT = 48.dp

/**
 * Height shared by every track's metadata spec row. It reserves room for the taller of the Hi-Res
 * badge and the single-line audio spec, so the row never changes height when either is absent.
 */
private fun specRowHeight(
    compact: Boolean,
    labelSmallStyle: TextStyle,
    labelMediumStyle: TextStyle,
    density: Density
): Dp {
    val innerVerticalPadding = if (compact) 2.dp else 4.dp
    val badgeHeight = with(density) { labelSmallStyle.lineHeight.toDp() } + 4.dp
    val specTextHeight = with(density) { labelMediumStyle.lineHeight.toDp() }
    return maxOf(badgeHeight, specTextHeight) + innerVerticalPadding * 2
}

/**
 * Fixed vertical space occupied by everything around the portrait artwork area. The artwork
 * region takes the remaining height; when that would drop below [PORTRAIT_ARTWORK_MIN_SIZE] the
 * portrait layout falls back to a scrollable column with the cover kept at its minimum size.
 */
@Composable
private fun portraitFixedChromeHeight(): Dp {
    val typography = MaterialTheme.typography
    val density = LocalDensity.current
    fun lineHeight(style: TextStyle): Dp = with(density) { style.lineHeight.toDp() }

    val titleLineHeight = lineHeight(typography.headlineSmall)
    val artistLineHeight = lineHeight(typography.titleMedium)
    val labelMediumLineHeight = lineHeight(typography.labelMedium)
    val labelLargeLineHeight = lineHeight(typography.labelLarge)
    val activeLyricLineHeight = lineHeight(typography.titleMedium)
    val transliterationLineHeight = lineHeight(typography.labelSmall)
    val translationLineHeight = lineHeight(typography.bodySmall)
    val nextLyricLineHeight = lineHeight(typography.bodyMedium)
    val topBarHeight = maxOf(48.dp, lineHeight(typography.titleMedium)) + 4.dp
    val specHeight = specRowHeight(
        compact = false,
        labelSmallStyle = typography.labelSmall,
        labelMediumStyle = typography.labelMedium,
        density = density
    )
    val metadataHeight = titleLineHeight + artistLineHeight + 4.dp + specHeight + 6.dp
    val progressHeight = 48.dp + labelMediumLineHeight
    val controlsHeight = 4.dp + 72.dp
    val lyricsViewHeight =
        (12.dp + activeLyricLineHeight + transliterationLineHeight + translationLineHeight) +
            6.dp +
            (8.dp + nextLyricLineHeight)
    val lyricsCardHeight = lyricsViewHeight + 16.dp + 8.dp
    val secondaryActionsHeight = 4.dp + maxOf(
        SECONDARY_ACTIONS_ROW_HEIGHT,
        labelLargeLineHeight + 16.dp
    )
    return topBarHeight +
        4.dp +
        14.dp +
        metadataHeight +
        10.dp +
        progressHeight +
        controlsHeight +
        8.dp +
        lyricsCardHeight +
        secondaryActionsHeight +
        12.dp
}

/**
 * Full-screen now playing destination. It owns [NowPlayingViewModel] and only talks to
 * `PlayerGateway` (never to ExoPlayer / MediaController); the app-level theme derives the cover
 * colors. Predictive back and system back are handled by the app's overlay host, which clears
 * [isPresented]; the collapse button and the drag-to-dismiss gesture call [onCollapse].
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
    LaunchedEffect(isPresented) {
        if (!isPresented) viewModel.dismissTrackDetail()
    }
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
                    translationY = if (track != null && !isLyricsExpanded) {
                        collapseDrag.offset.value
                    } else {
                        0f
                    }
                }
                .background(scheme.surface)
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
                    val isCompactLandscape = isWideLayout && maxHeight < 520.dp
                    if (isWideLayout) {
                        LaunchedEffect(Unit) {
                            scrollState.scrollTo(0)
                        }
                        ExpandedNowPlayingLayout(
                            state = state,
                            track = track,
                            lyrics = lyrics,
                            durationMs = durationMs,
                            shownPositionMs = shownPositionMs,
                            shownFraction = shownFraction,
                            compact = isCompactLandscape,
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
                        val fixedChromeHeight = portraitFixedChromeHeight()
                        val useScrollableFallback = track == null ||
                            maxHeight - fixedChromeHeight < PORTRAIT_ARTWORK_MIN_SIZE
                        LaunchedEffect(useScrollableFallback) {
                            if (!useScrollableFallback) scrollState.scrollTo(0)
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (useScrollableFallback) {
                                        Modifier.verticalScroll(scrollState)
                                    } else {
                                        Modifier
                                    }
                                )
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
                            if (useScrollableFallback) {
                                BoxWithConstraints(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val artworkSize = minOf(
                                        maxWidth,
                                        PORTRAIT_ARTWORK_MIN_SIZE
                                    )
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
                            } else {
                                BoxWithConstraints(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val artworkSize = minOf(
                                        maxWidth,
                                        maxHeight,
                                        PORTRAIT_ARTWORK_MAX_SIZE
                                    ).coerceAtLeast(0.dp)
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
                            }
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
    onOpenTrackDetail: () -> Unit,
    showSecondaryActions: Boolean = false,
    queueCount: Int = 0,
    sleepTimerActive: Boolean = false,
    onOpenQueue: () -> Unit = {},
    onOpenSleepTimer: () -> Unit = {}
) {
    val titleText = stringResource(R.string.now_playing_title)
    val titleStyle = MaterialTheme.typography.titleMedium
    val titleMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val topBarHeight = maxOf(
        48.dp,
        with(density) { titleStyle.lineHeight.toDp() }
    ) + 4.dp
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(topBarHeight)
            .padding(top = 4.dp)
            .then(topBarModifier)
    ) {
        val leftActionWidth = 48.dp
        val rightActionWidth = if (showSecondaryActions) 192.dp else 96.dp
        val availableTitleWidth = (maxWidth - leftActionWidth - rightActionWidth)
            .coerceAtLeast(0.dp)
        val symmetricTitleWidth = (maxWidth - rightActionWidth * 2).coerceAtLeast(0.dp)
        val availableTitleWidthPx = with(density) { availableTitleWidth.roundToPx() }
        val symmetricTitleWidthPx = with(density) { symmetricTitleWidth.roundToPx() }
        val measuredTitleWidth = remember(
            titleText,
            titleStyle,
            availableTitleWidthPx,
            titleMeasurer
        ) {
            titleMeasurer.measure(
                text = AnnotatedString(titleText),
                style = titleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                constraints = Constraints(maxWidth = availableTitleWidthPx)
            ).size.width
        }
        // Keep the title screen-centered when it fits symmetrically; for longer localized titles
        // fall back to the full gap between the collapse button and the trailing action buttons.
        val fitsCentered = measuredTitleWidth <= symmetricTitleWidthPx
        val titleStartPadding = if (fitsCentered) rightActionWidth else leftActionWidth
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
            text = titleText,
            style = titleStyle,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(start = titleStartPadding, end = rightActionWidth)
                .fixedLineHeightSlot(titleStyle)
        )
        // Detail sits to the left of the lyrics toggle so the toggle keeps the same top-end slot
        // in both the artwork layout and the expanded lyrics page.
        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showSecondaryActions) {
                IconButton(
                    onClick = onOpenQueue,
                    modifier = Modifier.testTag("player_queue_button")
                ) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_queue_music),
                        contentDescription = stringResource(R.string.queue_title, queueCount)
                    )
                }
                IconButton(
                    onClick = onOpenSleepTimer,
                    modifier = Modifier.testTag("player_sleep_timer_button")
                ) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_timer),
                        contentDescription = stringResource(R.string.sleep_timer_title),
                        tint = if (sleepTimerActive) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            LocalContentColor.current
                        }
                    )
                }
            }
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
    compact: Boolean,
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
            onOpenTrackDetail = onOpenTrackDetail,
            showSecondaryActions = compact,
            queueCount = state.queue.size,
            sleepTimerActive = state.sleepTimer.isActive,
            onOpenQueue = onOpenQueue,
            onOpenSleepTimer = onOpenSleepTimer
        )
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = if (compact) 4.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 20.dp else 28.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) {
                val artworkSize = minOf(
                    maxWidth,
                    maxHeight,
                    WIDE_ARTWORK_MAX_SIZE
                ).coerceAtLeast(0.dp)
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
                    .then(if (compact) Modifier.fillMaxHeight() else Modifier)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = if (compact) Arrangement.Center else Arrangement.Top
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
                    onOpenSleepTimer = onOpenSleepTimer,
                    compact = compact,
                    showSecondaryActionsRow = !compact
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
    onOpenSleepTimer: () -> Unit,
    compact: Boolean = false,
    showSecondaryActionsRow: Boolean = true
) {
    val scheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val density = LocalDensity.current
    MarqueeText(
        text = track.title,
        style = if (compact) {
            typography.titleLarge
        } else {
            typography.headlineSmall
        }
    )
    MarqueeText(
        text = formatArtistsLocalized(track),
        style = if (compact) {
            typography.bodyMedium
        } else {
            typography.titleMedium
        },
        color = scheme.primary,
        modifier = Modifier.padding(top = if (compact) 2.dp else 4.dp)
    )
    val audioSpec = formatAudioSpec(track)
    val specHeight = specRowHeight(
        compact = compact,
        labelSmallStyle = typography.labelSmall,
        labelMediumStyle = typography.labelMedium,
        density = density
    )
    // Always reserve the same slot so the Hi-Res badge and spec text never shift the controls.
    Spacer(modifier = Modifier.height(if (compact) 2.dp else 6.dp))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(specHeight),
        contentAlignment = Alignment.Center
    ) {
        if (track.isHiRes || audioSpec.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenTrackDetail)
                    .padding(
                        horizontal = if (compact) 6.dp else 8.dp,
                        vertical = if (compact) 2.dp else 4.dp
                    ),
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
                        style = typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(if (compact) 4.dp else 10.dp))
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
            .padding(top = if (compact) 0.dp else 4.dp),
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
            size = if (compact) 56.dp else 72.dp,
            iconSize = if (compact) 30.dp else 36.dp,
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

    Spacer(modifier = Modifier.height(if (compact) 4.dp else 8.dp))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("player_lyrics_card")
            .padding(vertical = if (compact) 0.dp else 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(
                onClickLabel = stringResource(R.string.lyrics_expand),
                onClick = onExpandLyrics
            )
            .background(scheme.surfaceContainerLow.copy(alpha = 0.6f))
            .padding(
                horizontal = 12.dp,
                vertical = if (compact) 6.dp else 8.dp
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TwoLineLyricsView(
            lines = lyrics,
            currentTimeMs = shownPositionMs,
            onLineClick = { line -> onSeek(line.startTimeMs) },
            modifier = Modifier.fillMaxWidth(),
            showNextLine = !compact
        )
    }

    if (showSecondaryActionsRow) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = onOpenQueue,
                modifier = Modifier
                    .weight(1f)
                    .testTag("player_queue_button")
            ) {
                Icon(
                    painter = painterResource(DesignR.drawable.ic_queue_music),
                    contentDescription = null
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.queue_title, state.queue.size),
                    style = typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fixedLineHeightSlot(typography.labelLarge)
                )
            }
            TextButton(
                onClick = onOpenSleepTimer,
                modifier = Modifier
                    .weight(1f)
                    .testTag("player_sleep_timer_button")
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
                    },
                    style = typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fixedLineHeightSlot(typography.labelLarge)
                )
            }
        }
    }
}
