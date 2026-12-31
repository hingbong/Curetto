package app.curetto.player.core.playback

/**
 * Pure validity rules for a single playback session.
 *
 * A session counts as a valid play when the listener spent at least 30 seconds listening, or,
 * for tracks shorter than 30 seconds, when at least 80% of the track was actually listened to.
 */
object PlayValidity {
    const val MIN_LISTENED_MS: Long = 30_000L
    const val SHORT_TRACK_MAX_DURATION_MS: Long = 29_999L
    const val SHORT_TRACK_RATIO: Float = 0.8f

    internal fun thresholdMs(trackDurationMs: Long): Long =
        if (trackDurationMs in 1L..SHORT_TRACK_MAX_DURATION_MS) {
            (trackDurationMs * SHORT_TRACK_RATIO).toLong().coerceAtLeast(1L)
        } else {
            MIN_LISTENED_MS
        }

    fun isValidPlayback(listenedMs: Long, trackDurationMs: Long): Boolean =
        listenedMs >= thresholdMs(trackDurationMs)
}
