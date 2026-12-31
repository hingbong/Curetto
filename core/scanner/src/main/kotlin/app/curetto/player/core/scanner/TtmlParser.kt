package app.curetto.player.core.scanner

import android.util.Xml
import app.curetto.player.core.model.LrcLine
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.Reader
import java.io.StringReader
import java.util.Locale
import org.xmlpull.v1.XmlPullParser

/**
 * Streaming TTML lyrics parser backed by Android's native [XmlPullParser].
 *
 * The parser is namespace tolerant: metadata and timing attributes are matched by local name so
 * files work with the iTunes TTML namespace, a custom prefix, or no prefix at all. Document order
 * is preserved for line text, word-timed spans are concatenated without adding spaces, and inline
 * `x-translation` / `x-roman` spans are used as fallback when head metadata has no entry for the
 * line key. DTD declarations are rejected to prevent XXE/entity expansion. Lines are returned
 * sorted by start time; malformed input yields an empty list.
 */
object TtmlParser {
    const val MAX_TTML_BYTES: Int = 2 * 1024 * 1024

    private const val ITUNES_NAMESPACE = "http://music.apple.com/lyric-ttml-internal"
    private const val TTM_NAMESPACE = "http://www.w3.org/ns/ttml#metadata"
    private const val XML_NAMESPACE = "http://www.w3.org/XML/1998/namespace"
    private const val MAX_XML_DEPTH = 64
    private const val LOOKAHEAD_BYTES = 512
    private const val LATN_MARKER = "-latn"
    private val WHITESPACE_RUN = Regex("\\s+")
    private val TTML_OPENING_TAG =
        Regex("^<(?:[a-zA-Z0-9_.-]+:)?(?:tt|body|div)(?:\\s|>|/)", RegexOption.IGNORE_CASE)
    private val HANS_REGIONS = setOf("zh-cn", "zh-sg", "zh-my")
    private val HANT_REGIONS = setOf("zh-tw", "zh-hk", "zh-mo")

    @Volatile
    internal var parserFactory: () -> XmlPullParser = { Xml.newPullParser() }

    fun parse(bytes: ByteArray, preferredLocale: Locale = Locale.getDefault()): List<LrcLine> {
        if (bytes.isEmpty() || bytes.size > MAX_TTML_BYTES) return emptyList()
        val parsed = runCatching {
            ByteArrayInputStream(bytes).use { stream ->
                parseStream(stream, preferredLocale)
            }
        }.getOrNull()
        if (parsed != null) return parsed
        return runCatching {
            val decoded = SafeCharsetDecoder.decode(bytes).removePrefix("\uFEFF")
            if (decoded.isEmpty()) {
                emptyList()
            } else {
                StringReader(decoded).use { reader ->
                    parseReader(reader, preferredLocale)
                }
            }
        }.getOrNull().orEmpty()
    }

    fun parse(text: String, preferredLocale: Locale = Locale.getDefault()): List<LrcLine> {
        val cleaned = text.removePrefix("\uFEFF")
        if (cleaned.isEmpty() || cleaned.length > MAX_TTML_BYTES) return emptyList()
        if (cleaned.isBlank()) return emptyList()
        if (utf8ByteLengthExceeds(cleaned, MAX_TTML_BYTES)) return emptyList()
        return runCatching {
            StringReader(cleaned).use { reader ->
                parseReader(reader, preferredLocale)
            }
        }.getOrNull().orEmpty()
    }

    fun looksLikeTtml(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val length = minOf(bytes.size, LOOKAHEAD_BYTES)
        val prefix = if (length == bytes.size) bytes else bytes.copyOfRange(0, length)
        if (looksLikeTtml(SafeCharsetDecoder.decode(prefix))) return true
        return looksLikeTtmlWithTrimmedBomPrefix(prefix)
    }

    private fun looksLikeTtmlWithTrimmedBomPrefix(prefix: ByteArray): Boolean {
        val first = prefix[0].toInt() and 0xFF
        val second = if (prefix.size > 1) prefix[1].toInt() and 0xFF else -1
        val third = if (prefix.size > 2) prefix[2].toInt() and 0xFF else -1
        val hasUtf8Bom = first == 0xEF && second == 0xBB && third == 0xBF
        val hasUtf16Bom = (first == 0xFF && second == 0xFE) ||
            (first == 0xFE && second == 0xFF)
        if (!hasUtf8Bom && !hasUtf16Bom) return false
        val maxTrim = if (hasUtf16Bom) 2 else 3
        for (trimCount in 1..maxTrim) {
            val end = prefix.size - trimCount
            if (end <= 0) break
            val candidate = prefix.copyOfRange(0, end)
            if (looksLikeTtml(SafeCharsetDecoder.decode(candidate))) return true
        }
        return false
    }

