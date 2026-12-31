package app.curetto.player.core.database

import app.curetto.player.core.model.JapaneseSortText
import java.text.Normalizer
import java.util.Locale

private val SEARCH_WHITESPACE_REGEX = Regex("[\\s\\u3000\\u00A0]+")

private val KATAKANA_TO_HALF_WIDTH = mapOf(
    'ガ' to "ｶﾞ",
    'ギ' to "ｷﾞ",
    'グ' to "ｸﾞ",
    'ゲ' to "ｹﾞ",
    'ゴ' to "ｺﾞ",
    'ザ' to "ｻﾞ",
    'ジ' to "ｼﾞ",
    'ズ' to "ｽﾞ",
    'ゼ' to "ｾﾞ",
    'ゾ' to "ｿﾞ",
    'ダ' to "ﾀﾞ",
    'ヂ' to "ﾁﾞ",
    'ヅ' to "ﾂﾞ",
    'デ' to "ﾃﾞ",
    'ド' to "ﾄﾞ",
    'バ' to "ﾊﾞ",
    'ビ' to "ﾋﾞ",
    'ブ' to "ﾌﾞ",
    'ベ' to "ﾍﾞ",
    'ボ' to "ﾎﾞ",
    'パ' to "ﾊﾟ",
    'ピ' to "ﾋﾟ",
    'プ' to "ﾌﾟ",
    'ペ' to "ﾍﾟ",
    'ポ' to "ﾎﾟ",
    'ヴ' to "ｳﾞ",
    'ヷ' to "ﾜﾞ",
    'ヸ' to "ｲﾞ",
    'ヹ' to "ｴﾞ",
    'ヺ' to "ｦﾞ",
    'ァ' to "ｧ",
    'ィ' to "ｨ",
    'ゥ' to "ｩ",
    'ェ' to "ｪ",
    'ォ' to "ｫ",
    'ャ' to "ｬ",
    'ュ' to "ｭ",
    'ョ' to "ｮ",
    'ッ' to "ｯ",
    'ア' to "ｱ",
    'イ' to "ｲ",
    'ウ' to "ｳ",
    'エ' to "ｴ",
    'オ' to "ｵ",
    'カ' to "ｶ",
    'キ' to "ｷ",
    'ク' to "ｸ",
    'ケ' to "ｹ",
    'コ' to "ｺ",
    'サ' to "ｻ",
    'シ' to "ｼ",
    'ス' to "ｽ",
    'セ' to "ｾ",
    'ソ' to "ｿ",
    'タ' to "ﾀ",
    'チ' to "ﾁ",
    'ツ' to "ﾂ",
    'テ' to "ﾃ",
    'ト' to "ﾄ",
    'ナ' to "ﾅ",
    'ニ' to "ﾆ",
    'ヌ' to "ﾇ",
    'ネ' to "ﾈ",
    'ノ' to "ﾉ",
    'ハ' to "ﾊ",
    'ヒ' to "ﾋ",
    'フ' to "ﾌ",
    'ヘ' to "ﾍ",
    'ホ' to "ﾎ",
    'マ' to "ﾏ",
    'ミ' to "ﾐ",
    'ム' to "ﾑ",
    'メ' to "ﾒ",
    'モ' to "ﾓ",
    'ヤ' to "ﾔ",
    'ユ' to "ﾕ",
    'ヨ' to "ﾖ",
    'ラ' to "ﾗ",
    'リ' to "ﾘ",
    'ル' to "ﾙ",
    'レ' to "ﾚ",
    'ロ' to "ﾛ",
    'ワ' to "ﾜ",
    'ヲ' to "ｦ",
    'ン' to "ﾝ",
    'ー' to "ｰ",
    '・' to "･",
    '「' to "｢",
    '」' to "｣",
    '。' to "｡",
    '、' to "､"
)

const val MAX_SHORT_TOKEN_GROUPS = 64
const val MAX_FTS_TOKEN_GROUPS = 64

data class ParsedTrackSearchQuery(
    val ftsMatchQuery: String,
    val shortTokenGroups: List<List<String>>
) {
    val isEmpty: Boolean
        get() = ftsMatchQuery.isEmpty() && shortTokenGroups.isEmpty()
}

