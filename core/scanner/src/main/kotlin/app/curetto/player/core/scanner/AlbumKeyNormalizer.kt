package app.curetto.player.core.scanner

import java.text.Normalizer
import java.util.Locale

/**
 * Album grouping key: `normalize(albumName) + "::" + (primaryAlbumArtist ?: relativePath)`.
 *
 * Japanese voice-actor compilation albums often have no album artist tag; those fall back to the
 * containing folder so same-named "best of" compilations in different folders stay apart while
 * tracks of one folder aggregate into one album.
 */
object AlbumKeyNormalizer {
    private val WHITESPACE = Regex("\\s+")

    fun normalize(albumName: String): String =
        Normalizer.normalize(albumName.trim(), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(WHITESPACE, " ")
            .trim()

    fun primaryAlbumArtist(albumArtists: List<String>): String? =
        albumArtists.firstNotNullOfOrNull { artist -> artist.trim().takeIf { it.isNotEmpty() } }

    fun albumKey(albumName: String, albumArtists: List<String>, relativePath: String): String {
        val suffix = primaryAlbumArtist(albumArtists) ?: relativePath.trimEnd('/')
        return normalize(albumName) + "::" + suffix
    }
}
