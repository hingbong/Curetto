package app.curetto.player.feature.library.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.designsystem.component.HiResBadge
import app.curetto.player.core.designsystem.component.TrackArtistTargets
import app.curetto.player.core.designsystem.component.resolveTrackArtistTargets
import app.curetto.player.core.designsystem.format.formatArtistsLocalized
import app.curetto.player.core.designsystem.format.formatDurationMs
import app.curetto.player.core.designsystem.image.CurettoArtwork
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.feature.library.R

/** Standard song row: cover, title, artists, Hi-Res badge and duration. */
@Composable
internal fun TrackRow(
    track: TrackSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isCurrentPlaying: Boolean = false,
    isHighlighted: Boolean = false,
    trailing: (@Composable () -> Unit)? = null
) {
    val backgroundColor = rememberTrackHighlightColor(isHighlighted)
    val titleColor = if (isCurrentPlaying) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val titleFontWeight: FontWeight? = if (isCurrentPlaying) FontWeight.SemiBold else null
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .background(backgroundColor)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CurettoArtwork(
            contentUri = track.contentUri,
            albumKey = track.albumKey,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            shape = RoundedCornerShape(12.dp)
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp)
        ) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyLarge,
                color = titleColor,
                fontWeight = titleFontWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatArtistsLocalized(track),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (track.isHiRes) {
                    HiResBadge(modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
        Text(
            text = formatDurationMs(track.durationMs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        trailing?.invoke()
    }
}

@Composable
private fun rememberTrackHighlightColor(isHighlighted: Boolean): Color {
    val highlightColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    val alpha = remember { Animatable(if (isHighlighted) 1f else 0f) }
    LaunchedEffect(isHighlighted) {
        if (!isHighlighted && alpha.value == 0f) return@LaunchedEffect
        alpha.animateTo(
            targetValue = if (isHighlighted) 1f else 0f,
            animationSpec = tween(220)
        )
    }
    return if (alpha.value == 0f) {
        Color.Transparent
    } else {
        highlightColor.copy(alpha = highlightColor.alpha * alpha.value)
    }
}

/** Overflow menu for a song preserving play/playlist actions plus inspection & navigation. */
@Composable
internal fun TrackOverflowMenu(
    track: TrackSummary,
    onEnqueueNext: () -> Unit,
    modifier: Modifier = Modifier,
    onAddToPlaylist: (() -> Unit)? = null,
    excludeArtistName: String? = null,
    onViewArtist: ((TrackArtistTargets) -> Unit)? = null,
    onViewAlbum: (() -> Unit)? = null,
    onManageLyrics: (() -> Unit)? = null,
    onOpenTrackDetail: (() -> Unit)? = null
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box(modifier = modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(
                painter = painterResource(DesignR.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.track_more_actions)
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(max = 280.dp)
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.track_play_next)) },
                onClick = {
                    expanded = false
                    onEnqueueNext()
                },
                leadingIcon = {
                    Icon(
                        painter = painterResource(DesignR.drawable.ic_play_arrow),
                        contentDescription = null
                    )
                }
            )
            if (onAddToPlaylist != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.add_to_playlist)) },
                    onClick = {
                        expanded = false
                        onAddToPlaylist()
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(DesignR.drawable.ic_playlist_add),
                            contentDescription = null
                        )
                    }
                )
            }
            TrackInspectionMenuItems(
                track = track,
                onDismissMenu = { expanded = false },
                excludeArtistName = excludeArtistName,
                onViewArtist = onViewArtist,
                onViewAlbum = onViewAlbum,
                onManageLyrics = onManageLyrics,
                onOpenTrackDetail = onOpenTrackDetail
            )
        }
    }
}

/** Shared secondary section for track overflow menus (artist/album links, lyrics, details). */
@Composable
internal fun TrackInspectionMenuItems(
    track: TrackSummary,
    onDismissMenu: () -> Unit,
    excludeArtistName: String? = null,
    onViewArtist: ((TrackArtistTargets) -> Unit)? = null,
    onViewAlbum: (() -> Unit)? = null,
    onManageLyrics: (() -> Unit)? = null,
    onOpenTrackDetail: (() -> Unit)? = null
) {
    val artistTargets = remember(track.artists, track.albumArtists, excludeArtistName) {
        resolveTrackArtistTargets(track, excludeArtistName)
    }
    val showArtist = onViewArtist != null && artistTargets.names.isNotEmpty()
    val showAlbum = onViewAlbum != null && track.albumKey.isNotBlank()
    val showAny = showArtist || showAlbum || onManageLyrics != null || onOpenTrackDetail != null
    if (!showAny) return

    HorizontalDivider()
    if (onViewArtist != null && artistTargets.names.isNotEmpty()) {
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
                onDismissMenu()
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
    if (onViewAlbum != null && track.albumKey.isNotBlank()) {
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
                onDismissMenu()
                onViewAlbum()
            },
            leadingIcon = {
                Icon(
                    painter = painterResource(DesignR.drawable.ic_album),
                    contentDescription = null
                )
            }
        )
    }
    if (onManageLyrics != null) {
        DropdownMenuItem(
            text = { Text(stringResource(DesignR.string.lyrics_manager_title)) },
            onClick = {
                onDismissMenu()
                onManageLyrics()
            },
            leadingIcon = {
                Icon(
                    painter = painterResource(DesignR.drawable.ic_lyrics),
                    contentDescription = null
                )
            }
        )
    }
    if (onOpenTrackDetail != null) {
        DropdownMenuItem(
            text = { Text(stringResource(DesignR.string.track_detail_title)) },
            onClick = {
                onDismissMenu()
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
