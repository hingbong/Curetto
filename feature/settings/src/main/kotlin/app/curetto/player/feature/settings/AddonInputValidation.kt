package app.curetto.player.feature.settings

import java.util.Locale

/** Returns whether [input] parses as an integer within the inclusive range [min]..[max]. */
internal fun validateIntInRange(input: String, min: Int, max: Int): Boolean {
    if (min > max) return false
    val parsed = input.trim().toIntOrNull() ?: return false
    return parsed in min..max
}

/** Returns whether [input] contains at least one non-whitespace character. */
internal fun validateNonEmpty(input: String): Boolean = input.isNotBlank()

/** Filters free-form text down to an optionally signed whole number. */
internal fun filterNumericInput(value: String, allowNegative: Boolean): String {
    val trimmed = value.trim()
    val negative = allowNegative && trimmed.startsWith("-")
    val digits = trimmed.filter { char -> char.isDigit() }
    return if (negative) "-$digits" else digits
}

/** Returns whether [pattern] is a non-blank, compilable regular expression. */
internal fun isValidRegex(pattern: String): Boolean {
    if (pattern.isBlank()) return false
    return runCatching { Regex(pattern) }.isSuccess
}

/** Formats [remainingMs] as `MM:SS`, clamping negative values to zero. */
internal fun formatCountdown(remainingMs: Long): String {
    val totalSeconds = (remainingMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
}

/**
 * Interpolates the remaining countdown on the host clock from a server snapshot paired with
 * the server's elapsed-realtime clock reading, clamping at zero.
 */
internal fun interpolatedRemainingMs(
    countdownRemainingMs: Long?,
    serverElapsedRealtimeMs: Long?,
    nowElapsedRealtimeMs: Long
): Long? {
    if (countdownRemainingMs == null || serverElapsedRealtimeMs == null) return null
    val elapsedDelta = nowElapsedRealtimeMs - serverElapsedRealtimeMs
    return (countdownRemainingMs - elapsedDelta).coerceAtLeast(0L)
}
