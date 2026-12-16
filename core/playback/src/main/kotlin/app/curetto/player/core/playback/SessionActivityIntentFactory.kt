package app.curetto.player.core.playback

import android.app.PendingIntent

/** Builds the PendingIntent that opens the Now Playing screen from the media notification. */
interface SessionActivityIntentFactory {
    fun createNowPlayingPendingIntent(): PendingIntent
}
