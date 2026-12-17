package app.curetto.player.core.scanner

import android.icu.text.Collator
import android.icu.text.Transliterator
import app.curetto.player.core.model.JapaneseSortText
import app.curetto.player.core.model.TrackSummary
import java.util.Locale

/**
 * Builds a case-folded sort key. The resolution order mirrors the 2nd-phase blueprint:
 * an AI/manual key from `track_sort_keys`, then the embedded TITLESORT/ARTISTSORT (TSOT/TSOP)
 * tag, then local character normalization. Titles containing kanji without either source keep
 * `sortKey = null` (marked `needsSortKey`) so Curetto Bridge can fill them in later.
 *
 * Final list comparisons use the Japanese ICU collator at PRIMARY strength, so voiced and
 * semi-voiced kana compare with their base row (ガ -> カ, バ/パ -> ハ).
 */
object SortKeyGenerator {
    private val collator: ThreadLocal<Collator> = ThreadLocal.withInitial {
        Collator.getInstance(Locale.JAPANESE).apply {
            strength = Collator.PRIMARY
        }
    }
    private val fallbackCollator: ThreadLocal<java.text.Collator> = ThreadLocal.withInitial {
        java.text.Collator.getInstance(Locale.JAPANESE).apply {
            strength = java.text.Collator.PRIMARY
        }
    }
    private val hanLatinTransliterator: ThreadLocal<Transliterator?> = ThreadLocal.withInitial {
        runCatching { Transliterator.getInstance(HAN_LATIN_RULE) }.getOrNull()
    }

    fun generate(title: String, titleSort: String?, storedTitleSortKey: String? = null): String? {
        JapaneseSortText.normalizeKey(storedTitleSortKey)?.let { return it }
        JapaneseSortText.normalizeKey(titleSort)?.let { return it }
        return JapaneseSortText.localSortKey(title)
    }

    fun generateArtist(
        artist: String,
        artistSort: String?,
        storedArtistSortKey: String? = null
    ): String? {
        JapaneseSortText.normalizeKey(storedArtistSortKey)?.let { return it }
        JapaneseSortText.normalizeKey(artistSort)?.let { return it }
        return JapaneseSortText.localSortKey(artist)
    }

    fun fallbackSortKey(title: String): String = JapaneseSortText.normalizeLatin(title)

    fun normalize(value: String): String = JapaneseSortText.normalizeLatin(value)

    fun localSortKey(title: String): String? = JapaneseSortText.localSortKey(title)

    fun containsKanji(text: String): Boolean = JapaneseSortText.containsKanji(text)

    /**
     * Returns the presentation sort key for a track. An explicit stored/bridge key always wins;
     * otherwise an optional pinyin fallback transliterates Han characters for display ordering
     * without ever writing back to Room.
     */
    fun effectiveSortKey(trackSortKey: String?, title: String, pinyinFallback: Boolean): String? {
        if (trackSortKey != null) return trackSortKey
        if (!pinyinFallback) return null
        val transliterated = runCatching {
            hanLatinTransliterator.get()?.transliterate(title)
        }.getOrNull()
        return transliterated
            ?.let { JapaneseSortText.normalizeLatin(it) }
            ?.takeIf { it.isNotBlank() }
    }

    fun compareSortKeys(left: String?, right: String?): Int {
        val leftCategory = JapaneseSortText.sortCategory(left)
        val rightCategory = JapaneseSortText.sortCategory(right)
        if (leftCategory != rightCategory) return leftCategory.compareTo(rightCategory)
        if (left.isNullOrBlank() || right.isNullOrBlank()) return 0
        return compareText(left, right)
    }

    fun compareLabels(
        leftText: String,
        leftSortKey: String?,
        rightText: String,
        rightSortKey: String?
    ): Int {
        val byKey = compareSortKeys(leftSortKey, rightSortKey)
        if (byKey != 0) return byKey
        val byText = compareText(leftText, rightText)
        return if (byText != 0) byText else leftText.compareTo(rightText)
    }

    fun compareTracks(left: TrackSummary, right: TrackSummary): Int {
        val byTitle = compareTrackTitles(left, right)
        return if (byTitle != 0) byTitle else left.fileId.compareTo(right.fileId)
    }

    /** Compares two tracks by sort key and title without the [TrackSummary.fileId] tie-breaker. */
    fun compareTrackTitles(left: TrackSummary, right: TrackSummary): Int {
        val byKey = compareSortKeys(left.sortKey, right.sortKey)
        if (byKey != 0) return byKey
        return compareText(left.title, right.title)
    }

    private fun compareText(left: String, right: String): Int = try {
        collator.get().compare(left, right)
    } catch (e: RuntimeException) {
        fallbackCollator.get().compare(left, right)
    } catch (e: LinkageError) {
        fallbackCollator.get().compare(left, right)
    }

    private const val HAN_LATIN_RULE = "Han-Latin; Latin-ASCII"
}
