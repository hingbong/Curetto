package app.curetto.player.core.designsystem.format

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.curetto.player.core.designsystem.R
import app.curetto.player.core.model.TrackSummary
import java.util.Locale
import kotlin.math.abs

/** Formats a duration as `m:ss` or `h:mm:ss`. Negative values keep their magnitude. */
fun formatDurationMs(durationMs: Long): String {
    val totalSeconds = abs(durationMs) / 1000L
    val seconds = totalSeconds % 60L
    val minutes = (totalSeconds / 60L) % 60L
    val hours = totalSeconds / 3600L
    return if (hours > 0L) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }
}

/** Formats a sample rate as an integer kHz value when possible (96kHz, 44.1kHz). */
fun formatSampleRateKHz(sampleRate: Int): String? {
    if (sampleRate <= 0) return null
    val khz = sampleRate / 1000.0
    val number = if (sampleRate % 1000 == 0) {
        (sampleRate / 1000).toString()
    } else {
        String.format(Locale.ROOT, "%.1f", khz)
    }
    return "${number}kHz"
}

/** e.g. `FLAC · 96kHz / 24bit` for a Hi-Res FLAC track. */
fun formatAudioSpec(track: TrackSummary): String {
    val format = track.format.trim().uppercase(Locale.ROOT)
    val sampleRate = formatSampleRateKHz(track.sampleRate)
    val bitDepth = if (track.bitDepth > 0) "${track.bitDepth}bit" else null
    val quality = listOfNotNull(sampleRate, bitDepth).joinToString(separator = " / ")
    return listOfNotNull(
        format.takeIf { it.isNotEmpty() },
        quality.takeIf { it.isNotEmpty() }
    ).joinToString(separator = " · ")
}

/** Artists shown for a track, falling back to album artists when the performer list is empty. */
fun formatArtists(track: TrackSummary, fallbackArtist: String): String {
    val names = track.artists.ifEmpty { track.albumArtists }
    return names.joinToString(separator = " / ").ifEmpty { fallbackArtist }
}

/** [formatArtists] with the localized unknown-artist fallback, for use in Compose UI. */
@Composable
fun formatArtistsLocalized(track: TrackSummary): String =
    formatArtists(track, stringResource(R.string.unknown_artist))
