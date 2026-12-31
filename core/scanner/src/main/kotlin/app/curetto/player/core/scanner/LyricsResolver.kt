package app.curetto.player.core.scanner

import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.LyricsInfo
import app.curetto.player.core.model.LyricsSource
import java.util.Locale

data class ResolvedLyrics(val lines: List<LrcLine>, val info: LyricsInfo)

/**
 * Resolves the lyrics for a track using the playback precedence: a readable external lyrics file
 * that parses to at least one line wins, then non-empty parsed embedded lyrics, otherwise none.
 *
 * External files are dispatched by content sniffing, not by URI extension: TTML documents parse
 * into [LyricsSource.EXTERNAL_TTML] and anything else is parsed as LRC into
 * [LyricsSource.EXTERNAL_LRC]. A document that looks like TTML but fails to parse is not retried
 * as LRC; resolution falls through to embedded lyrics or [LyricsSource.NONE]. Embedded lyrics are
 * sniffed the same way and always reported as [LyricsSource.EMBEDDED]. The legacy
 * [LyricsInfo.hasExternalLrc] flag stays true whenever a non-blank external URI is bound,
 * regardless of the file format.
 */
object LyricsResolver {
    fun resolve(
        externalLrcUri: String?,
        embeddedLyrics: String?,
        readExternalBytes: (String) -> ByteArray?,
        preferredLocale: Locale = Locale.getDefault()
    ): ResolvedLyrics {
        val externalUri = externalLrcUri?.takeIf { it.isNotBlank() }
        val hasExternalLrc = externalUri != null
        val external = if (externalUri != null) {
            val bytes = readExternalBytes(externalUri)
            if (bytes != null && bytes.isNotEmpty()) {
                parseExternal(bytes, preferredLocale)
            } else {
                null
            }
        } else {
            null
        }
        val embedded = embeddedLyrics
            ?.takeIf { it.isNotBlank() }
            ?.let { parseEmbedded(it, preferredLocale) }
            ?.takeIf { it.isNotEmpty() }
        val lines = external?.lines ?: embedded.orEmpty()
        val source = when {
            external != null -> external.source
            embedded != null -> LyricsSource.EMBEDDED
            else -> LyricsSource.NONE
        }
        return ResolvedLyrics(
            lines = lines,
            info = LyricsInfo(
                source = source,
                hasExternalLrc = hasExternalLrc,
                hasEmbeddedLyrics = embedded != null
            )
        )
    }

    /**
     * Resolves only the display lines, skipping embedded lyrics parsing when an external file
     * already produced lines.
     */
    fun resolveLines(
        externalLrcUri: String?,
        embeddedLyrics: String?,
        readExternalBytes: (String) -> ByteArray?,
        preferredLocale: Locale = Locale.getDefault()
    ): List<LrcLine> {
        val external = resolveExternal(externalLrcUri, readExternalBytes, preferredLocale)
        if (external != null) return external.lines
        return embeddedLyrics
            ?.takeIf { it.isNotBlank() }
            ?.let { parseEmbedded(it, preferredLocale) }
            .orEmpty()
    }

    private fun resolveExternal(
        externalLrcUri: String?,
        readExternalBytes: (String) -> ByteArray?,
        preferredLocale: Locale
    ): ParsedLyrics? {
        val externalUri = externalLrcUri?.takeIf { it.isNotBlank() } ?: return null
        val bytes = readExternalBytes(externalUri)
        return if (bytes != null && bytes.isNotEmpty()) {
            parseExternal(bytes, preferredLocale)
        } else {
            null
        }
    }

    internal fun isReadableExternalLyrics(
        bytes: ByteArray,
        preferredLocale: Locale = Locale.getDefault(),
        expectTtml: Boolean = false
    ): Boolean = if (expectTtml) {
        TtmlParser.looksLikeTtml(bytes) && TtmlParser.parse(bytes, preferredLocale).isNotEmpty()
    } else {
        bytes.isNotEmpty() && parseExternal(bytes, preferredLocale) != null
    }

    private fun parseExternal(bytes: ByteArray, preferredLocale: Locale): ParsedLyrics? =
        if (TtmlParser.looksLikeTtml(bytes)) {
            val lines = TtmlParser.parse(bytes, preferredLocale)
            if (lines.isEmpty()) null else ParsedLyrics(lines, LyricsSource.EXTERNAL_TTML)
        } else {
            val lines = LrcParser.parse(bytes)
            if (lines.isEmpty()) null else ParsedLyrics(lines, LyricsSource.EXTERNAL_LRC)
        }

    private fun parseEmbedded(text: String, preferredLocale: Locale): List<LrcLine> =
        if (TtmlParser.looksLikeTtml(text)) {
            TtmlParser.parse(text, preferredLocale)
        } else {
            LrcParser.parse(text)
        }

    private data class ParsedLyrics(val lines: List<LrcLine>, val source: LyricsSource)
}
