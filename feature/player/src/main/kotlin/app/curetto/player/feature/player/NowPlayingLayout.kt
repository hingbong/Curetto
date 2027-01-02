package app.curetto.player.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.HiResBadge
import app.curetto.player.core.designsystem.component.MarqueeText
import app.curetto.player.core.designsystem.component.TrackArtistTargets
import app.curetto.player.core.designsystem.component.TwoLineLyricsView
import app.curetto.player.core.designsystem.component.fixedLineHeightSlot
import app.curetto.player.core.designsystem.component.resolveTrackArtistTargets
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
import app.curetto.player.core.designsystem.format.formatAudioSpec
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.PlayOrderMode
import app.curetto.player.core.model.RepeatMode
import app.curetto.player.core.model.SleepTimerState
import app.curetto.player.core.model.TrackSummary

private val WIDE_ARTWORK_MAX_SIZE = 360.dp
internal val PORTRAIT_ARTWORK_MIN_SIZE = 160.dp
private val SECONDARY_ACTIONS_ROW_HEIGHT = 48.dp

/**
 * Height shared by every track's metadata spec row. It reserves room for the taller of the Hi-Res
 * badge and the single-line audio spec, so the row never changes height when either is absent.
 */
internal fun specRowHeight(
    compact: Boolean,
    labelSmallStyle: TextStyle,
    labelMediumStyle: TextStyle,
    density: Density
): Dp {
    val innerVerticalPadding = if (compact) 2.dp else 4.dp
    val badgeHeight = with(density) { labelSmallStyle.lineHeight.toDp() } + 4.dp
    val specTextHeight = with(density) { labelMediumStyle.lineHeight.toDp() }
    return maxOf(48.dp, maxOf(badgeHeight, specTextHeight) + innerVerticalPadding * 2)
}

internal fun artistRowHeight(artistStyle: TextStyle, density: Density): Dp =
    maxOf(48.dp, with(density) { artistStyle.lineHeight.toDp() })

/**
 * Fixed vertical space occupied by everything around the portrait artwork area. The artwork
 * region takes the remaining height; when that would drop below [PORTRAIT_ARTWORK_MIN_SIZE] the
 * portrait layout falls back to a scrollable column with the cover kept at its minimum size.
 */
