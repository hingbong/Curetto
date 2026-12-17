package app.curetto.player.feature.stats

import app.curetto.player.core.model.StatsPeriod
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class StatsPeriodsTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private val utc = ZoneId.of("UTC")

    @Test
    fun customPeriodCoversInclusiveLocalDayBoundaries() {
        val startDate = LocalDate.of(2026, 3, 10)
        val endDate = LocalDate.of(2026, 3, 12)

        val period = customPeriodFromPickerSelection(
            startUtcDateMillis = pickerDate(startDate),
            endUtcDateMillis = pickerDate(endDate),
            zoneId = shanghai
        )

        val expectedStart = startDate.atStartOfDay(shanghai).toInstant().toEpochMilli()
        val expectedEnd = endDate.plusDays(1)
            .atStartOfDay(shanghai)
            .toInstant()
            .toEpochMilli() - 1L
        assertEquals(expectedStart, period.startMs)
        assertEquals(expectedEnd, period.endMs)
        val startLocal = Instant.ofEpochMilli(period.startMs).atZone(shanghai)
        assertEquals(startDate, startLocal.toLocalDate())
        assertEquals(LocalTime.MIDNIGHT, startLocal.toLocalTime())
        val endLocal = Instant.ofEpochMilli(period.endMs).atZone(shanghai)
        assertEquals(endDate, endLocal.toLocalDate())
        assertEquals(LocalTime.of(23, 59, 59, 999_000_000), endLocal.toLocalTime())
    }

    @Test
    fun customPeriodSwapsReversedPickerDates() {
        val startDate = LocalDate.of(2026, 3, 10)
        val endDate = LocalDate.of(2026, 3, 12)

        val normal = customPeriodFromPickerSelection(
            pickerDate(startDate),
            pickerDate(endDate),
            shanghai
        )
        val reversed = customPeriodFromPickerSelection(
            pickerDate(endDate),
            pickerDate(startDate),
            shanghai
        )

        assertEquals(normal, reversed)
    }

    @Test
    fun singleDayCustomRangeShowsOneDate() {
        val startMs = Instant.parse("2026-03-10T00:00:00Z").toEpochMilli()
        val endMs = Instant.parse("2026-03-10T23:59:59.999Z").toEpochMilli()

        assertEquals(
            "2026.03.10",
            customRangeLabel(StatsPeriod.Custom(startMs, endMs), utc)
        )
    }

    @Test
    fun multiDayCustomRangeShowsBothDates() {
        val startMs = Instant.parse("2026-03-10T00:00:00Z").toEpochMilli()
        val endMs = Instant.parse("2026-03-12T23:59:59.999Z").toEpochMilli()

        assertEquals(
            "2026.03.10 - 2026.03.12",
            customRangeLabel(StatsPeriod.Custom(startMs, endMs), utc)
        )
    }

    @Test
    fun formatsHiResRatioAndSafelyHandlesInvalidBounds() {
        assertEquals("0%", formatHiResRatio(0f))
        assertEquals("100%", formatHiResRatio(1f))
        assertEquals("50%", formatHiResRatio(0.5f))
        assertEquals("0%", formatHiResRatio(Float.NaN))
        assertEquals("0%", formatHiResRatio(Float.POSITIVE_INFINITY))
        assertEquals("0%", formatHiResRatio(Float.NEGATIVE_INFINITY))
        assertEquals("0%", formatHiResRatio(-0.25f))
        assertEquals("100%", formatHiResRatio(1.25f))
    }

    private fun pickerDate(date: LocalDate): Long =
        date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}
