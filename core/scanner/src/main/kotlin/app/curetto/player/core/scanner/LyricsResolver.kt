package app.curetto.player.core.scanner

import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.LyricsInfo
import app.curetto.player.core.model.LyricsSource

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
        readExternalBytes: (String) -> ByteArray?
    ): ResolvedLyrics {
        val externalUri = externalLrcUri?.takeIf { it.isNotBlank() }
        val hasExternalLrc = externalUri != null
        val external = if (externalUri != null) {
            val bytes = readExternalBytes(externalUri)
            if (bytes != null && bytes.isNotEmpty()) parseExternal(bytes) else null
        } else {
            null
        }
        val embedded = embeddedLyrics
            ?.takeIf { it.isNotBlank() }
            ?.let { parseEmbedded(it) }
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

    private fun parseExternal(bytes: ByteArray): ParsedLyrics? =
        if (TtmlParser.looksLikeTtml(bytes)) {
            val lines = TtmlParser.parse(bytes)
            if (lines.isEmpty()) null else ParsedLyrics(lines, LyricsSource.EXTERNAL_TTML)
        } else {
            val lines = LrcParser.parse(bytes)
            if (lines.isEmpty()) null else ParsedLyrics(lines, LyricsSource.EXTERNAL_LRC)
        }

    private fun parseEmbedded(text: String): List<LrcLine> =
        if (TtmlParser.looksLikeTtml(text)) TtmlParser.parse(text) else LrcParser.parse(text)

    private data class ParsedLyrics(val lines: List<LrcLine>, val source: LyricsSource)
}