@Composable
internal fun portraitFixedChromeHeight(): Dp {
    val typography = MaterialTheme.typography
    val density = LocalDensity.current
    fun lineHeight(style: TextStyle): Dp = with(density) { style.lineHeight.toDp() }

    val titleLineHeight = lineHeight(typography.headlineSmall)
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
    val metadataHeight = titleLineHeight + artistRowHeight(typography.titleMedium, density) +
        specHeight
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

@Composable
internal fun ExpandedNowPlayingLayout(
    track: TrackSummary,
    lyrics: List<LrcLine>,
    durationMs: Long,
    shownPositionMs: Long,
    shownFraction: Float,
    animateFraction: Boolean,
    isPlaying: Boolean,
    playOrderMode: PlayOrderMode,
    repeatMode: RepeatMode,
    queueSize: Int,
    sleepTimer: SleepTimerState,
    compact: Boolean,
    collapseDrag: CollapseDragState,
    isPresented: Boolean,
    onCollapse: () -> Unit,
    onExpandLyrics: () -> Unit,
    onOpenTrackDetail: () -> Unit,
    onViewArtist: (TrackArtistTargets) -> Unit,
    onViewAlbum: (String) -> Unit,
    onOpenLyricsManager: () -> Unit,
    onTogglePlayPause: () -> Unit,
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
            track = track,
            modifier = collapseDrag.topBarModifier,
            isPresented = isPresented,
            onCollapse = onCollapse,
            onExpandLyrics = onExpandLyrics,
            onOpenTrackDetail = onOpenTrackDetail,
            onViewArtist = onViewArtist,
            onViewAlbum = onViewAlbum,
            onOpenLyricsManager = onOpenLyricsManager,
            showSecondaryActions = compact,
            queueCount = queueSize,
            sleepTimer = sleepTimer,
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
                    contentDescription = null,
                    modifier = Modifier
                        .size(artworkSize)
                        .then(collapseDrag.artworkModifier),
                    shape = RoundedCornerShape(28.dp),
                    trackScoped = true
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
                    track = track,
                    lyrics = lyrics,
                    durationMs = durationMs,
                    shownPositionMs = shownPositionMs,
                    shownFraction = shownFraction,
                    animateFraction = animateFraction,
                    isPlaying = isPlaying,
                    playOrderMode = playOrderMode,
                    repeatMode = repeatMode,
                    queueSize = queueSize,
                    sleepTimer = sleepTimer,
                    onOpenTrackDetail = onOpenTrackDetail,
                    onViewArtist = onViewArtist,
                    onExpandLyrics = onExpandLyrics,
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
internal fun TrackMetadataAndControls(
    track: TrackSummary,
    lyrics: List<LrcLine>,
    durationMs: Long,
    shownPositionMs: Long,
    shownFraction: Float,
    animateFraction: Boolean,
    isPlaying: Boolean,
    playOrderMode: PlayOrderMode,
    repeatMode: RepeatMode,
    queueSize: Int,
    sleepTimer: SleepTimerState,
    onOpenTrackDetail: () -> Unit,
    onViewArtist: (TrackArtistTargets) -> Unit,
    onExpandLyrics: () -> Unit,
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
    val artistTargets = remember(track.artists, track.albumArtists) {
        resolveTrackArtistTargets(track)
    }
    val canOpenArtist = artistTargets.names.isNotEmpty()
    val openArtistLabel = if (artistTargets.names.size == 1) {
        stringResource(DesignR.string.track_view_artist_named, artistTargets.names.first())
    } else {
        stringResource(DesignR.string.track_view_artist)
    }
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(6.dp))
            .then(
                if (canOpenArtist) {
                    Modifier.clickable(
                        onClickLabel = openArtistLabel,
                        onClick = { onViewArtist(artistTargets) }
                    )
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 6.dp)
            .testTag("player_artist_text"),
        contentAlignment = Alignment.Center
    ) {
        MarqueeText(
            text = formatArtistsLocalized(track),
            style = if (compact) {
                typography.bodyMedium
            } else {
                typography.titleMedium
            },
            color = scheme.primary
        )
    }
    val audioSpec = formatAudioSpec(track)
    val specHeight = specRowHeight(
        compact = compact,
        labelSmallStyle = typography.labelSmall,
        labelMediumStyle = typography.labelMedium,
        density = density
    )
    // Always reserve the same slot so the Hi-Res badge and spec text never shift the controls.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(specHeight),
        contentAlignment = Alignment.Center
    ) {
        if (track.isHiRes || audioSpec.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        onClickLabel = stringResource(DesignR.string.track_detail_title),
                        onClick = onOpenTrackDetail
                    )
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
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fixedLineHeightSlot(typography.labelMedium)
                    )
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(if (compact) 4.dp else 10.dp))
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
            .padding(top = if (compact) 0.dp else 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlayOrderButton(
            mode = playOrderMode,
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
            isPlaying = isPlaying,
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
                    if (repeatMode == RepeatMode.ONE) {
                        DesignR.drawable.ic_repeat_one
                    } else {
                        DesignR.drawable.ic_repeat
                    }
                ),
                contentDescription = when (repeatMode) {
                    RepeatMode.OFF -> stringResource(R.string.repeat_enable_all)
                    RepeatMode.ALL -> stringResource(R.string.repeat_switch_to_one)
                    RepeatMode.ONE -> stringResource(R.string.repeat_disable)
                },
                tint = if (repeatMode == RepeatMode.OFF) {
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
                    text = stringResource(R.string.queue_title, queueSize),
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
                        sleepTimer.stopAfterCurrentTrack ->
                            stringResource(R.string.sleep_timer_stop_after_track)
                        sleepTimer.isActive -> stringResource(
                            R.string.sleep_timer_remaining,
                            formatDurationMs(sleepTimer.remainingMs)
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
