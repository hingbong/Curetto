package app.curetto.player.core.stats

import app.curetto.player.core.model.StatsPeriod
import java.time.DateTimeException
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
    private const val WEEK_MS = 7L * MILLIS_PER_DAY

    internal fun firstExpiredMs(startedAtMs: Long): Long? =
        if (startedAtMs >= Long.MAX_VALUE - WEEK_MS) null else startedAtMs + WEEK_MS + 1L

    fun rangeFor(
        period: StatsPeriod,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): StatsPeriodRange = when (period) {
        StatsPeriod.Last7Days -> StatsPeriodRange(
            startMs = saturatedAdd(nowMs, -WEEK_MS),
            endMs = saturatedAdd(nowMs, 1L)
        )
        StatsPeriod.ThisMonth -> {
            val monthStart = try {
                currentLocalDate(nowMs, zoneId).withDayOfMonth(1)
            } catch (_: DateTimeException) {
                return StatsPeriodRange(Long.MIN_VALUE, Long.MAX_VALUE)
            }
            val startMs = safeStartOfDayEpochMilli(monthStart, zoneId, Long.MIN_VALUE)
            val endMs = try {
                safeStartOfDayEpochMilli(monthStart.plusMonths(1), zoneId, Long.MAX_VALUE)
            } catch (_: DateTimeException) {
                Long.MAX_VALUE
            }
            StatsPeriodRange(startMs = startMs, endMs = maxOf(startMs, endMs))
        }
        StatsPeriod.ThisYear -> {
            val yearStart = try {
                LocalDate.of(currentLocalDate(nowMs, zoneId).year, 1, 1)
            } catch (_: DateTimeException) {
                return StatsPeriodRange(Long.MIN_VALUE, Long.MAX_VALUE)
            }
            val startMs = safeStartOfDayEpochMilli(yearStart, zoneId, Long.MIN_VALUE)
            val endMs = try {
                safeStartOfDayEpochMilli(yearStart.plusYears(1), zoneId, Long.MAX_VALUE)
            } catch (_: DateTimeException) {
                Long.MAX_VALUE
            }
            StatsPeriodRange(startMs = startMs, endMs = maxOf(startMs, endMs))
        }
        StatsPeriod.AllTime -> StatsPeriodRange(
            startMs = Long.MIN_VALUE,
            endMs = Long.MAX_VALUE
        )
        is StatsPeriod.Custom -> StatsPeriodRange(
            startMs = period.startMs,
            endMs = maxOf(period.startMs, saturatedAdd(period.endMs, 1L))
        )
    }

    private fun currentLocalDate(nowMs: Long, zoneId: ZoneId): LocalDate =
        Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()

    private fun safeStartOfDayEpochMilli(date: LocalDate, zoneId: ZoneId, fallback: Long): Long =
        try {
            date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        } catch (_: ArithmeticException) {
            fallback
        } catch (_: DateTimeException) {
            fallback
        }

    private fun saturatedAdd(value: Long, delta: Long): Long {
        val result = value + delta
        if (delta > 0L && result < value) return Long.MAX_VALUE
        if (delta < 0L && result > value) return Long.MIN_VALUE
        return result
    }
}
