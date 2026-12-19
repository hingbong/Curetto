package app.curetto.player

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import app.curetto.player.navigation.CurettoNavRoot
import app.curetto.player.playback.EXTRA_OPEN_NOW_PLAYING
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    private val openNowPlayingEvents = MutableStateFlow(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumeOpenNowPlayingIntent(intent)

        setContent {
            CurettoNavRoot(openNowPlayingEvents = openNowPlayingEvents)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenNowPlayingIntent(intent)
    }

    private fun consumeOpenNowPlayingIntent(intent: Intent?) {
        if (intent == null) return
        if (!intent.getBooleanExtra(EXTRA_OPEN_NOW_PLAYING, false)) return
        // Consume the extra so a configuration change replaying this Intent does not re-trigger it.
        intent.removeExtra(EXTRA_OPEN_NOW_PLAYING)
        openNowPlayingEvents.value = openNowPlayingEvents.value + 1L
    }
}
