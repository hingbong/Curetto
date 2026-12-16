package app.curetto.player.core.stats

import app.curetto.player.core.model.StatsPeriod
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Half-open epoch-millisecond range `[startMs, endMs)` used for play-event queries. */
data class StatsPeriodRange(val startMs: Long, val endMs: Long)

/**
 * Maps a [StatsPeriod] to a local-calendar-aligned query range. Calendar boundaries use
 * [zoneId] so "this month" and "this year" start at local midnight, including across DST
 * transitions.
 */
object StatsPeriodRangeCalculator {
    private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L

    fun rangeFor(
        period: StatsPeriod,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): StatsPeriodRange = when (period) {
        StatsPeriod.Last7Days -> StatsPeriodRange(
            startMs = saturatedAdd(nowMs, -7L * MILLIS_PER_DAY),
            endMs = saturatedAdd(nowMs, 1L)
        )
        StatsPeriod.ThisMonth -> {
            val monthStart = currentLocalDate(nowMs, zoneId).withDayOfMonth(1)
            StatsPeriodRange(
                startMs = monthStart.atStartOfDay(zoneId).toInstant().toEpochMilli(),
                endMs = monthStart.plusMonths(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
            )
        }
        StatsPeriod.ThisYear -> {
            val yearStart = LocalDate.of(currentLocalDate(nowMs, zoneId).year, 1, 1)
            StatsPeriodRange(
                startMs = yearStart.atStartOfDay(zoneId).toInstant().toEpochMilli(),
                endMs = yearStart.plusYears(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
            )
        }
        StatsPeriod.AllTime -> StatsPeriodRange(
            startMs = Long.MIN_VALUE,
            endMs = Long.MAX_VALUE
        )
        is StatsPeriod.Custom -> StatsPeriodRange(
            startMs = period.startMs,
            endMs = saturatedAdd(period.endMs, 1L)
        )
    }

    private fun currentLocalDate(nowMs: Long, zoneId: ZoneId): LocalDate =
        Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()

    private fun saturatedAdd(value: Long, delta: Long): Long {
        val result = value + delta
        if (delta > 0L && result < value) return Long.MAX_VALUE
        if (delta < 0L && result > value) return Long.MIN_VALUE
        return result
    }
}
