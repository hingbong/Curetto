package app.curetto.player.feature.player

import java.util.Locale

/**
 * Returns the embedded lyrics tag label for formats parsed by the scanner, or null when the
 * format has no embedded lyrics reader.
 */
internal fun embeddedLyricsFormatLabel(format: String): String? =
    when (format.trim().uppercase(Locale.ROOT)) {
        "MP3", "WAV" -> "ID3 USLT"
        "FLAC" -> "Vorbis Comment"
        else -> null
    }
