package app.curetto.player.feature.stats

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.stats.StatsCalculator

/** Maps the calculator sentinel and blank artist names to the localized unknown-artist label. */
@Composable
internal fun localizedArtistName(artistName: String): String =
    if (artistName.isBlank() || artistName == StatsCalculator.UNKNOWN_ARTIST) {
        stringResource(DesignR.string.unknown_artist)
    } else {
        artistName
    }

/** Falls back to the localized unknown-track label for blank track titles. */
@Composable
internal fun localizedTrackTitle(title: String): String =
    if (title.isBlank()) stringResource(R.string.unknown_track) else title

/** Falls back to the localized unknown-album label for blank album names. */
@Composable
internal fun localizedAlbumName(albumName: String): String =
    if (albumName.isBlank()) stringResource(R.string.unknown_album) else albumName
