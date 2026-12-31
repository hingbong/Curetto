package app.curetto.player.feature.stats

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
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
private val MONTH_DATE_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy.MM", Locale.ROOT)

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
    return StatsPeriod.Custom(startMs, nextDayStartMs - 1L, selectionZone = zoneId)
}

private fun utcDateOf(utcMillis: Long): LocalDate =
    Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate()

/** String resource id for a fixed stats period; [StatsPeriod.Custom] uses the picker label. */
@StringRes
internal fun periodLabelRes(period: StatsPeriod): Int = when (period) {
    StatsPeriod.Last7Days -> R.string.period_last_7_days
    StatsPeriod.ThisMonth -> R.string.period_this_month
    StatsPeriod.ThisYear -> R.string.period_this_year
    StatsPeriod.AllTime -> R.string.period_all_time
    is StatsPeriod.Custom -> R.string.period_custom
}

/** Human-readable label used on the stats screen and the share poster. */
@Composable
internal fun periodLabel(period: StatsPeriod, zoneId: ZoneId = ZoneId.systemDefault()): String =
    when (period) {
        is StatsPeriod.Custom -> customRangeLabel(period, zoneId)
        else -> stringResource(periodLabelRes(period))
    }

internal fun customRangeLabel(
    period: StatsPeriod.Custom,
    zoneId: ZoneId = ZoneId.systemDefault()
): String {
    val zone = period.selectionZone ?: zoneId
    val start = Instant.ofEpochMilli(period.startMs)
        .atZone(zone)
        .toLocalDate()
        .format(RANGE_DATE_FORMAT)
    val end = Instant.ofEpochMilli(period.endMs)
        .atZone(zone)
        .toLocalDate()
        .format(RANGE_DATE_FORMAT)
    return if (start == end) start else "$start - $end"
}

/**
 * Compact calendar date stamp shown beside the period badge on the share poster, if applicable.
 */
internal fun posterDateRangeLabel(
    period: StatsPeriod,
    generatedAtMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault()
): String? {
    val endDate = Instant.ofEpochMilli(generatedAtMs).atZone(zoneId).toLocalDate()
    return when (period) {
        StatsPeriod.Last7Days -> {
            val startDate = endDate.minusDays(7)
            "${startDate.format(RANGE_DATE_FORMAT)} - ${endDate.format(RANGE_DATE_FORMAT)}"
        }
        StatsPeriod.ThisMonth -> endDate.format(MONTH_DATE_FORMAT)
        StatsPeriod.ThisYear -> endDate.year.toString()
        StatsPeriod.AllTime,
        is StatsPeriod.Custom -> null
    }
}

/** Formats a 0..1 ratio as an integer percentage, guarding against NaN/infinite input. */
internal fun formatHiResRatio(ratio: Float): String {
    val safe = if (ratio.isFinite()) ratio.coerceIn(0f, 1f) else 0f
    return "${(safe * 100f).roundToInt()}%"
}