fun parseTrackSearchQuery(rawQuery: String): ParsedTrackSearchQuery {
    val trimmed = rawQuery.trim()
    if (trimmed.isEmpty()) return ParsedTrackSearchQuery("", emptyList())
    val seen = HashSet<String>()
    val ftsGroups = ArrayList<String>()
    val shortTokenGroups = ArrayList<List<String>>()
    for (rawToken in trimmed.split(SEARCH_WHITESPACE_REGEX)) {
        if (rawToken.isBlank()) continue
        if (ftsGroups.size >= MAX_FTS_TOKEN_GROUPS &&
            shortTokenGroups.size >= MAX_SHORT_TOKEN_GROUPS
        ) {
            break
        }
        val nfkc = Normalizer.normalize(rawToken, Normalizer.Form.NFKC)
        val hiragana = JapaneseSortText.katakanaToHiragana(nfkc)
        if (!seen.add(hiragana.lowercase(Locale.ROOT))) continue
        val katakana = JapaneseSortText.hiraganaToKatakana(nfkc)
        val variants = buildTokenVariants(
            rawToken = rawToken,
            nfkc = nfkc,
            hiragana = hiragana,
            katakana = katakana
        )
        if (variants.all { it.codePointCount(0, it.length) >= 3 }) {
            if (ftsGroups.size < MAX_FTS_TOKEN_GROUPS) {
                val quotedVariants = variants.map { variant ->
                    "\"${variant.replace("\"", "\"\"")}\""
                }
                if (quotedVariants.size == 1) {
                    ftsGroups.add(quotedVariants[0])
                } else {
                    ftsGroups.add("(${quotedVariants.joinToString(separator = " OR ")})")
                }
            }
        } else if (shortTokenGroups.size < MAX_SHORT_TOKEN_GROUPS) {
            shortTokenGroups.add(
                expandUnicodeCaseVariants(variants).map(::escapeLikeQuery)
            )
        }
    }
    return ParsedTrackSearchQuery(
        ftsMatchQuery = ftsGroups.joinToString(separator = " AND "),
        shortTokenGroups = shortTokenGroups
    )
}

fun escapeLikeQuery(query: String): String = buildString(query.length) {
    for (char in query) {
        when (char) {
            '\\', '%', '_' -> {
                append('\\')
                append(char)
            }
            else -> append(char)
        }
    }
}

private fun buildTokenVariants(
    rawToken: String,
    nfkc: String,
    hiragana: String,
    katakana: String
): List<String> {
    val variants = LinkedHashSet<String>()
    variants.add(hiragana)
    variants.add(katakana)
    variants.add(katakanaToHalfWidth(katakana))
    if (nfkc.any { it.code in 0x21..0x7E }) {
        variants.add(toFullWidthAscii(nfkc))
        variants.add(toFullWidthAscii(nfkc.lowercase(Locale.ROOT)))
        variants.add(toFullWidthAscii(nfkc.uppercase(Locale.ROOT)))
    }
    variants.add(rawToken)
    return variants.toList()
}

private fun expandUnicodeCaseVariants(variants: List<String>): List<String> {
    val expanded = LinkedHashSet<String>()
    for (variant in variants) {
        expanded.add(variant)
        val cpCount = variant.codePointCount(0, variant.length)
        if (cpCount !in 1..2) continue
        val choicesPerCodePoint = ArrayList<IntArray>(cpCount)
        var hasNonAsciiCaseVariant = false
        var offset = 0
        while (offset < variant.length) {
            val cp = variant.codePointAt(offset)
            offset += Character.charCount(cp)
            if (cp > 0x7E && Character.isLetter(cp)) {
                val lower = Character.toLowerCase(cp)
                val upper = Character.toUpperCase(cp)
                if (lower != upper) {
                    hasNonAsciiCaseVariant = true
                    choicesPerCodePoint.add(intArrayOf(lower, upper))
                    continue
                }
            }
            choicesPerCodePoint.add(intArrayOf(cp))
        }
        if (!hasNonAsciiCaseVariant) continue
        var built = listOf("")
        for (choices in choicesPerCodePoint) {
            built = built.flatMap { prefix ->
                choices.map { codePoint ->
                    buildString(prefix.length + 2) {
                        append(prefix)
                        appendCodePoint(codePoint)
                    }
                }
            }
        }
        expanded.addAll(built)
    }
    return expanded.toList()
}

private fun katakanaToHalfWidth(text: String): String = buildString(text.length) {
    for (char in text) {
        val mapped = KATAKANA_TO_HALF_WIDTH[char]
        if (mapped != null) {
            append(mapped)
        } else {
            append(char)
        }
    }
}

private fun toFullWidthAscii(text: String): String = buildString(text.length) {
    for (char in text) {
        if (char.code in 0x21..0x7E) {
            append((char.code + 0xFEE0).toChar())
        } else {
            append(char)
        }
    }
}