    fun looksLikeTtml(text: String): Boolean {
        val content = text.dropWhile { it == '\uFEFF' || it.isWhitespace() }
        return content.startsWith("<?xml", ignoreCase = true) ||
            content.startsWith("<!--") ||
            TTML_OPENING_TAG.containsMatchIn(content)
    }

    fun parseTtmlTimeMs(raw: String): Long? = parseTtmlTimeMsInternal(raw)

    private fun newPullParser(): XmlPullParser {
        val parser = parserFactory()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        // KXmlParser defaults FEATURE_PROCESS_DOCDECL to false and may throw if explicitly set.
        try {
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        } catch (_: Throwable) {
        }
        return parser
    }

    private fun parseStream(stream: InputStream, preferredLocale: Locale): List<LrcLine>? {
        val parser = newPullParser()
        parser.setInput(stream, null)
        return parseEvents(parser, preferredLocale)
    }

    private fun parseReader(reader: Reader, preferredLocale: Locale): List<LrcLine>? {
        val parser = newPullParser()
        parser.setInput(reader)
        return parseEvents(parser, preferredLocale)
    }

    private fun parseEvents(parser: XmlPullParser, preferredLocale: Locale): List<LrcLine>? {
        val state = StreamingParseState()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.DOCDECL -> return emptyList()
                XmlPullParser.START_TAG -> {
                    if (!state.onStartTag(parser)) return emptyList()
                }
                XmlPullParser.END_TAG -> state.onEndTag(parser)
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> {
                    val text = parser.text
                    if (!text.isNullOrEmpty()) state.onText(text)
                }
                XmlPullParser.ENTITY_REF -> {
                    val resolved = parser.text ?: return null
                    state.onText(resolved)
                }
            }
            event = parser.nextToken()
        }
        if (!state.sawRoot) return emptyList()
        return state.finish(preferredLocale)
    }

    private class StreamingParseState {
        var sawRoot = false
            private set

        private val translations = mutableListOf<LocalizedMap>()
        private val transliterations = mutableListOf<LocalizedMap>()
        private val starts = LongArray(MAX_XML_DEPTH + 1)
        private val ends = arrayOfNulls<Long>(MAX_XML_DEPTH + 1)
        private val parsedLines = mutableListOf<ParsedLine>()

        private var activeMetadata: MetadataKind? = null
        private var metadataDepth = -1
        private var entryLang: String? = null
        private var entryDepth = -1
        private var entryTexts: LinkedHashMap<String, String>? = null
        private var textKey: String? = null
        private var textDepth = -1
        private var textBuffer: StringBuilder? = null

        private var activeLine: LineAccumulator? = null
        private var inlineRole: InlineRole? = null
        private var inlineRoleDepth = -1
        private var inlineRoleLang = ""
        private var inlineRoleBuffer: StringBuilder? = null

        fun onStartTag(parser: XmlPullParser): Boolean {
            val depth = parser.depth
            if (depth > MAX_XML_DEPTH) return false
            val localName = localNameLower(parser)
            val parent = starts[depth - 1]
            starts[depth] = parent
            ends[depth] = ends[depth - 1]
            if (localName == "body" || localName == "div") {
                val raw = getAttribute(parser, "begin")
                val start = if (raw == null) parent else absoluteTime(raw, parent)
                if (start == null) {
                    // An empty interval suppresses this section and leaves its siblings intact.
                    ends[depth] = 0L
                } else {
                    starts[depth] = start
                    val end = getAttribute(parser, "end")?.let { absoluteTime(it, parent) ?: 0L }
                    val durationEnd = getAttribute(parser, "dur")?.let {
                        absoluteTime(it, start) ?: 0L
                    }
                    ends[depth] = earlier(ends[depth], earlier(end, durationEnd))
                }
            }
            if (!sawRoot) {
                if (localName != "tt") return false
                sawRoot = true
                return true
            }

            val line = activeLine
            if (line != null) {
                if (localName == "br") {
                    val target = inlineRoleBuffer ?: line.primary
                    if (target.isNotEmpty() && !target.last().isWhitespace()) target.append(' ')
                    return true
                }
                if (inlineRole == null) {
                    val role = when (inlineRoleAttr(parser)) {
                        "x-translation" -> InlineRole.TRANSLATION
                        "x-roman" -> InlineRole.ROMAN
                        else -> null
                    }
                    if (role != null) {
                        inlineRole = role
                        inlineRoleDepth = depth
                        inlineRoleLang = getAttribute(parser, "lang", XML_NAMESPACE)
                            ?.trim()
                            .orEmpty()
                        inlineRoleBuffer = StringBuilder()
                    }
                }
                return true
            }

            val metadata = activeMetadata
            if (metadata != null) {
                handleMetadataStart(parser, localName, depth, metadata)
                return true
            }

            when (localName) {
                "translations" -> {
                    activeMetadata = MetadataKind.TRANSLATIONS
                    metadataDepth = depth
                }
                "transliterations" -> {
                    activeMetadata = MetadataKind.TRANSLITERATIONS
                    metadataDepth = depth
                }
                "p" -> startLine(parser, depth)
            }
            return true
        }

        private fun handleMetadataStart(
            parser: XmlPullParser,
            localName: String,
            depth: Int,
            metadata: MetadataKind
        ) {
            if (entryTexts == null) {
                val expectedEntry = when (metadata) {
                    MetadataKind.TRANSLATIONS -> "translation"
                    MetadataKind.TRANSLITERATIONS -> "transliteration"
                }
                if (localName == expectedEntry) {
                    entryLang = getAttribute(parser, "lang", XML_NAMESPACE)?.trim().orEmpty()
                    entryDepth = depth
                    entryTexts = LinkedHashMap()
                }
                return
            }
            if (textBuffer == null && localName == "text") {
                val key = getAttribute(parser, "for")?.trim().orEmpty()
                if (key.isNotEmpty()) {
                    textKey = key
                    textDepth = depth
                    textBuffer = StringBuilder()
                }
            }
        }

        private fun startLine(parser: XmlPullParser, depth: Int) {
            val beginRaw = getAttribute(parser, "begin") ?: return
            val parent = starts[depth]
            val begin = absoluteTime(beginRaw, parent) ?: return
            // A bad line end still leaves a usable start and sometimes a duration.
            val lineEnd = getAttribute(parser, "end")?.let { absoluteTime(it, parent) }
                ?.takeIf { it >= begin }
            val durationEnd = getAttribute(parser, "dur")?.let { absoluteTime(it, begin) }
            val end = earlier(ends[depth], earlier(lineEnd, durationEnd))
            if (end != null && end <= begin) return
            val key = lyricKey(parser)
            activeLine = LineAccumulator(depth = depth, beginMs = begin, endMs = end, key = key)
        }

        fun onText(text: String) {
            val activeInlineBuffer = inlineRoleBuffer
            if (activeInlineBuffer != null) {
                activeInlineBuffer.append(text)
                return
            }
            val line = activeLine
            if (line != null) {
                line.primary.append(text)
                return
            }
            textBuffer?.append(text)
        }

        fun onEndTag(parser: XmlPullParser) {
            val depth = parser.depth
            val line = activeLine
            if (line != null) {
                if (inlineRole != null && depth == inlineRoleDepth) {
                    val value = normalizeLyricText(inlineRoleBuffer?.toString().orEmpty())
                    if (value.isNotEmpty()) {
                        when (inlineRole) {
                            InlineRole.TRANSLATION -> {
                                line.inlineTranslations.add(InlineText(inlineRoleLang, value))
                            }
                            InlineRole.ROMAN -> line.inlineTransliterations.add(value)
                            null -> Unit
                        }
                    }
                    inlineRole = null
                    inlineRoleDepth = -1
                    inlineRoleLang = ""
                    inlineRoleBuffer = null
                }
                if (depth == line.depth) {
                    val primary = normalizeLyricText(line.primary.toString())
                    if (primary.isNotEmpty()) {
                        parsedLines.add(
                            ParsedLine(
                                beginMs = line.beginMs,
                                endMs = line.endMs,
                                key = line.key,
                                primary = primary,
                                inlineTranslations = line.inlineTranslations,
                                inlineTransliterations = line.inlineTransliterations
                            )
                        )
                    }
                    activeLine = null
                }
                return
            }

            if (textBuffer != null && depth == textDepth) {
                val key = textKey
                val texts = entryTexts
                val value = normalizeLyricText(textBuffer?.toString().orEmpty())
                if (!key.isNullOrEmpty() && texts != null && value.isNotEmpty()) {
                    texts[key] = value
                }
                textKey = null
                textDepth = -1
                textBuffer = null
                return
            }

            if (entryTexts != null && depth == entryDepth) {
                val texts = entryTexts
                if (texts != null && texts.isNotEmpty()) {
                    val target = when (activeMetadata) {
                        MetadataKind.TRANSLATIONS -> translations
                        MetadataKind.TRANSLITERATIONS -> transliterations
                        null -> null
                    }
                    target?.add(LocalizedMap(entryLang.orEmpty(), texts))
                }
                entryLang = null
                entryDepth = -1
                entryTexts = null
                return
            }

            if (activeMetadata != null && depth == metadataDepth) {
                activeMetadata = null
                metadataDepth = -1
            }
        }

        fun finish(preferredLocale: Locale): List<LrcLine> {
            val selectedTranslations = selectTranslation(translations, preferredLocale)
            val selectedTransliterations = selectTransliteration(transliterations)
            return parsedLines.map { line ->
                val metadataTranslation = line.key?.let { selectedTranslations?.get(it) }
                val metadataTransliteration = line.key?.let { selectedTransliterations?.get(it) }
                val rawSecondary = metadataTranslation
                    ?: selectInlineTranslation(line.inlineTranslations, preferredLocale)
                val secondary = rawSecondary?.takeIf { it.isNotBlank() && it != line.primary }
                val rawTransliteration = metadataTransliteration
                    ?: joinInline(line.inlineTransliterations)
                val transliteration = rawTransliteration
                    ?.takeIf { it.isNotBlank() && it != line.primary }
                LrcLine(
                    startTimeMs = line.beginMs,
                    primaryText = line.primary,
                    secondaryText = secondary,
                    transliterationText = transliteration,
                    endTimeMs = line.endMs
                )
            }.sortedBy { it.startTimeMs }
        }
    }

    private fun utf8ByteLengthExceeds(text: String, maxBytes: Int): Boolean {
        var bytes = 0
        var index = 0
        while (index < text.length) {
            val ch = text[index]
            when {
                ch.code <= 0x7F -> bytes += 1
                ch.code <= 0x7FF -> bytes += 2
                Character.isHighSurrogate(ch) &&
                    index + 1 < text.length &&
                    Character.isLowSurrogate(text[index + 1]) -> {
                    bytes += 4
                    index += 1
                }
                else -> bytes += 3
            }
            if (bytes > maxBytes) return true
            index += 1
        }
        return false
    }

    private fun lyricKey(parser: XmlPullParser): String? {
        val itunesKey = getAttribute(parser, "key", ITUNES_NAMESPACE)?.trim()
        if (!itunesKey.isNullOrEmpty()) return itunesKey
        val xmlId = getAttribute(parser, "id", XML_NAMESPACE)?.trim()
        return xmlId?.takeIf { it.isNotEmpty() }
    }

    private fun earlier(a: Long?, b: Long?): Long? = when {
        a == null -> b
        b == null -> a
        else -> minOf(a, b)
    }

    private fun absoluteTime(raw: String, baseMs: Long): Long? {
        val offset = parseTtmlTimeMsInternal(raw) ?: return null
        return if (baseMs <= Long.MAX_VALUE - offset) baseMs + offset else null
    }

    private fun selectTranslation(
        maps: List<LocalizedMap>,
        preferredLocale: Locale
    ): Map<String, String>? {
        if (maps.isEmpty()) return null
        val preferredTag = normalizeLanguage(preferredLocale.toLanguageTag())
        if (preferredTag.isNotEmpty() && preferredTag != "und") {
            val exactMatch = maps.firstOrNull {
                normalizeLanguage(it.language) == preferredTag
            }
            if (exactMatch != null) return exactMatch.texts
        }
        val language = preferredLocale.language.lowercase(Locale.ROOT)
        if (language.isNotEmpty() && language != "und") {
            val targetScript = preferredScript(preferredLocale)
            if (targetScript != null) {
                val scriptMatch = maps.firstOrNull {
                    val tag = normalizeLanguage(it.language)
                    isSameLanguage(tag, language) && scriptOf(tag) == targetScript
                }
                if (scriptMatch != null) return scriptMatch.texts
            }
            val neutralMatch = maps.firstOrNull {
                val tag = normalizeLanguage(it.language)
                isSameLanguage(tag, language) && scriptOf(tag) == null
            }
            if (neutralMatch != null) return neutralMatch.texts
            val languageMatch = maps.firstOrNull {
                isSameLanguage(normalizeLanguage(it.language), language)
            }
            if (languageMatch != null) return languageMatch.texts
        }
        return maps.first().texts
    }

    private fun selectInlineTranslation(
        entries: List<InlineText>,
        preferredLocale: Locale
    ): String? {
        val nonBlank = entries.filter { it.text.isNotBlank() }
        if (nonBlank.isEmpty()) return null
        if (nonBlank.none { it.language.isNotEmpty() }) {
            return nonBlank.joinToString("\n") { it.text }
        }
        val grouped = LinkedHashMap<String, MutableList<String>>()
        for (entry in nonBlank) {
            grouped.getOrPut(entry.language) { mutableListOf() }.add(entry.text)
        }
        val maps = grouped.map { (lang, texts) ->
            LocalizedMap(lang, mapOf("inline" to texts.joinToString("\n")))
        }
        return selectTranslation(maps, preferredLocale)?.get("inline")
    }

    private fun joinInline(values: List<String>): String? {
        val nonBlank = values.filter { it.isNotBlank() }
        if (nonBlank.isEmpty()) return null
        return nonBlank.joinToString("\n")
    }

    private fun isSameLanguage(normalizedTag: String, language: String): Boolean =
        normalizedTag == language || normalizedTag.startsWith("$language-")

    private fun preferredScript(locale: Locale): String? {
        val explicit = locale.script.lowercase(Locale.ROOT)
        if (explicit.isNotEmpty()) return explicit
        if (!locale.language.equals("zh", ignoreCase = true)) return null
        return when (locale.country.uppercase(Locale.ROOT)) {
            "TW", "HK", "MO" -> "hant"
            "CN", "SG", "MY" -> "hans"
            else -> null
        }
    }

    private fun scriptOf(normalizedTag: String): String? = when {
        normalizedTag.contains("-hans") || normalizedTag in HANS_REGIONS -> "hans"
        normalizedTag.contains("-hant") || normalizedTag in HANT_REGIONS -> "hant"
        else -> null
    }

    private fun selectTransliteration(maps: List<LocalizedMap>): Map<String, String>? {
        if (maps.isEmpty()) return null
        val latn = maps.firstOrNull {
            normalizeLanguage(it.language).contains(LATN_MARKER)
        }
        return (latn ?: maps.first()).texts
    }

    private fun normalizeLanguage(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace('_', '-')

    private fun inlineRoleAttr(parser: XmlPullParser): String? =
        getAttribute(parser, "role", TTM_NAMESPACE)?.trim()?.lowercase(Locale.ROOT)

    private fun normalizeLyricText(raw: String): String = WHITESPACE_RUN.replace(raw, " ").trim()

    private fun getAttribute(
        parser: XmlPullParser,
        localName: String,
        preferredNamespace: String? = null
    ): String? {
        if (preferredNamespace != null) {
            val namespaced = parser.getAttributeValue(preferredNamespace, localName)
            if (!namespaced.isNullOrEmpty()) return namespaced
        }
        var fallback: String? = null
        val count = parser.attributeCount
        for (index in 0 until count) {
            val name = parser.getAttributeName(index).substringAfter(':')
            if (!name.equals(localName, ignoreCase = true)) continue
            val value = parser.getAttributeValue(index)
            if (value.isNullOrEmpty()) continue
            val namespace = parser.getAttributeNamespace(index)
            if (preferredNamespace != null && namespace == preferredNamespace) {
                return value
            }
            if (fallback == null) fallback = value
        }
        return fallback
    }

    private fun localNameLower(parser: XmlPullParser): String =
        parser.name.orEmpty().substringAfter(':').lowercase(Locale.ROOT)

    private enum class MetadataKind { TRANSLATIONS, TRANSLITERATIONS }

    private enum class InlineRole { TRANSLATION, ROMAN }

    private data class LocalizedMap(val language: String, val texts: Map<String, String>)

    private data class InlineText(val language: String, val text: String)

    private class LineAccumulator(
        val depth: Int,
        val beginMs: Long,
        val endMs: Long?,
        val key: String?,
        val primary: StringBuilder = StringBuilder(),
        val inlineTranslations: MutableList<InlineText> = mutableListOf(),
        val inlineTransliterations: MutableList<String> = mutableListOf()
    )

    private data class ParsedLine(
        val beginMs: Long,
        val endMs: Long?,
        val key: String?,
        val primary: String,
        val inlineTranslations: List<InlineText>,
        val inlineTransliterations: List<String>
    )
}

