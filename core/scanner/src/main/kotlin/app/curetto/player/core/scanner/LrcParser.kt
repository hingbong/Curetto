package app.curetto.player.core.scanner

import app.curetto.player.core.model.LrcLine

/**
 * Parses LRC lyrics, including enhanced LRC inline word timing tags.
 *
 * Supports `[mm:ss.xx]`, `[mm:ss.xxx]`, `[mm:ss:xx]`, `[mm:ss]` and `[hh:mm:ss.xx]` timestamps,
 * several
 * timestamps on one line (with optional whitespace between them), and enhanced LRC inline tags such
 * as `<00:13.54>` inside timed line content. Lines that share a timestamp are merged: the first
 * line becomes [LrcLine.primaryText], a single translated line becomes [LrcLine.secondaryText],
 * and with three or more lines a Latin-dominant line is detected as [LrcLine.transliterationText]
 * while the remaining lines are joined with newlines into [LrcLine.secondaryText]. The standalone
 * `[offset:N]` metadata tag follows the mainstream LRC sign convention: positive values advance
 * lyrics earlier by N milliseconds and negative values delay them. Offset magnitudes are clamped to
 * one hour. Text without any timestamp is returned as a plain (untimed) lyric list with
 * `startTimeMs = 0`.
 */
object LrcParser {
    /** Upper bound for an LRC document, matching the TTML cap. */
    const val MAX_LRC_BYTES: Int = 2 * 1024 * 1024

    /** Upper bound for `[offset:N]` magnitude (1 hour) to avoid shifting timestamps wildly. */
    internal const val MAX_OFFSET_MS: Long = 3_600_000L

    private const val MAX_LINES = 20_000

    private val TIME_TAG = Regex(
        "\\[(?:(\\d{1,2}):(\\d{1,2}):(\\d{1,2})\\.(\\d{1,3})|" +
            "(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?)\\]"
    )
    private val OFFSET_TAG = Regex("^\\[offset\\s*:\\s*([+-]?\\d+)\\s*]$", RegexOption.IGNORE_CASE)
    private val METADATA_TAG = Regex("^\\[[a-zA-Z#]+:[^\\]]*]$")
    private val ELRC_INLINE_TAG = Regex("<\\d{1,3}:\\d{2}(?::\\d{2})?(?:[.:]\\d{1,3})?>")
    private val LINE_BREAK = Regex("\\r\\n|\\n|\\r")

    fun parse(bytes: ByteArray): List<LrcLine> {
        if (bytes.isEmpty() || bytes.size > MAX_LRC_BYTES) return emptyList()
        return parse(SafeCharsetDecoder.decode(bytes))
    }

    fun parse(text: String): List<LrcLine> {
        if (text.isEmpty() || text.length > MAX_LRC_BYTES) return emptyList()
        val cleaned = text.removePrefix("\uFEFF")
        val offsetMs = parseOffsetMs(cleaned)
        val timed = LinkedHashMap<Long, MutableList<String>>()
        val plainLines = mutableListOf<String>()
        var hasTimed = false
        var remainingTags = MAX_LINES
        var remainingText = MAX_LRC_BYTES
        for (rawLine in cleaned.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val matches = leadingTimeTags(line, remainingTags) ?: return emptyList()
            remainingTags -= matches.size
            if (matches.isEmpty()) {
                if (!METADATA_TAG.matches(line)) plainLines.add(line)
                if (plainLines.size > MAX_LINES) return emptyList()
                continue
            }
            hasTimed = true
            val rawContent = line.substring(matches.last().range.last + 1)
            val content = ELRC_INLINE_TAG.replace(rawContent, "").trim()
            if (content.isEmpty()) continue
            // Each timestamp gets a copy of the line.
            if (content.length > remainingText / matches.size) return emptyList()
            remainingText -= content.length * matches.size
            for (match in matches) {
                val hasHours = match.groupValues[1].isNotEmpty()
                val hours = if (hasHours) match.groupValues[1].toLongOrNull() ?: 0L else 0L
                val minutes = if (hasHours) {
                    match.groupValues[2].toLongOrNull() ?: continue
                } else {
                    match.groupValues[5].toLongOrNull() ?: continue
                }
                val seconds = if (hasHours) {
                    match.groupValues[3].toLongOrNull() ?: continue
                } else {
                    match.groupValues[6].toLongOrNull() ?: continue
                }
                val millis = parseMillis(
                    if (hasHours) match.groupValues[4] else match.groupValues[7]
                )
                val rawTime = hours * 3_600_000L + minutes * 60_000L + seconds * 1000L + millis
                val startTimeMs = (rawTime - offsetMs).coerceAtLeast(0L)
                timed.getOrPut(startTimeMs) { mutableListOf() }.add(content)
            }
        }
        if (!hasTimed) {
            return plainLines.map { LrcLine(startTimeMs = 0L, primaryText = it) }
        }
        return timed.entries.sortedBy { it.key }.map { (startTimeMs, texts) ->
            val primary = texts.first()
            val extras = texts.drop(1).filter { it != primary }.distinct()
            val (secondary, transliteration) = mergeText(primary, extras)
            LrcLine(
                startTimeMs = startTimeMs,
                primaryText = primary,
                secondaryText = secondary,
                transliterationText = transliteration
            )
        }
    }

    fun isTimedLines(lines: List<LrcLine>): Boolean =
        lines.any { it.startTimeMs > 0L || it.endTimeMs != null }

