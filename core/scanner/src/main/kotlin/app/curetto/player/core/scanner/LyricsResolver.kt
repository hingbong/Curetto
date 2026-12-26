package app.curetto.player.core.scanner

import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.LyricsInfo
import app.curetto.player.core.model.LyricsSource

data class ResolvedLyrics(val lines: List<LrcLine>, val info: LyricsInfo)

/**
 * Resolves the lyrics for a track using the playback precedence: a readable external `.lrc` that
 * parses to at least one line wins, then non-empty parsed embedded lyrics, otherwise none.
 */
object LyricsResolver {
    fun resolve(
        externalLrcUri: String?,
        embeddedLyrics: String?,
        readExternalBytes: (String) -> ByteArray?
    ): ResolvedLyrics {
        val externalUri = externalLrcUri?.takeIf { it.isNotBlank() }
        val hasExternalLrc = externalUri != null
        val externalLines = if (externalUri != null) {
            val bytes = readExternalBytes(externalUri)
            if (bytes != null && bytes.isNotEmpty()) {
                LrcParser.parse(bytes).takeIf { it.isNotEmpty() }
            } else {
                null
            }
        } else {
            null
        }
        val embeddedLines = embeddedLyrics
            ?.takeIf { it.isNotBlank() }
            ?.let { LrcParser.parse(it) }
            ?.takeIf { it.isNotEmpty() }
            .orEmpty()
        val source = when {
            externalLines != null -> LyricsSource.EXTERNAL_LRC
            embeddedLines.isNotEmpty() -> LyricsSource.EMBEDDED
            else -> LyricsSource.NONE
        }
        return ResolvedLyrics(
            lines = externalLines ?: embeddedLines,
            info = LyricsInfo(
                source = source,
                hasExternalLrc = hasExternalLrc,
                hasEmbeddedLyrics = embeddedLines.isNotEmpty()
            )
        )
    }
}
