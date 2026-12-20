package app.curetto.player.core.datastore

import org.junit.Assert.assertEquals
import org.junit.Test

class SavedQueueCodecTest {
    @Test
    fun emptyListRoundTripsToEmptyString() {
        val encoded = encodeQueueFileIds(emptyList())
        assertEquals("", encoded)
        assertEquals(emptyList<Long>(), decodeQueueFileIds(encoded))
    }

    @Test
    fun nullDecodesToEmptyList() {
        assertEquals(emptyList<Long>(), decodeQueueFileIds(null))
    }

    @Test
    fun singleTrackRoundTrips() {
        val fileIds = listOf(42L)
        assertEquals("42", encodeQueueFileIds(fileIds))
        assertEquals(fileIds, decodeQueueFileIds("42"))
    }

    @Test
    fun multipleTracksRoundTrip() {
        val fileIds = listOf(1L, 23L, 456L)
        val encoded = encodeQueueFileIds(fileIds)
        assertEquals("1,23,456", encoded)
        assertEquals(fileIds, decodeQueueFileIds(encoded))
    }

    @Test
    fun blankAndInvalidTokensAreFiltered() {
        assertEquals(listOf(1L, 2L, 4L), decodeQueueFileIds(" 1, ,abc, 2 ,,3.5,4"))
    }

    @Test
    fun leadingAndTrailingCommasAreIgnored() {
        assertEquals(listOf(7L, 8L), decodeQueueFileIds(",7,,8,"))
    }
}
