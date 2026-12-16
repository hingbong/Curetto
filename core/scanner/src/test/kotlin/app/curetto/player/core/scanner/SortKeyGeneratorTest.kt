package app.curetto.player.core.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SortKeyGeneratorTest {
    @Test
    fun embeddedTitleSortIsNormalized() {
        assertEquals(
            "yoru ni kakeru",
            SortKeyGenerator.generate("夜に駆ける", "  Yoru ni Kakeru  ")
        )
    }

    @Test
    fun storedTitleSortKeyWinsOverEmbeddedTag() {
        assertEquals(
            "ナミダジャナイ",
            SortKeyGenerator.generate("涙×", "Embedded Sort", "ナミダジャナイ")
        )
    }

    @Test
    fun kanjiTitleWithoutExplicitKeyStaysNullForBridge() {
        assertNull(SortKeyGenerator.generate("夜に駆ける", null))
        assertNull(SortKeyGenerator.generate("夜に駆ける", "   "))
        assertTrue(SortKeyGenerator.containsKanji("夜に駆ける"))
    }

    @Test
    fun hiraganaOnlyTitleConvertsToFullWidthKatakana() {
        assertEquals("アイウエオ", SortKeyGenerator.generate("あいうえお", null))
        assertEquals("カタカナ", SortKeyGenerator.generate("かたかな", null))
        assertEquals("ガ", SortKeyGenerator.generate("が", null))
    }

    @Test
    fun latinTitlesNormalizeCaseWhitespaceAndAccents() {
        assertEquals("hello world", SortKeyGenerator.generate("  Hello   WORLD ", null))
        assertEquals("cafe", SortKeyGenerator.generate("café", null))
        assertEquals("abc123", SortKeyGenerator.generate("ＡＢＣ１２３", null))
        assertEquals("hello world", SortKeyGenerator.fallbackSortKey("  Hello   WORLD "))
        assertEquals("cafe", SortKeyGenerator.fallbackSortKey("café"))
        assertEquals("abc123", SortKeyGenerator.fallbackSortKey("ＡＢＣ１２３"))
        assertEquals("", SortKeyGenerator.normalize(""))
    }

    @Test
    fun artistSortKeyUsesTheSamePriorityChain() {
        assertEquals(
            "yoasobi",
            SortKeyGenerator.generateArtist("YOASOBI", "  YOASOBI  ")
        )
        assertEquals(
            "アイミョン",
            SortKeyGenerator.generateArtist("あいみょん", null, null)
        )
        assertNull(SortKeyGenerator.generateArtist("米津玄師", null))
        assertEquals(
            "ミヅキ",
            SortKeyGenerator.generateArtist("米津玄師", null, "ミヅキ")
        )
    }

    @Test
    fun categoriesSortLatinThenKanaThenKanjiThenSymbols() {
        assertTrue(SortKeyGenerator.compareSortKeys("apple", "banana") < 0)
        assertTrue(SortKeyGenerator.compareSortKeys("banana", "あいう") < 0)
        assertTrue(SortKeyGenerator.compareSortKeys("あいう", null) < 0)
        assertTrue(SortKeyGenerator.compareSortKeys(null, "123") < 0)
        assertEquals(0, SortKeyGenerator.compareSortKeys(null, ""))
    }

    @Test
    fun effectiveSortKeyKeepsStoredKeyAndHonorsPinyinToggle() {
        assertEquals(
            "bridge-key",
            SortKeyGenerator.effectiveSortKey("bridge-key", "夜に駆ける", true)
        )
        assertNull(SortKeyGenerator.effectiveSortKey(null, "夜に駆ける", false))
    }

    @Test
    fun effectiveSortKeyReturnsNullForBlankTitle() {
        assertNull(SortKeyGenerator.effectiveSortKey(null, "   ", true))
    }
}
