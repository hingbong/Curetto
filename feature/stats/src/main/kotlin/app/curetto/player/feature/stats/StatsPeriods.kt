package app.curetto.player.feature.stats

import app.curetto.player.core.model.StatsPeriod
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val RANGE_DATE_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy.MM.dd", Locale.ROOT)

/**
 * Converts the UTC-midnight millis returned by Material3's date range picker into an inclusive
 * local-day range for [StatsPeriod.Custom]: start-of-day on the first selected date through
 * end-of-day on the last selected date (in the device time zone).
 */
internal fun customPeriodFromPickerSelection(
    startUtcDateMillis: Long,
    endUtcDateMillis: Long,
    zoneId: ZoneId = ZoneId.systemDefault()
): StatsPeriod.Custom {
    val firstUtc = minOf(startUtcDateMillis, endUtcDateMillis)
    val lastUtc = maxOf(startUtcDateMillis, endUtcDateMillis)
    val startDate = utcDateOf(firstUtc)
    val endDate = utcDateOf(lastUtc)
    val startMs = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
    val nextDayStartMs = endDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
    return StatsPeriod.Custom(startMs = startMs, endMs = nextDayStartMs - 1L)
}

private fun utcDateOf(utcMillis: Long): LocalDate =
    Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate()

/** Human-readable label used on the stats screen and the share poster. */
internal fun periodLabel(period: StatsPeriod, zoneId: ZoneId = ZoneId.systemDefault()): String =
    when (period) {
        StatsPeriod.Last7Days -> "近 7 天"
        StatsPeriod.ThisMonth -> "本月"
        StatsPeriod.ThisYear -> "今年"
        StatsPeriod.AllTime -> "全部"
        is StatsPeriod.Custom -> customRangeLabel(period, zoneId)
    }

internal fun customRangeLabel(
    period: StatsPeriod.Custom,
    zoneId: ZoneId = ZoneId.systemDefault()
): String {
    val start = Instant.ofEpochMilli(period.startMs)
        .atZone(zoneId)
        .toLocalDate()
        .format(RANGE_DATE_FORMAT)
    val end = Instant.ofEpochMilli(period.endMs)
        .atZone(zoneId)
        .toLocalDate()
        .format(RANGE_DATE_FORMAT)
    return if (start == end) start else "$start - $end"
}

/** Formats a 0..1 ratio as an integer percentage, guarding against NaN/infinite input. */
internal fun formatHiResRatio(ratio: Float): String {
    val safe = if (ratio.isFinite()) ratio.coerceIn(0f, 1f) else 0f
    return "${(safe * 100f).roundToInt()}%"
}
