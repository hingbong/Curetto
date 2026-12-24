package app.curetto.player.feature.library.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class FastIndexBarTest {
    @Test
    fun returnsSectionsUnchangedWhenSlotsCoverEverySection() {
        val sections = listOf("A", "B", "C")

        assertSame(sections, thinnedSections(sections, 3))
        assertSame(sections, thinnedSections(sections, 10))
        assertEquals(emptyList<String>(), thinnedSections(emptyList(), 5))
    }

    @Test
    fun keepsFirstLastAndScriptBoundariesWhileThinningMiddleSlots() {
        val sections = listOf("A", "B", "ア", "カ", "한", "漢", "#")

        val thinned = thinnedSections(sections, 6)

        assertEquals(listOf("A", "·", "ア", "한", "漢", "#"), thinned)
    }

    @Test
    fun neverRepeatsASectionWhenAnchorsAndBoundariesCompeteForSlots() {
        // 22 Latin labels plus the kana/kanji/hash tail in 28 slots used to print あ twice,
        // because the anchor fill could pick a section the boundary pass had already placed.
        val sections = ('A'..'V').map { it.toString() } +
            listOf("あ", "か", "た", "は", "ま", "や", "ら", "わ") +
            listOf("漢", "#")

        val thinned = thinnedSections(sections, 28)

        val shown = thinned.filter { it != "·" }
        assertEquals(shown.distinct(), shown)
        assertEquals(shown.sortedBy { sections.indexOf(it) }, shown)
    }
}