private val OFFSET_TIME = Regex("^(\\d+(?:[.,]\\d+)?)\\s*(ms|s|m|h)?$", RegexOption.IGNORE_CASE)
private val CLOCK_TWO_PART = Regex("^(\\d+):(\\d+(?:[.,]\\d+)?)$")
private val CLOCK_THREE_PART = Regex("^(\\d+):(\\d+):(\\d+(?:[.,]\\d+)?)$")

private fun parseTtmlTimeMsInternal(raw: String): Long? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.startsWith("-")) return null
    if (trimmed.contains(':')) {
        val threePart = CLOCK_THREE_PART.matchEntire(trimmed)
        if (threePart != null) {
            val hours = threePart.groupValues[1].toLongOrNull() ?: return null
            val minutes = threePart.groupValues[2].toLongOrNull() ?: return null
            if (minutes >= 60L) return null
            return combineClock(hours, minutes, threePart.groupValues[3])
        }
        val twoPart = CLOCK_TWO_PART.matchEntire(trimmed) ?: return null
        val minutes = twoPart.groupValues[1].toLongOrNull() ?: return null
        return combineClock(0L, minutes, twoPart.groupValues[2])
    }
    val match = OFFSET_TIME.matchEntire(trimmed) ?: return null
    val parts = splitDecimal(match.groupValues[1]) ?: return null
    val whole = parts.first
    val fractionMs = parts.second
    return when (match.groupValues[2].lowercase(Locale.ROOT)) {
        "ms" -> whole
        "m" -> safeMilliseconds(whole, 60_000L, fractionMs * 60L)
        "h" -> safeMilliseconds(whole, 3_600_000L, fractionMs * 3_600L)
        else -> safeMilliseconds(whole, 1_000L, fractionMs)
    }
}

