package app.curetto.player.feature.library.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FastIndexBarTest {
    @Test
    fun unthinnedRowsMapOneToOneOntoTheirOwnSection() {
        val sections = listOf("A", "B", "ア", "한", "漢", "#")

        val rows = indexRailRows(sections, sections.size)

        assertEquals(
            sections.mapIndexed { index, label -> IndexRailRow(label, index, label) },
            rows
        )
        assertEquals(emptyList<IndexRailRow>(), indexRailRows(emptyList(), 4))
        assertEquals(rows, indexRailRows(sections, sections.size + 10))
    }

    @Test
    fun keepsFirstLastAndScriptBoundariesWhileThinningMiddleSlots() {
        val sections = listOf("A", "B", "ア", "カ", "한", "漢", "#")

        val rows = indexRailRows(sections, 6)

        assertEquals(
            listOf("A", SKIPPED_LABEL, "ア", "한", "漢", "#"),
            rows.map { it.label }
        )
        // The skipped row is the only row belonging to the B/カ run, so it targets B: pressing it
        // jumps into that run instead of somewhere the neighbouring labels already cover.
        assertEquals(
            listOf(0, 1, 2, 4, 5, 6),
            rows.map { it.sectionIndex }
        )
    }

    @Test
    fun neverRepeatsASectionWhenAnchorsAndBoundariesCompeteForSlots() {
        // 22 Latin labels plus the kana/kanji/hash tail in 28 rows used to print あ twice,
        // because the anchor fill could pick a section the boundary pass had already placed.
        val sections = latinAndKanaSections()

        val rows = indexRailRows(sections, 28)

        assertEquals(
            listOf(
                "A", SKIPPED_LABEL, "C", SKIPPED_LABEL, "E", SKIPPED_LABEL,
                "G", SKIPPED_LABEL, "J", SKIPPED_LABEL, "L", SKIPPED_LABEL,
                "N", SKIPPED_LABEL, "Q", SKIPPED_LABEL, "S", SKIPPED_LABEL,
                "U", "あ", "か", SKIPPED_LABEL, "は", SKIPPED_LABEL,
                "や", SKIPPED_LABEL, "漢", "#"
            ),
            rows.map { it.label }
        )
        assertEquals(28, rows.size)
    }

    @Test
    fun keepsTheRequestedRowCountForDegenerateSlotValues() {
        val sections = latinAndKanaSections()

        assertEquals(listOf("A"), indexRailRows(sections, 1).map { it.label })
        assertEquals(listOf("A"), indexRailRows(sections, 0).map { it.label })
        assertEquals(listOf("A"), indexRailRows(sections, -3).map { it.label })
        assertEquals(1, indexRailRows(listOf("A"), 1).size)
        assertEquals(7, indexRailRows(sections, 7).size)
    }

    @Test
    fun everyRowScrollsToASectionInsideTheListInListOrder() {
        val sections = latinAndKanaSections()

        for (slots in 1 until sections.size) {
            val rows = indexRailRows(sections, slots)
            val targets = rows.map { it.sectionIndex }

            assertEquals("row count for $slots slots", slots, rows.size)
            assertTrue("target below 0 for $slots slots", targets.all { it >= 0 })
            assertTrue(
                "target past end for $slots slots",
                targets.all { it <= sections.lastIndex }
            )
            assertTrue(
                "targets not strictly ascending for $slots slots: $targets",
                targets.zipWithNext().all { (left, right) -> left < right }
            )
            rows.forEach { row ->
                // The bubble always names the section the press will jump to, so the rail can
                // never show one label while scrolling to another.
                assertEquals(sections[row.sectionIndex], row.bubbleLabel)
                if (row.label != SKIPPED_LABEL) assertEquals(row.label, sections[row.sectionIndex])
            }
        }
    }

    @Test
    fun skippedRowsTargetASectionThatHasNoRowOfItsOwn() {
        val sections = latinAndKanaSections()
        var sawSkippedRow = false

        for (slots in 1 until sections.size) {
            val rows = indexRailRows(sections, slots)
            val shownLabels = rows.map { it.label }.toSet()
            val skippedRows = rows.filter { it.label == SKIPPED_LABEL }
            sawSkippedRow = sawSkippedRow || skippedRows.isNotEmpty()
            skippedRows.forEach { row ->
                assertTrue(
                    "skipped row for $slots slots jumped to shown label ${row.bubbleLabel}",
                    row.bubbleLabel !in shownLabels
                )
            }
        }
        assertTrue("expected skipped rows", sawSkippedRow)
    }

    /** The 32-section shape that produced a duplicate あ on a 28-row rail. */
    private fun latinAndKanaSections(): List<String> = ('A'..'V').map { it.toString() } +
        listOf("あ", "か", "た", "は", "ま", "や", "ら", "わ") +
        listOf("漢", "#")
}
