package app.curetto.player.feature.library.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FastScrollbarTest {
    @Test
    fun adjustsProgressByGridRow() {
        val grid = FastScrollMetrics(101, 30f, 80f, 0.25f, 0.1f, true, 3)
        assertEquals(FastScrollTarget(45, 0), fastScrollAdjustment(0.5f, grid, false))
        assertEquals(FastScrollTarget(100, 0), fastScrollAdjustment(2f, grid, false))
        assertEquals(FastScrollTarget(0, 0), fastScrollAdjustment(-1f, grid, false))
    }

    @Test
    fun rejectsInvalidProgressChanges() {
        val list = FastScrollMetrics(100, 90f, 80f, 0.5f, 0.1f, true)
        assertNull(fastScrollAdjustment(0.5f, list, false))
        assertNull(fastScrollAdjustment(Float.NaN, list, false))
        assertNull(fastScrollAdjustment(Float.POSITIVE_INFINITY, list, false))
        assertNull(fastScrollAdjustment(1f, list, true))
        assertNull(fastScrollAdjustment(1f, list.copy(canScroll = false), false))
        assertNull(fastScrollAdjustment(1f, list.copy(totalItems = 0), false))
    }

    @Test
    fun estimatesLeaveBothEndpointsReachable() {
        val estimates = listOf(
            listOf(Triple(0, 20, 100), Triple(1, 120, 100)),
            listOf(Triple(15, -40, 70), Triple(16, 30, 70))
        )
        for (rows in estimates) {
            val metrics = computeListScrollMetrics(
                totalItems = 20,
                visibleIndicesAndSizes = rows,
                viewportHeightPx = 500,
                itemSpacingPx = 0,
                canScrollBackward = true,
                canScrollForward = true
            )
            assertTrue(metrics.scrollFraction > 0f && metrics.scrollFraction < 1f)
            assertEquals(FastScrollTarget(0, 0), fastScrollAdjustment(0f, metrics, false))
            assertEquals(FastScrollTarget(19, 0), fastScrollAdjustment(1f, metrics, false))
        }
    }

    @Test
    fun listMetricsHandlesEmptyListAndInvalidViewport() {
        val empty = computeListScrollMetrics(
            totalItems = 0,
            visibleIndicesAndSizes = emptyList(),
            viewportHeightPx = 1000,
            itemSpacingPx = 0,
            canScrollBackward = false,
            canScrollForward = false
        )
        assertFalse(empty.canScroll)
        assertEquals(0, empty.totalItems)
        assertEquals(0f, empty.scrollFraction, 0.0001f)
        assertEquals(0f, empty.viewportFraction, 0.0001f)
        assertEquals(0f, empty.maxScrollUnits, 0.0001f)

        val badViewport = computeListScrollMetrics(
            totalItems = 20,
            visibleIndicesAndSizes = listOf(Triple(0, 0, 100)),
            viewportHeightPx = 0,
            itemSpacingPx = 0,
            canScrollBackward = false,
            canScrollForward = true
        )
        assertFalse(badViewport.canScroll)
        assertEquals(0f, badViewport.viewportFraction, 0.0001f)
    }

    @Test
    fun listMetricsMarksSinglePageAsNonScrollable() {
        val singlePage = computeListScrollMetrics(
            totalItems = 5,
            visibleIndicesAndSizes = (0 until 5).map { index -> Triple(index, index * 100, 100) },
            viewportHeightPx = 1000,
            itemSpacingPx = 0,
            canScrollBackward = false,
            canScrollForward = false
        )
        assertFalse(singlePage.canScroll)
        assertEquals(0f, singlePage.scrollFraction, 0.0001f)
        assertEquals(1f, singlePage.viewportFraction, 0.0001f)
        assertEquals(0f, singlePage.maxScrollUnits, 0.0001f)
    }

    @Test
    fun listMetricsComputesTopMidAndBottomFractions() {
        val top = computeListScrollMetrics(
            totalItems = 20,
            visibleIndicesAndSizes = (0 until 5).map { index -> Triple(index, index * 100, 100) },
            viewportHeightPx = 500,
            itemSpacingPx = 0,
            canScrollBackward = false,
            canScrollForward = true
        )
        assertTrue(top.canScroll)
        assertEquals(100f, top.avgStepPx, 0.0001f)
        assertEquals(15f, top.maxScrollUnits, 0.0001f)
        assertEquals(0.25f, top.viewportFraction, 0.0001f)
        assertEquals(0f, top.scrollFraction, 0.0001f)
        assertEquals(1, top.itemsPerRow)

        val mid = computeListScrollMetrics(
            totalItems = 20,
            visibleIndicesAndSizes = listOf(
                Triple(7, -50, 90),
                Triple(8, 50, 90),
                Triple(9, 150, 90),
                Triple(10, 250, 90),
                Triple(11, 350, 90)
            ),
            viewportHeightPx = 500,
            itemSpacingPx = 10,
            canScrollBackward = true,
            canScrollForward = true
        )
        assertTrue(mid.canScroll)
        assertEquals(100f, mid.avgStepPx, 0.0001f)
        assertEquals(15f, mid.maxScrollUnits, 0.0001f)
        assertEquals(0.5f, mid.scrollFraction, 0.0001f)

        val bottom = computeListScrollMetrics(
            totalItems = 20,
            visibleIndicesAndSizes = listOf(
                Triple(15, 0, 100),
                Triple(16, 100, 100),
                Triple(17, 200, 100),
                Triple(18, 300, 100),
                Triple(19, 400, 100)
            ),
            viewportHeightPx = 500,
            itemSpacingPx = 0,
            canScrollBackward = true,
            canScrollForward = false
        )
        assertTrue(bottom.canScroll)
        assertEquals(1f, bottom.scrollFraction, 0.0001f)
    }

    @Test
    fun listMetricsPinsBottomToOneEvenWhenEstimatedMaxUnitsIsSmall() {
        val bottom = computeListScrollMetrics(
            totalItems = 5,
            visibleIndicesAndSizes = listOf(Triple(2, 0, 200), Triple(3, 200, 200)),
            viewportHeightPx = 1200,
            itemSpacingPx = 0,
            canScrollBackward = true,
            canScrollForward = false
        )
        assertTrue(bottom.canScroll)
        assertEquals(0f, bottom.maxScrollUnits, 0.0001f)
        assertEquals(1f, bottom.scrollFraction, 0.0001f)
    }

    @Test
    fun gridMetricsComputesMultiColumnRowsWithPartialLastRow() {
        val mid = computeGridScrollMetrics(
            totalItems = 10,
            visibleRowsAndSizes = listOf(
                Triple(1, 0, 200),
                Triple(2, 212, 200)
            ),
            columns = 3,
            viewportHeightPx = 424,
            rowSpacingPx = 12,
            canScrollBackward = true,
            canScrollForward = true
        )
        assertTrue(mid.canScroll)
        assertEquals(3, mid.itemsPerRow)
        assertEquals(212f, mid.avgStepPx, 0.0001f)
        assertEquals(2f, mid.maxScrollUnits, 0.0001f)
        assertEquals(0.5f, mid.viewportFraction, 0.0001f)
        assertEquals(0.5f, mid.scrollFraction, 0.0001f)
    }

    @Test
    fun gridMetricsHandlesSinglePageAndClamping() {
        val singlePage = computeGridScrollMetrics(
            totalItems = 4,
            visibleRowsAndSizes = listOf(Triple(0, 0, 200), Triple(1, 212, 200)),
            columns = 3,
            viewportHeightPx = 800,
            rowSpacingPx = 12,
            canScrollBackward = false,
            canScrollForward = false
        )
        assertFalse(singlePage.canScroll)
        assertEquals(1f, singlePage.viewportFraction, 0.0001f)

        val clampedBottom = computeGridScrollMetrics(
            totalItems = 10,
            visibleRowsAndSizes = listOf(Triple(3, -100, 200)),
            columns = 3,
            viewportHeightPx = 424,
            rowSpacingPx = 12,
            canScrollBackward = true,
            canScrollForward = false
        )
        assertEquals(1f, clampedBottom.scrollFraction, 0.0001f)
    }

    @Test
    fun scrollTargetHandlesEdgesMidFractionMultiColumnAndClamping() {
        val listMetrics = FastScrollMetrics(
            totalItems = 20,
            maxScrollUnits = 15f,
            avgStepPx = 100f,
            scrollFraction = 0f,
            viewportFraction = 0.25f,
            canScroll = true,
            itemsPerRow = 1
        )
        assertEquals(FastScrollTarget(0, 0), computeScrollTarget(0f, listMetrics))
        assertEquals(FastScrollTarget(0, 0), computeScrollTarget(-0.5f, listMetrics))
        assertEquals(FastScrollTarget(7, 50), computeScrollTarget(0.5f, listMetrics))
        assertEquals(FastScrollTarget(19, 0), computeScrollTarget(0.995f, listMetrics))
        assertEquals(FastScrollTarget(19, 0), computeScrollTarget(1f, listMetrics))
        assertEquals(FastScrollTarget(19, 0), computeScrollTarget(1.8f, listMetrics))
        assertEquals(FastScrollTarget(0, 0), computeScrollTarget(Float.NaN, listMetrics))

        val gridMetrics = FastScrollMetrics(
            totalItems = 10,
            maxScrollUnits = 2f,
            avgStepPx = 212f,
            scrollFraction = 0f,
            viewportFraction = 0.5f,
            canScroll = true,
            itemsPerRow = 3
        )
        assertEquals(FastScrollTarget(0, 106), computeScrollTarget(0.25f, gridMetrics))
        assertEquals(FastScrollTarget(3, 0), computeScrollTarget(0.5f, gridMetrics))
        assertEquals(FastScrollTarget(9, 0), computeScrollTarget(1f, gridMetrics))
    }

    @Test
    fun scrollTargetHandlesEmptyMetricsSafely() {
        val empty = FastScrollMetrics(
            totalItems = 0,
            maxScrollUnits = 0f,
            avgStepPx = 0f,
            scrollFraction = 0f,
            viewportFraction = 0f,
            canScroll = false
        )
        assertEquals(FastScrollTarget(0, 0), computeScrollTarget(0.5f, empty))
        assertEquals(FastScrollTarget(0, 0), computeScrollTarget(1f, empty))
    }

    @Test
    fun inferGridColumnCountRecoversTrueColumnsOnPartialLastRow() {
        assertEquals(2, inferGridColumnCount(listOf(Triple(4, 2, 0)), maxVisibleRowSize = 1))
        assertEquals(3, inferGridColumnCount(listOf(Triple(9, 3, 0)), maxVisibleRowSize = 1))
        assertEquals(
            4,
            inferGridColumnCount(listOf(Triple(8, 2, 0), Triple(9, 2, 1)), maxVisibleRowSize = 2)
        )
        assertEquals(
            3,
            inferGridColumnCount(
                listOf(Triple(0, 0, 0), Triple(1, 0, 1), Triple(2, 0, 2)),
                maxVisibleRowSize = 3
            )
        )
        assertEquals(1, inferGridColumnCount(emptyList(), maxVisibleRowSize = 0))
    }
}
