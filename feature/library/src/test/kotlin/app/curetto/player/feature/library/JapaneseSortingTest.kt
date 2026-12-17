package app.curetto.player.feature.library

import org.junit.Assert.assertEquals
import org.junit.Test

class JapaneseSortingTest {
    @Test
    fun mapsLatinAndKanaSectionsIncludingVoicedMarks() {
        assertEquals("A", JapaneseSorting.sectionKey("apple"))
        assertEquals("Z", JapaneseSorting.sectionKey("zebra"))
        assertEquals("あ", JapaneseSorting.sectionKey("あいう"))
        assertEquals("あ", JapaneseSorting.sectionKey("アリス"))
        assertEquals("か", JapaneseSorting.sectionKey("カタカナ"))
        assertEquals("か", JapaneseSorting.sectionKey("ガール"))
        assertEquals("は", JapaneseSorting.sectionKey("バラード"))
        assertEquals("は", JapaneseSorting.sectionKey("パンダ"))
    }

    @Test
    fun mapsHangulKanjiAndOtherSections() {
        assertEquals("한", JapaneseSorting.sectionKey("사랑"))
        assertEquals("漢", JapaneseSorting.sectionKey("漢字"))
        assertEquals("漢", JapaneseSorting.sectionKey(null))
        assertEquals("#", JapaneseSorting.sectionKey("123"))
        assertEquals("#", JapaneseSorting.sectionKey("!"))
    }
}
