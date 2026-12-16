package app.curetto.player.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JapaneseSortTextTest {
    @Test
    fun detectsKanjiAndConvertsHiraganaToKatakana() {
        assertTrue(JapaneseSortText.containsKanji("夜に駆ける"))
        assertFalse(JapaneseSortText.containsKanji("あいうえお"))
        assertEquals("アイウエオ", JapaneseSortText.hiraganaToKatakana("あいうえお"))
        assertEquals("ガ", JapaneseSortText.hiraganaToKatakana("が"))
        assertNull(JapaneseSortText.localSortKey("夜に駆ける"))
        assertEquals("アイウ", JapaneseSortText.localSortKey("あいう"))
    }

    @Test
    fun mapsSortKeysToExpectedSectionsAndCategories() {
        assertEquals("A", JapaneseSortText.sectionKey("apple"))
        assertEquals("あ", JapaneseSortText.sectionKey("アリス"))
        assertEquals("か", JapaneseSortText.sectionKey("ガール"))
        assertEquals("は", JapaneseSortText.sectionKey("バラード"))
        assertEquals("は", JapaneseSortText.sectionKey("パンダ"))
        assertEquals(JapaneseSortText.SECTION_KANJI, JapaneseSortText.sectionKey(null))
        assertEquals(JapaneseSortText.SECTION_KANJI, JapaneseSortText.sectionKey("漢字"))
        assertEquals(JapaneseSortText.SECTION_OTHER, JapaneseSortText.sectionKey("123"))
        assertTrue(
            JapaneseSortText.sortCategory("apple") < JapaneseSortText.sortCategory("あいう")
        )
        assertTrue(
            JapaneseSortText.sortCategory("あいう") < JapaneseSortText.sortCategory(null)
        )
        assertTrue(
            JapaneseSortText.sortCategory(null) < JapaneseSortText.sortCategory("123")
        )
    }

    @Test
    fun hangulGroupsAfterKanaAndBeforeKanjiFallback() {
        assertFalse(JapaneseSortText.containsKanji("사랑"))
        assertNotNull(JapaneseSortText.localSortKey("사랑"))
        assertEquals(JapaneseSortText.SECTION_HANGUL, JapaneseSortText.sectionKey("사랑"))
        assertTrue(
            JapaneseSortText.sortCategory("あいう") <
                JapaneseSortText.sortCategory("사랑")
        )
        assertTrue(
            JapaneseSortText.sortCategory("사랑") <
                JapaneseSortText.sortCategory(null)
        )
    }
}
