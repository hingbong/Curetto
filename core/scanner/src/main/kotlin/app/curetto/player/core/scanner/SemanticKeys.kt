package app.curetto.player.core.scanner

import java.text.Normalizer
import java.util.Locale

/**
 * Fallback semantic identity of a track: `normalize(title)|normalize(firstArtist)|durationSec`.
 * Used to relink playlists and backups when the audio fingerprint does not match (for example
 * after re-encoding). The duration part is also read back by [TrackIndex] for the 2 second
 * duration tolerance.
 */
object SemanticKeys {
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

    fun durationMs(semanticKey: String): Long? = durationSec(semanticKey)?.times(1000L)

    fun normalizePart(value: String): String =
        Normalizer.normalize(value.trim(), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(WHITESPACE, " ")
            .trim()
}
