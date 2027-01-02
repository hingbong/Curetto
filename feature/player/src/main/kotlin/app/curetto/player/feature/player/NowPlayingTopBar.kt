package app.curetto.player.feature.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.TrackArtistTargets
import app.curetto.player.core.designsystem.component.fixedLineHeightSlot
import app.curetto.player.core.designsystem.component.resolveTrackArtistTargets
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.model.SleepTimerState
import app.curetto.player.core.model.TrackSummary

@Composable
internal fun NowPlayingTopBar(
    track: TrackSummary?,
    modifier: Modifier,
    onCollapse: () -> Unit,
    onExpandLyrics: () -> Unit,
    onOpenTrackDetail: () -> Unit,
    isPresented: Boolean = true,
    onViewArtist: (TrackArtistTargets) -> Unit = {},
    onViewAlbum: (String) -> Unit = {},
    onOpenLyricsManager: () -> Unit = {},
    showSecondaryActions: Boolean = false,
    queueCount: Int = 0,
    sleepTimer: SleepTimerState = SleepTimerState(),
    onOpenQueue: () -> Unit = {},
    onOpenSleepTimer: () -> Unit = {}
) {
    val hasTrack = track != null
    var menuExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(isPresented, track?.fileId) {
        if (!isPresented || track == null) {
            menuExpanded = false
        }
    }
    val artistTargets = remember(track?.artists, track?.albumArtists) {
        track?.let { resolveTrackArtistTargets(it) }
            ?: TrackArtistTargets(names = emptyList(), albumArtistOnly = false)
    }
    val showArtistItem = artistTargets.names.isNotEmpty()
    val showAlbumItem = track != null && track.albumKey.isNotBlank()
    val scheme = MaterialTheme.colorScheme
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
            .then(modifier)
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
                contentDescription = stringResource(R.string.player_collapse),
                tint = scheme.onSurface
            )
        }
        Text(
            text = titleText,
            style = titleStyle,
            color = scheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(start = titleStartPadding, end = rightActionWidth)
                .fixedLineHeightSlot(titleStyle)
        )
        // Overflow menu sits to the left of the lyrics toggle so the toggle stays in the same
        // top-end slot in both the artwork view and the expanded lyrics page.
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
                        contentDescription = stringResource(R.string.queue_title, queueCount),
                        tint = scheme.onSurface
                    )
                }
                IconButton(
                    onClick = onOpenSleepTimer,
                    modifier = Modifier.testTag("player_sleep_timer_button")
                ) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_timer),
                        contentDescription = when {
                            sleepTimer.stopAfterCurrentTrack ->
                                stringResource(R.string.sleep_timer_stop_after_track)
                            sleepTimer.isActive -> stringResource(
                                R.string.sleep_timer_remaining,
                                formatDurationMs(sleepTimer.remainingMs)
                            )
                            else -> stringResource(R.string.sleep_timer_title)
                        },
                        tint = if (sleepTimer.isActive) {
                            scheme.primary
                        } else {
                            LocalContentColor.current
                        }
                    )
                }
            }
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    enabled = hasTrack,
                    modifier = Modifier.testTag("player_more_button")
                ) {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_more_vert),
                        contentDescription = stringResource(DesignR.string.track_more_options),
                        tint = scheme.onSurface
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    modifier = Modifier.widthIn(max = 280.dp)
                ) {
                    if (showArtistItem) {
                        val label = if (artistTargets.names.size == 1) {
                            stringResource(
                                DesignR.string.track_view_artist_named,
                                artistTargets.names.first()
                            )
                        } else {
                            stringResource(DesignR.string.track_view_artist)
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = label,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onViewArtist(artistTargets)
                            },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(DesignR.drawable.ic_person),
                                    contentDescription = null
                                )
                            }
                        )
                    }
                    if (showAlbumItem && track != null) {
                        val label = if (track.albumName.isNotBlank()) {
                            stringResource(
                                DesignR.string.track_view_album_named,
                                track.albumName
                            )
                        } else {
                            stringResource(DesignR.string.track_view_album)
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = label,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onViewAlbum(track.albumKey)
                            },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(DesignR.drawable.ic_album),
                                    contentDescription = null
                                )
                            }
                        )
                    }
                    if (showArtistItem || showAlbumItem) {
                        HorizontalDivider()
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(DesignR.string.lyrics_manager_title)) },
                        onClick = {
                            menuExpanded = false
                            onOpenLyricsManager()
                        },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(DesignR.drawable.ic_lyrics),
                                contentDescription = null
                            )
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(DesignR.string.track_detail_title)) },
                        onClick = {
                            menuExpanded = false
                            onOpenTrackDetail()
                        },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(DesignR.drawable.ic_info_outlined),
                                contentDescription = null
                            )
                        }
                    )
                }
            }
            IconButton(
                onClick = onExpandLyrics,
                enabled = hasTrack,
                modifier = Modifier.testTag("player_lyrics_button")
            ) {
                Icon(
                    painter = painterResource(DesignR.drawable.ic_lyrics),
                    contentDescription = stringResource(R.string.lyrics_expand),
                    tint = scheme.onSurface
                )
            }
        }
    }
}
