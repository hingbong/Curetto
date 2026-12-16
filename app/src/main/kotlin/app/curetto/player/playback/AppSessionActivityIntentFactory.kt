package app.curetto.player.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.curetto.player.MainActivity
import app.curetto.player.core.playback.SessionActivityIntentFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Extra consumed by [MainActivity] to open the Now Playing destination. */
const val EXTRA_OPEN_NOW_PLAYING = "app.curetto.player.extra.OPEN_NOW_PLAYING"

/**
 * Builds the explicit activity PendingIntent used by the media notification / dynamic island to
 * bring the app back to the Now Playing screen. MainActivity is launched `singleTop`, so a running
 * instance receives the extra through `onNewIntent`.
 */
class AppSessionActivityIntentFactory @Inject constructor(
    @ApplicationContext private val context: Context
) : SessionActivityIntentFactory {
    override fun createNowPlayingPendingIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_NOW_PLAYING, true)
        }
        return PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private companion object {
        const val REQUEST_CODE = 1001
    }
}
