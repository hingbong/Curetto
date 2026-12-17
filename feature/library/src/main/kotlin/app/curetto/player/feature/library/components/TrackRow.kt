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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.component.HiResBadge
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

/** Overflow menu for a song with "play next" and "add to playlist". */
@Composable
internal fun TrackOverflowMenu(
    onEnqueueNext: () -> Unit,
    modifier: Modifier = Modifier,
    onAddToPlaylist: (() -> Unit)? = null
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Filled.MoreVert,
                contentDescription = stringResource(R.string.track_more_actions)
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.track_play_next)) },
                onClick = {
                    expanded = false
                    onEnqueueNext()
                },
                leadingIcon = {
                    Icon(imageVector = Icons.Filled.PlayArrow, contentDescription = null)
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
                            imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                            contentDescription = null
                        )
                    }
                )
            }
        }
    }
}
