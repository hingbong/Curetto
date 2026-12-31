package app.curetto.player.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SleepMinutesTest {
    @Test
    fun acceptsLimitsAndFullWidthDigits() {
        assertEquals(1, parseSleepMinutes("1"))
        assertEquals(87, parseSleepMinutes(" ８７ "))
        assertEquals(720, parseSleepMinutes("720"))
    }

    @Test
    fun rejectsZeroSignsFractionsAndOverflow() {
        listOf("", " ", "0", "-1", "+5", "1.5", "2 3", "721", "999999999999").forEach {
            assertNull(parseSleepMinutes(it))
        }
    }
}
