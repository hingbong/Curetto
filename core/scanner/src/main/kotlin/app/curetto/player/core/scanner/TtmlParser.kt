package app.curetto.player.core.scanner

import app.curetto.player.core.model.LrcLine
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Attr
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.ErrorHandler
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException

/**
 * Parses timed TTML lyrics, including iTunes metadata translations and transliterations.
 *
 * The parser is namespace tolerant: metadata and timing attributes are matched by local name so
 * files work with the iTunes TTML namespace, a custom prefix, or no prefix at all. Document order
 * is preserved for line text, word-timed spans are concatenated without adding spaces, and inline
 * `x-translation` / `x-roman` spans are used as fallback when head metadata has no entry for the
 * line key. Lines are returned sorted by start time; malformed input yields an empty list.
 */
object TtmlParser {
    const val MAX_TTML_BYTES: Int = 2 * 1024 * 1024

    private const val ITUNES_NAMESPACE = "http://music.apple.com/lyric-ttml-internal"
    private const val TTM_NAMESPACE = "http://www.w3.org/ns/ttml#metadata"
    private const val XML_NAMESPACE = "http://www.w3.org/XML/1998/namespace"
    private const val LOOKAHEAD_BYTES = 512
    private const val LATN_MARKER = "-latn"
    private val WHITESPACE_RUN = Regex("\\s+")

    private val ERROR_HANDLER = object : ErrorHandler {
        override fun warning(exception: SAXParseException) = Unit

        override fun error(exception: SAXParseException) = throw exception

        override fun fatalError(exception: SAXParseException) = throw exception
    }

    fun parse(bytes: ByteArray): List<LrcLine> {
        if (bytes.isEmpty() || bytes.size > MAX_TTML_BYTES) return emptyList()
        val document = parseDocument(bytes)
        return document?.let { extractLines(it) }.orEmpty()
    }

    private fun parseDocument(bytes: ByteArray): Document? {
        val parsed = runCatching {
            newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        }.getOrNull()
        if (parsed != null) return parsed
        return runCatching {
            val decoded = SafeCharsetDecoder.decode(bytes).removePrefix("\uFEFF")
            if (decoded.isEmpty()) {
                null
            } else {
                newDocumentBuilder().parse(InputSource(StringReader(decoded)))
            }
        }.getOrNull()
    }

    fun parse(text: String): List<LrcLine> {
        val cleaned = text.removePrefix("\uFEFF")
        if (cleaned.isEmpty() || cleaned.length > MAX_TTML_BYTES) return emptyList()
        if (cleaned.isBlank()) return emptyList()
        if (cleaned.toByteArray(Charsets.UTF_8).size > MAX_TTML_BYTES) return emptyList()
        val document = runCatching {
            newDocumentBuilder().parse(InputSource(StringReader(cleaned)))
        }.getOrNull()
        return document?.let { extractLines(it) }.orEmpty()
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
            content.startsWith("<tt", ignoreCase = true)
    }

    fun parseTtmlTimeMs(raw: String): Long? = parseTtmlTimeMsInternal(raw)

    private fun newDocumentBuilder(): DocumentBuilder {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        runCatching {
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        runCatching {
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        }
        runCatching {
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        runCatching {
            factory.setFeature("http://apache.org/xml/features/xinclude", false)
        }
        runCatching {
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        }
        runCatching { factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "") }
        runCatching { factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "") }
        val builder = factory.newDocumentBuilder()
        builder.setErrorHandler(ERROR_HANDLER)
        return builder
    }

    private fun extractLines(document: Document): List<LrcLine> {
        val root = document.documentElement ?: return emptyList()
        if (localNameLower(root) != "tt") return emptyList()
        val translations = selectTranslation(
            collectLocalizedMaps(root, "translations", "translation")
        )
        val transliterations = selectTransliteration(
            collectLocalizedMaps(root, "transliterations", "transliteration")
        )
        val lines = mutableListOf<LrcLine>()
        for (element in collectLineElements(root)) {
            val beginRaw = getAttribute(element, "begin") ?: continue
            val begin = parseTtmlTimeMsInternal(beginRaw) ?: continue
            val end = resolveEndTime(element, begin)
            val primaryBuilder = StringBuilder()
            val inlineTranslations = mutableListOf<String>()
            val inlineTransliterations = mutableListOf<String>()
            appendNodeText(element, primaryBuilder, inlineTranslations, inlineTransliterations)
            val primary = normalizeLyricText(primaryBuilder.toString())
            if (primary.isEmpty()) continue
            val key = lyricKey(element)
            val metadataTranslation = key?.let { translations?.get(it) }
            val metadataTransliteration = key?.let { transliterations?.get(it) }
            val rawSecondary = metadataTranslation ?: joinInline(inlineTranslations)
            val secondary = rawSecondary?.takeIf { it.isNotBlank() && it != primary }
            val rawTransliteration = metadataTransliteration
                ?: joinInline(inlineTransliterations)
            val transliteration = rawTransliteration
                ?.takeIf { it.isNotBlank() && it != primary }
            lines.add(
                LrcLine(
                    startTimeMs = begin,
                    primaryText = primary,
                    secondaryText = secondary,
                    transliterationText = transliteration,
                    endTimeMs = end
                )
            )
        }
        return lines.sortedBy { it.startTimeMs }
    }