    fun applyOffset(lines: List<LrcLine>, offsetMs: Long): List<LrcLine> {
        val clamped = offsetMs.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
        if (clamped == 0L || !isTimedLines(lines)) return lines
        return lines.map { line ->
            val newStart = (line.startTimeMs - clamped).coerceAtLeast(0L)
            val newEnd = line.endTimeMs?.let { (it - clamped).coerceAtLeast(newStart) }
            line.copy(startTimeMs = newStart, endTimeMs = newEnd)
        }.sortedBy { it.startTimeMs }
    }

    fun updateOrInsertOffsetTag(rawText: String, deltaOffsetMs: Long): String {
        val cleaned = rawText.removePrefix("\uFEFF")
        val lineSeparator = if (cleaned.contains("\r\n")) "\r\n" else "\n"
        val lines = cleaned.split(LINE_BREAK).toMutableList()
        val matchIndex = lines.indexOfFirst { OFFSET_TAG.matches(it.trim()) }
        val clampedDelta = deltaOffsetMs.coerceIn(-MAX_OFFSET_MS * 2L, MAX_OFFSET_MS * 2L)
        if (matchIndex >= 0) {
            val match = OFFSET_TAG.matchEntire(lines[matchIndex].trim())
            val existingOffset = parseClampedOffsetValue(match?.groupValues?.get(1).orEmpty())
            val newOffset = (existingOffset + clampedDelta).coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
            for (index in lines.lastIndex downTo matchIndex + 1) {
                if (OFFSET_TAG.matches(lines[index].trim())) {
                    lines.removeAt(index)
                }
            }
            if (newOffset != 0L) {
                lines[matchIndex] = "[offset:$newOffset]"
            } else {
                lines.removeAt(matchIndex)
            }
            return lines.joinToString(lineSeparator)
        }
        val newOffset = clampedDelta.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
        if (newOffset == 0L) return cleaned
        return "[offset:$newOffset]$lineSeparator$cleaned"
    }

    fun hasBinaryNullBytes(bytes: ByteArray): Boolean {
        if (SafeCharsetDecoder.hasUtf16Bom(bytes)) return false
        val limit = minOf(bytes.size, 8192)
        for (index in 0 until limit) {
            if (bytes[index] == 0.toByte()) return true
        }
        return false
    }

    private fun parseOffsetMs(text: String): Long {
        for (rawLine in text.lineSequence()) {
            val match = OFFSET_TAG.matchEntire(rawLine.trim()) ?: continue
            return parseClampedOffsetValue(match.groupValues[1])
        }
        return 0L
    }

    private fun parseClampedOffsetValue(rawValue: String): Long {
        val parsed = rawValue.toLongOrNull()
        return if (parsed != null) {
            parsed.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
        } else if (rawValue.startsWith('-')) {
            -MAX_OFFSET_MS
        } else {
            MAX_OFFSET_MS
        }
    }

    /**
     * Returns the timestamp tags that start the line and directly follow each other (allowing
     * optional whitespace between them). A timestamp that appears inside the lyric text is content,
     * not a second timed line.
     */
    private fun leadingTimeTags(line: String, limit: Int): List<MatchResult>? {
        val matches = mutableListOf<MatchResult>()
        var index = 0
        while (true) {
            val match = TIME_TAG.matchAt(line, index) ?: break
            if (matches.size >= limit) return null
            matches.add(match)
            index = match.range.last + 1
            while (index < line.length && line[index].isWhitespace()) index++
        }
        return matches
    }

    private fun mergeText(primary: String, extras: List<String>): Pair<String?, String?> {
        if (extras.isEmpty()) return null to null
        if (extras.size == 1) return extras[0] to null
        val primaryIsLatin = looksLikeTransliteration(primary)
        val hasLatinExtra = extras.any { looksLikeTransliteration(it) }
        if (primaryIsLatin && !hasLatinExtra) {
            return extras.joinToString("\n").takeIf { it.isNotBlank() } to null
        }
        val transliterationIndex = extras.indexOfFirst { looksLikeTransliteration(it) }
        if (transliterationIndex < 0) {
            return extras.joinToString("\n").takeIf { it.isNotBlank() } to null
        }
        val transliteration = extras[transliterationIndex]
        val remaining = extras.filterIndexed { index, _ -> index != transliterationIndex }
        val secondary = remaining.joinToString("\n").takeIf { it.isNotBlank() }
        return secondary to transliteration
    }

    private fun parseMillis(fraction: String): Long {
        if (fraction.isEmpty()) return 0L
        val digits = fraction.take(3)
        val value = digits.toLongOrNull() ?: return 0L
        return when (digits.length) {
            1 -> value * 100L
            2 -> value * 10L
            else -> value
        }
    }
}

/**
 * Returns true when [text] is dominated by Latin letters, which is how romanized lyric lines are
 * recognized among three or more lines sharing an LRC timestamp. Whitespace, digits, punctuation
 * and note symbols are ignored; a stray CJK character is tolerated while the Latin share stays at
 * or above 70%.
 */
internal fun looksLikeTransliteration(text: String): Boolean = isLatinDominant(text)

private fun isLatinDominant(text: String): Boolean {
    var latinCount = 0
    var cjkCount = 0
    var index = 0
    while (index < text.length) {
        val codePoint = text.codePointAt(index)
        when (Character.UnicodeScript.of(codePoint)) {
            Character.UnicodeScript.LATIN -> latinCount++
            Character.UnicodeScript.HAN -> cjkCount++
            Character.UnicodeScript.HIRAGANA -> cjkCount++
            Character.UnicodeScript.KATAKANA -> cjkCount++
            Character.UnicodeScript.HANGUL -> cjkCount++
            else -> Unit
        }
        index += Character.charCount(codePoint)
    }
    if (latinCount == 0) return false
    return latinCount.toFloat() / (latinCount + cjkCount) >= 0.70f
}
