package app.curetto.player.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R
import app.curetto.player.core.model.TrackSummary
import java.util.Locale

/** Artist destinations resolved from a track, matching `LibraryRepository`'s artist filter. */
@Immutable
data class TrackArtistTargets(val names: List<String>, val albumArtistOnly: Boolean)

/**
 * Resolves artist navigation targets for [track]. Uses performer credits when present; falls back
 * to album artists with `albumArtistOnly = true` when performer credits are empty so the detail
 * screen query finds those tracks.
 */
fun resolveTrackArtistTargets(
    track: TrackSummary,
    excludeArtistName: String? = null
): TrackArtistTargets {
    val performers = track.artists
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinctBy { it.lowercase(Locale.ROOT) }
    val (rawNames, albumArtistOnly) = if (performers.isNotEmpty()) {
        performers to false
    } else {
        track.albumArtists
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinctBy { it.lowercase(Locale.ROOT) } to true
    }
    val excluded = excludeArtistName?.trim()?.takeIf { it.isNotEmpty() }
    val filtered = if (excluded != null) {
        rawNames.filterNot { it.equals(excluded, ignoreCase = true) }
    } else {
        rawNames
    }
    return TrackArtistTargets(names = filtered, albumArtistOnly = albumArtistOnly)
}

/** Dialog letting the user choose which artist page to open for a multi-artist track. */
@Composable
fun TrackArtistPickerDialog(
    artists: List<String>,
    onSelectArtist: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.track_choose_artist_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                artists.forEach { artistName ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { onSelectArtist(artistName) }
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_person),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = artistName,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.action_cancel))
            }
        }
    )
}