    private fun lyricKey(element: Element): String? {
        val itunesKey = getAttribute(element, "key", ITUNES_NAMESPACE)?.trim()
        if (!itunesKey.isNullOrEmpty()) return itunesKey
        val xmlId = getAttribute(element, "id", XML_NAMESPACE)?.trim()
        return xmlId?.takeIf { it.isNotEmpty() }
    }

    private fun resolveEndTime(element: Element, beginMs: Long): Long? {
        val endRaw = getAttribute(element, "end")
        if (endRaw != null) {
            return parseTtmlTimeMsInternal(endRaw)
        }
        val durRaw = getAttribute(element, "dur") ?: return null
        val duration = parseTtmlTimeMsInternal(durRaw) ?: return null
        if (beginMs > Long.MAX_VALUE - duration) return null
        return beginMs + duration
    }

    private fun collectLineElements(root: Element): List<Element> {
        val lines = mutableListOf<Element>()
        val stack = ArrayDeque<Element>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val element = stack.removeLast()
            if (element !== root && localNameLower(element) == "p") {
                lines.add(element)
                continue
            }
            val children = element.childNodes
            for (index in children.length - 1 downTo 0) {
                val child = children.item(index)
                if (child.nodeType == Node.ELEMENT_NODE) {
                    stack.addLast(child as Element)
                }
            }
        }
        return lines
    }

    private fun collectDescendants(root: Element, tagName: String): List<Element> {
        val result = mutableListOf<Element>()
        val stack = ArrayDeque<Element>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val element = stack.removeLast()
            if (element !== root && localNameLower(element) == tagName) {
                result.add(element)
            }
            val children = element.childNodes
            for (index in children.length - 1 downTo 0) {
                val child = children.item(index)
                if (child.nodeType == Node.ELEMENT_NODE) {
                    stack.addLast(child as Element)
                }
            }
        }
        return result
    }

    private fun collectLocalizedMaps(
        root: Element,
        containerTag: String,
        entryTag: String
    ): List<LocalizedMap> {
        val result = mutableListOf<LocalizedMap>()
        for (container in collectDescendants(root, containerTag)) {
            for (entry in collectDescendants(container, entryTag)) {
                val language = getAttribute(entry, "lang", XML_NAMESPACE)?.trim().orEmpty()
                val texts = LinkedHashMap<String, String>()
                for (textElement in collectDescendants(entry, "text")) {
                    val key = getAttribute(textElement, "for")?.trim().orEmpty()
                    if (key.isEmpty()) continue
                    val value = normalizeLyricText(rawElementText(textElement))
                    if (value.isNotEmpty()) {
                        texts[key] = value
                    }
                }
                if (texts.isNotEmpty()) {
                    result.add(LocalizedMap(language, texts))
                }
            }
        }
        return result
    }

    private fun selectTranslation(maps: List<LocalizedMap>): Map<String, String>? {
        if (maps.isEmpty()) return null
        var bestRank = Int.MAX_VALUE
        var bestMap: LocalizedMap? = null
        for (map in maps) {
            val rank = chineseTranslationRank(normalizeLanguage(map.language))
            if (rank >= 0 && rank < bestRank) {
                bestRank = rank
                bestMap = map
            }
        }
        if (bestMap != null) return bestMap.texts
        val locale = Locale.getDefault()
        val language = locale.language.lowercase(Locale.ROOT)
        if (language.isNotEmpty() && language != "und") {
            val country = locale.country.lowercase(Locale.ROOT)
            val exactTag = if (country.isNotEmpty()) "$language-$country" else language
            val exactMatch = maps.firstOrNull { normalizeLanguage(it.language) == exactTag }
            if (exactMatch != null) return exactMatch.texts
            val languageMatch = maps.firstOrNull {
                val tag = normalizeLanguage(it.language)
                tag == language || tag.startsWith("$language-")
            }
            if (languageMatch != null) return languageMatch.texts
        }
        return maps.first().texts
    }

    private fun selectTransliteration(maps: List<LocalizedMap>): Map<String, String>? {
        if (maps.isEmpty()) return null
        val latn = maps.firstOrNull {
            normalizeLanguage(it.language).contains(LATN_MARKER)
        }
        return (latn ?: maps.first()).texts
    }

    private fun chineseTranslationRank(tag: String): Int = when {
        tag == "zh-cn" || tag.startsWith("zh-cn-") -> 0
        tag == "zh-hans" || tag.startsWith("zh-hans-") -> 1
        tag == "zh" || tag.startsWith("zh-") -> 2
        else -> -1
    }

    private fun normalizeLanguage(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace('_', '-')

    private fun appendNodeText(
        element: Element,
        primary: StringBuilder,
        inlineTranslations: MutableList<String>,
        inlineTransliterations: MutableList<String>
    ) {
        val children = element.childNodes
        for (index in 0 until children.length) {
            val node = children.item(index)
            when (node.nodeType) {
                Node.TEXT_NODE -> primary.append(node.nodeValue ?: "")
                Node.CDATA_SECTION_NODE -> primary.append(node.nodeValue ?: "")
                Node.ELEMENT_NODE -> {
                    val child = node as Element
                    when (inlineRole(child)) {
                        "x-translation" -> addInlineValue(child, inlineTranslations)
                        "x-roman" -> addInlineValue(child, inlineTransliterations)
                        else -> appendNodeText(
                            child,
                            primary,
                            inlineTranslations,
                            inlineTransliterations
                        )
                    }
                }
            }
        }
    }

    private fun inlineRole(element: Element): String? =
        getAttribute(element, "role", TTM_NAMESPACE)?.trim()?.lowercase(Locale.ROOT)

    private fun addInlineValue(element: Element, target: MutableList<String>) {
        val value = normalizeLyricText(rawElementText(element))
        if (value.isNotEmpty()) target.add(value)
    }

    private fun joinInline(values: List<String>): String? {
        val nonBlank = values.filter { it.isNotBlank() }
        if (nonBlank.isEmpty()) return null
        return nonBlank.joinToString("\n")
    }

    private fun rawElementText(element: Element): String = element.textContent ?: ""

    private fun normalizeLyricText(raw: String): String = WHITESPACE_RUN.replace(raw, " ").trim()

    private fun getAttribute(
        element: Element,
        localName: String,
        preferredNamespace: String? = null
    ): String? {
        if (preferredNamespace != null) {
            val namespaced = element.getAttributeNS(preferredNamespace, localName)
            if (namespaced.isNotEmpty()) return namespaced
        }
        val direct = element.getAttribute(localName)
        if (direct.isNotEmpty()) return direct
        val attributes = element.attributes ?: return null
        var fallback: String? = null
        for (index in 0 until attributes.length) {
            val attribute = attributes.item(index) as? Attr ?: continue
            val name = attribute.localName ?: attribute.name.substringAfter(':')
            if (!name.equals(localName, ignoreCase = true)) continue
            val value = attribute.value
            if (value.isEmpty()) continue
            if (preferredNamespace != null && attribute.namespaceURI == preferredNamespace) {
                return value
            }
            if (fallback == null) fallback = value
        }
        return fallback
    }

    private fun localNameLower(element: Element): String =
        (element.localName ?: element.tagName.substringAfter(':')).lowercase(Locale.ROOT)

    private data class LocalizedMap(val language: String, val texts: Map<String, String>)
}

private val OFFSET_TIME = Regex("^(\\d+(?:[.,]\\d+)?)\\s*(ms|s|m|h)?$", RegexOption.IGNORE_CASE)
private val CLOCK_TWO_PART = Regex("^(\\d+):(\\d+(?:[.,]\\d+)?)$")
private val CLOCK_THREE_PART = Regex("^(\\d+):(\\d+):(\\d+(?:[.,]\\d+)?)$")

internal fun parseTtmlTimeMs(raw: String): Long? = parseTtmlTimeMsInternal(raw)

internal fun looksLikeTtml(text: String): Boolean = TtmlParser.looksLikeTtml(text)

internal fun looksLikeTtml(bytes: ByteArray): Boolean = TtmlParser.looksLikeTtml(bytes)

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