private fun combineClock(hours: Long, minutes: Long, secondsRaw: String): Long? {
    val parts = splitDecimal(secondsRaw) ?: return null
    val seconds = parts.first
    val fractionMs = parts.second
    if (seconds >= 60L) return null
    val hoursMs = safeMilliseconds(hours, 3_600_000L, 0L) ?: return null
    val minutesMs = safeMilliseconds(minutes, 60_000L, 0L) ?: return null
    val secondsMs = safeMilliseconds(seconds, 1_000L, fractionMs) ?: return null
    if (hoursMs > Long.MAX_VALUE - minutesMs) return null
    val total = hoursMs + minutesMs
    if (total > Long.MAX_VALUE - secondsMs) return null
    return total + secondsMs
}

private fun splitDecimal(raw: String): Pair<Long, Long>? {
    val separatorIndex = raw.indexOfFirst { it == '.' || it == ',' }
    val wholePart = if (separatorIndex < 0) raw else raw.substring(0, separatorIndex)
    val fractionPart = if (separatorIndex < 0) "" else raw.substring(separatorIndex + 1)
    if (wholePart.isEmpty() || wholePart.any { it !in '0'..'9' }) return null
    if (separatorIndex >= 0 &&
        (fractionPart.isEmpty() || fractionPart.any { it !in '0'..'9' })
    ) {
        return null
    }
    val whole = wholePart.toLongOrNull() ?: return null
    val fractionMs = if (fractionPart.isEmpty()) {
        0L
    } else {
        fractionPart.take(3).padEnd(3, '0').toLongOrNull() ?: return null
    }
    return whole to fractionMs
}

private fun safeMilliseconds(whole: Long, unitMs: Long, extraMs: Long): Long? {
    if (whole < 0L || extraMs < 0L) return null
    if (whole > Long.MAX_VALUE / unitMs) return null
    val base = whole * unitMs
    if (extraMs > Long.MAX_VALUE - base) return null
    return base + extraMs
}
