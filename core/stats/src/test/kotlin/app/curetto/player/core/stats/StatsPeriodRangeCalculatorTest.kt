package app.curetto.player.core.stats

import app.curetto.player.core.model.StatsPeriod
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class StatsPeriodRangeCalculatorTest {
    private val utc = ZoneId.of("UTC")

    private fun epochMs(instant: String): Long = Instant.parse(instant).toEpochMilli()

    @Test
    fun `last seven days is a rolling seven day window ending now inclusive`() {
        val now = epochMs("2026-03-15T10:30:00Z")
        val range = StatsPeriodRangeCalculator.rangeFor(StatsPeriod.Last7Days, now, utc)

        assertEquals(epochMs("2026-03-08T10:30:00Z"), range.startMs)
        assertEquals(now + 1L, range.endMs)
    }

    @Test
    fun `this month covers local month boundaries`() {
        val now = epochMs("2026-03-15T10:30:00Z")
        val range = StatsPeriodRangeCalculator.rangeFor(StatsPeriod.ThisMonth, now, utc)

        assertEquals(epochMs("2026-03-01T00:00:00Z"), range.startMs)
        assertEquals(epochMs("2026-04-01T00:00:00Z"), range.endMs)
    }

    @Test
    fun `this month uses the provided local zone`() {
        val now = epochMs("2026-02-28T20:00:00Z")
        val shanghai = ZoneId.of("Asia/Shanghai")
        val range = StatsPeriodRangeCalculator.rangeFor(StatsPeriod.ThisMonth, now, shanghai)

        assertEquals(epochMs("2026-02-28T16:00:00Z"), range.startMs)
        assertEquals(epochMs("2026-03-31T16:00:00Z"), range.endMs)
    }

    @Test
    fun `this year covers local year boundaries`() {
        val now = epochMs("2026-03-15T10:30:00Z")
        val range = StatsPeriodRangeCalculator.rangeFor(StatsPeriod.ThisYear, now, utc)

        assertEquals(epochMs("2026-01-01T00:00:00Z"), range.startMs)
        assertEquals(epochMs("2027-01-01T00:00:00Z"), range.endMs)
    }

    @Test
    fun `this year resolves the local year near the UTC boundary`() {
        val now = epochMs("2025-12-31T20:00:00Z")
        val shanghai = ZoneId.of("Asia/Shanghai")
        val range = StatsPeriodRangeCalculator.rangeFor(StatsPeriod.ThisYear, now, shanghai)

        assertEquals(epochMs("2025-12-31T16:00:00Z"), range.startMs)
        assertEquals(epochMs("2026-12-31T16:00:00Z"), range.endMs)
    }

    @Test
    fun `all time spans the full long range`() {
        val range = StatsPeriodRangeCalculator.rangeFor(StatsPeriod.AllTime, 0L, utc)

        assertEquals(Long.MIN_VALUE, range.startMs)
        assertEquals(Long.MAX_VALUE, range.endMs)
    }

    @Test
    fun `custom end is inclusive`() {
        val range = StatsPeriodRangeCalculator.rangeFor(StatsPeriod.Custom(1_000L, 2_000L), 0L, utc)

        assertEquals(1_000L, range.startMs)
        assertEquals(2_001L, range.endMs)
    }

    @Test
    fun `custom end at max value does not overflow`() {
        val range = StatsPeriodRangeCalculator.rangeFor(
            StatsPeriod.Custom(0L, Long.MAX_VALUE),
            0L,
            utc
        )

        assertEquals(0L, range.startMs)
        assertEquals(Long.MAX_VALUE, range.endMs)
    }
}
