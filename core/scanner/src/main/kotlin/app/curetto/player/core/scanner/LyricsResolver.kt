package app.curetto.player.core.scanner

import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsInfo
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.LyricsSource
import app.curetto.player.core.model.TrackLyricsPreference
import java.util.Locale

data class ResolvedLyrics(val lines: List<LrcLine>, val info: LyricsInfo)

data class ExternalLyricsCandidateInput(
    val uri: String,
    val displayName: String,
    val format: LyricsFileFormat
)

data class ParsedLyricsSummary(
    val lines: List<LrcLine>,
    val detectedFormat: LyricsFileFormat,
    val isTimed: Boolean,
    val hasTranslation: Boolean,
    val hasTransliteration: Boolean
)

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

    fun inspectText(
        rawText: String,
        preferredLocale: Locale = Locale.getDefault()
    ): ParsedLyricsSummary {
        if (rawText.isBlank()) {
            return ParsedLyricsSummary(
                lines = emptyList(),
                detectedFormat = LyricsFileFormat.LRC,
                isTimed = false,
                hasTranslation = false,
                hasTransliteration = false
            )
        }
        return if (TtmlParser.looksLikeTtml(rawText)) {
            summarize(TtmlParser.parse(rawText, preferredLocale), LyricsFileFormat.TTML)
        } else {
            summarize(LrcParser.parse(rawText), LyricsFileFormat.LRC)
        }
    }

    fun inspectBytes(
        bytes: ByteArray,
        fileFormatHint: LyricsFileFormat? = null,
        preferredLocale: Locale = Locale.getDefault()
    ): ParsedLyricsSummary? {
        val maxBytes = maxOf(LrcParser.MAX_LRC_BYTES, TtmlParser.MAX_TTML_BYTES)
        if (bytes.isEmpty() || bytes.size > maxBytes) return null
        if (fileFormatHint == LyricsFileFormat.TXT && LrcParser.hasBinaryNullBytes(bytes)) {
            return null
        }
        if (fileFormatHint != LyricsFileFormat.TXT && TtmlParser.looksLikeTtml(bytes)) {
            val lines = TtmlParser.parse(bytes, preferredLocale)
            return if (lines.isEmpty()) null else summarize(lines, LyricsFileFormat.TTML)
        }
        if (LrcParser.hasBinaryNullBytes(bytes)) return null
        val lines = LrcParser.parse(SafeCharsetDecoder.decode(bytes))
        return if (lines.isEmpty()) null else summarize(lines, LyricsFileFormat.LRC)
    }

    fun resolveWithCandidates(
        externalFiles: List<ExternalLyricsCandidateInput>,
        embeddedLyrics: String?,
        preference: TrackLyricsPreference?,
        readExternalBytes: (String) -> ByteArray?,
        preferredLocale: Locale = Locale.getDefault()
    ): ResolvedLyrics {
        val offsetMs = (preference?.offsetMs ?: 0L)
            .coerceIn(-LrcParser.MAX_OFFSET_MS, LrcParser.MAX_OFFSET_MS)
        val embeddedParsed = embeddedLyrics
            ?.takeIf { it.isNotBlank() }
            ?.let { inspectText(it, preferredLocale) }
            ?.takeIf { it.lines.isNotEmpty() }
        val hasEmbedded = embeddedParsed != null
        val hasExternal = externalFiles.isNotEmpty()
        val externalCount = externalFiles.size

        if (preference?.selectionMode == LyricsSelectionMode.NONE) {
            return ResolvedLyrics(
                lines = emptyList(),
                info = LyricsInfo(
                    source = LyricsSource.NONE,
                    hasExternalLrc = hasExternal,
                    hasEmbeddedLyrics = hasEmbedded,
                    externalCount = externalCount,
                    activeFileName = null,
                    isManualSelection = true,
                    isTimed = false,
                    offsetMs = offsetMs
                )
            )
        }

        if (preference?.selectionMode == LyricsSelectionMode.EMBEDDED && embeddedParsed != null) {
            return ResolvedLyrics(
                lines = LrcParser.applyOffset(embeddedParsed.lines, offsetMs),
                info = LyricsInfo(
                    source = LyricsSource.EMBEDDED,
                    hasExternalLrc = hasExternal,
                    hasEmbeddedLyrics = true,
                    externalCount = externalCount,
                    activeFileName = null,
                    isManualSelection = true,
                    isTimed = embeddedParsed.isTimed,
                    offsetMs = offsetMs
                )
            )
        }

        var failedManualUri: String? = null
        if (preference?.selectionMode == LyricsSelectionMode.EXTERNAL_FILE &&
            !preference.selectedFileName.isNullOrBlank()
        ) {
            val targetName = preference.selectedFileName
            val matched = externalFiles.firstOrNull {
                it.displayName.equals(targetName, ignoreCase = true)
            }
            if (matched != null) {
                val parsed = parseExternalCandidate(matched, readExternalBytes, preferredLocale)
                if (parsed != null) {
                    return ResolvedLyrics(
                        lines = LrcParser.applyOffset(parsed.summary.lines, offsetMs),
                        info = LyricsInfo(
                            source = parsed.source,
                            hasExternalLrc = hasExternal,
                            hasEmbeddedLyrics = hasEmbedded,
                            externalCount = externalCount,
                            activeFileName = parsed.displayName,
                            isManualSelection = true,
                            isTimed = parsed.summary.isTimed,
                            offsetMs = offsetMs
                        )
                    )
                }
                failedManualUri = matched.uri
            }
        }

        val candidates = mutableListOf<AutoCandidate>()
        for (file in externalFiles) {
            if (file.uri == failedManualUri) continue
            val parsed = parseExternalCandidate(file, readExternalBytes, preferredLocale)
                ?: continue
            candidates.add(
                AutoCandidate(
                    lines = parsed.summary.lines,
                    source = parsed.source,
                    format = parsed.effectiveFormat,
                    displayName = parsed.displayName,
                    isTimed = parsed.summary.isTimed,
                    tier = autoLyricsTier(
                        isTimed = parsed.summary.isTimed,
                        format = parsed.effectiveFormat,
                        isEmbedded = false
                    )
                )
            )
        }
        if (embeddedParsed != null) {
            candidates.add(
                AutoCandidate(
                    lines = embeddedParsed.lines,
                    source = LyricsSource.EMBEDDED,
                    format = embeddedParsed.detectedFormat,
                    displayName = null,
                    isTimed = embeddedParsed.isTimed,
                    tier = autoLyricsTier(
                        isTimed = embeddedParsed.isTimed,
                        format = embeddedParsed.detectedFormat,
                        isEmbedded = true
                    )
                )
            )
        }

        val winner = candidates.minWithOrNull(
            compareByDescending<AutoCandidate> { it.tier }
                .thenByDescending { formatTieRank(it.format) }
                .thenBy { it.displayName.orEmpty().lowercase(Locale.ROOT) }
                .thenBy { it.displayName.orEmpty() }
        ) ?: return ResolvedLyrics(
            lines = emptyList(),
            info = LyricsInfo(
                source = LyricsSource.NONE,
                hasExternalLrc = hasExternal,
                hasEmbeddedLyrics = hasEmbedded,
                externalCount = externalCount,
                activeFileName = null,
                isManualSelection = false,
                isTimed = false,
                offsetMs = offsetMs
            )
        )

        return ResolvedLyrics(
            lines = LrcParser.applyOffset(winner.lines, offsetMs),
            info = LyricsInfo(
                source = winner.source,
                hasExternalLrc = hasExternal,
                hasEmbeddedLyrics = hasEmbedded,
                externalCount = externalCount,
                activeFileName = winner.displayName,
                isManualSelection = false,
                isTimed = winner.isTimed,
                offsetMs = offsetMs
            )
        )
    }

    internal fun autoLyricsTier(
        isTimed: Boolean,
        format: LyricsFileFormat?,
        isEmbedded: Boolean
    ): Int = when {
        isEmbedded -> if (isTimed) 4 else 1
        isTimed -> when (format) {
            LyricsFileFormat.TTML -> 7
            LyricsFileFormat.LRC -> 6
            LyricsFileFormat.TXT -> 5
            null -> 0
        }
        else -> when (format) {
            LyricsFileFormat.TTML, LyricsFileFormat.LRC -> 3
            LyricsFileFormat.TXT -> 2
            null -> 0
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

    private fun summarize(
        lines: List<LrcLine>,
        detectedFormat: LyricsFileFormat
    ): ParsedLyricsSummary = ParsedLyricsSummary(
        lines = lines,
        detectedFormat = detectedFormat,
        isTimed = LrcParser.isTimedLines(lines),
        hasTranslation = lines.any { !it.secondaryText.isNullOrBlank() },
        hasTransliteration = lines.any { !it.transliterationText.isNullOrBlank() }
    )

    private fun parseExternalCandidate(
        candidate: ExternalLyricsCandidateInput,
        readExternalBytes: (String) -> ByteArray?,
        preferredLocale: Locale
    ): ParsedCandidate? {
        if (candidate.uri.isBlank()) return null
        val bytes = readExternalBytes(candidate.uri) ?: return null
        val summary = inspectBytes(
            bytes = bytes,
            fileFormatHint = candidate.format,
            preferredLocale = preferredLocale
        ) ?: return null
        val source = when {
            candidate.format == LyricsFileFormat.TXT -> LyricsSource.EXTERNAL_TXT
            summary.detectedFormat == LyricsFileFormat.TTML -> LyricsSource.EXTERNAL_TTML
            candidate.format == LyricsFileFormat.TTML -> LyricsSource.EXTERNAL_TTML
            else -> LyricsSource.EXTERNAL_LRC
        }
        val effectiveFormat = when (source) {
            LyricsSource.EXTERNAL_TTML -> LyricsFileFormat.TTML
            LyricsSource.EXTERNAL_TXT -> LyricsFileFormat.TXT
            else -> LyricsFileFormat.LRC
        }
        return ParsedCandidate(
            summary = summary,
            source = source,
            effectiveFormat = effectiveFormat,
            displayName = candidate.displayName
        )
    }

    private fun formatTieRank(format: LyricsFileFormat?): Int = when (format) {
        LyricsFileFormat.TTML -> 3
        LyricsFileFormat.LRC -> 2
        LyricsFileFormat.TXT -> 1
        null -> 0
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

    private data class ParsedCandidate(
        val summary: ParsedLyricsSummary,
        val source: LyricsSource,
        val effectiveFormat: LyricsFileFormat,
        val displayName: String
    )

    private data class AutoCandidate(
        val lines: List<LrcLine>,
        val source: LyricsSource,
        val format: LyricsFileFormat,
        val displayName: String?,
        val isTimed: Boolean,
        val tier: Int
    )
}
