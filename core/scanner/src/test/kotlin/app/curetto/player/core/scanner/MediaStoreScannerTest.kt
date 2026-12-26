package app.curetto.player.core.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaStoreScannerTest {
    @Test
    fun keepsPlainTrackNumbersWithoutDisc() {
        assertEquals(3 to null, parseMediaStoreTrackAndDisc(rawTrack = 3, rawDisc = null))
    }

    @Test
    fun splitsDiscAndTrackFromEncodedTrackColumn() {
        assertEquals(3 to 1, parseMediaStoreTrackAndDisc(rawTrack = 1003, rawDisc = null))
        assertEquals(1 to 2, parseMediaStoreTrackAndDisc(rawTrack = 2001, rawDisc = null))
    }

    @Test
    fun prefersExplicitDiscNumberColumn() {
        assertEquals(1 to 3, parseMediaStoreTrackAndDisc(rawTrack = 2001, rawDisc = 3))
    }

    @Test
    fun returnsNullTrackWhenEncodedTrackHasNoRemainder() {
        assertEquals(null to 1, parseMediaStoreTrackAndDisc(rawTrack = 1000, rawDisc = null))
    }

    @Test
    fun ignoresNonPositiveColumns() {
        assertEquals(null to null, parseMediaStoreTrackAndDisc(rawTrack = 0, rawDisc = 0))
        assertEquals(null to 2, parseMediaStoreTrackAndDisc(rawTrack = null, rawDisc = 2))
        assertEquals(null to null, parseMediaStoreTrackAndDisc(rawTrack = null, rawDisc = null))
    }

    @Test
    fun keepsFusePendingLrcRowsWithoutDateExpires() {
        assertEquals(false, shouldSkipPendingLrc(isPending = true, dateExpiresSec = null))
    }

    @Test
    fun skipsMediaStoreApiPendingLrcRowsWithDateExpires() {
        assertEquals(true, shouldSkipPendingLrc(isPending = true, dateExpiresSec = 1_700_000_000L))
    }

    @Test
    fun keepsPublishedLrcRowsEvenWithDateExpires() {
        assertEquals(false, shouldSkipPendingLrc(isPending = false, dateExpiresSec = null))
        assertEquals(false, shouldSkipPendingLrc(isPending = false, dateExpiresSec = 1L))
    }

    @Test
    fun ranksExternalLyricsPriorityTiers() {
        assertEquals(3, externalLyricsPriority(isTtml = true, isPending = false))
        assertEquals(2, externalLyricsPriority(isTtml = false, isPending = false))
        assertEquals(1, externalLyricsPriority(isTtml = true, isPending = true))
        assertEquals(0, externalLyricsPriority(isTtml = false, isPending = true))
    }

    @Test
    fun ordersPublishedTtmlAbovePublishedLrcAbovePendingTtmlAbovePendingLrc() {
        val publishedTtml = externalLyricsPriority(isTtml = true, isPending = false)
        val publishedLrc = externalLyricsPriority(isTtml = false, isPending = false)
        val pendingTtml = externalLyricsPriority(isTtml = true, isPending = true)
        val pendingLrc = externalLyricsPriority(isTtml = false, isPending = true)

        assertTrue(publishedTtml > publishedLrc)
        assertTrue(publishedLrc > pendingTtml)
        assertTrue(pendingTtml > pendingLrc)
        assertEquals(
            listOf(3, 2, 1, 0),
            listOf(publishedTtml, publishedLrc, pendingTtml, pendingLrc)
        )
    }
}
