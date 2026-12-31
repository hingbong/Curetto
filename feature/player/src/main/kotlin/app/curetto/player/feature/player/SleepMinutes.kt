package app.curetto.player.feature.player

internal const val MAX_SLEEP_MINUTES = 720
internal const val MAX_SLEEP_INPUT_LENGTH = 16

internal fun parseSleepMinutes(input: String): Int? {
    val digits = input.trim()
    if (digits.length !in 1..MAX_SLEEP_INPUT_LENGTH || !digits.all { it.isDigit() }) return null
    return digits.toIntOrNull()?.takeIf { it in 1..MAX_SLEEP_MINUTES }
}
