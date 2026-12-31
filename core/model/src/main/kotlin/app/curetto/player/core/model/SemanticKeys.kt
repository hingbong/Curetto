package app.curetto.player.core.model

import java.text.Normalizer
import java.util.Locale

/**
 * Fallback semantic identity of a track: `normalize(title)|normalize(firstArtist)|durationSec`.
 * Used to relink playlists and backups when the audio fingerprint does not match (for example
 * after re-encoding). TrackIndex and library relinking read back the duration part with
 * [durationMs] and allow [DURATION_TOLERANCE_MS] of duration tolerance.
 */
object SemanticKeys {
    /** Duration slack for relinking after re-encoding when matching by semantic base key. */
    const val DURATION_TOLERANCE_MS: Long = 2000L

    private val WHITESPACE = Regex("\\s+")

    fun generate(title: String, artists: List<String>, durationMs: Long): String {
        val durationSec = durationMs.coerceAtLeast(0L) / 1000L
        return baseFromParts(title, artists) + "|" + durationSec
    }

    fun baseFromParts(title: String, artists: List<String>): String =
        normalizePart(title) + "|" + normalizePart(artists.firstOrNull().orEmpty())

    fun baseKey(semanticKey: String): String? {
        val index = semanticKey.lastIndexOf('|')
        return if (index <= 0) null else semanticKey.substring(0, index)
    }

    fun durationSec(semanticKey: String): Long? {
        val index = semanticKey.lastIndexOf('|')
        if (index < 0 || index + 1 >= semanticKey.length) return null
        return semanticKey.substring(index + 1).toLongOrNull()
    }

    fun durationMs(semanticKey: String): Long? = durationSec(semanticKey)
        ?.takeIf { it in 0L..(Long.MAX_VALUE / 1000L) }
        ?.times(1000L)

    fun normalizePart(value: String): String =
        Normalizer.normalize(value.trim(), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(WHITESPACE, " ")
            .trim()
}
