package app.curetto.player

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import app.curetto.addon.api.AddonContract
import app.curetto.player.navigation.CurettoNavRoot
import app.curetto.player.navigation.OpenAddonEvent
import app.curetto.player.playback.EXTRA_OPEN_NOW_PLAYING
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    private val openNowPlayingEvents = MutableStateFlow(0L)
    private val openAddonEvents = MutableStateFlow<OpenAddonEvent?>(null)
    private var openNowPlayingToken = 0L
    private var openAddonToken = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openNowPlayingToken = savedInstanceState?.getLong(KEY_OPEN_NOW_PLAYING_TOKEN, 0L) ?: 0L
        openAddonToken = savedInstanceState?.getLong(KEY_OPEN_ADDON_TOKEN, 0L) ?: 0L
        consumeOpenNowPlayingIntent(intent)
        consumeOpenAddonIntent(intent)

        setContent {
            CurettoNavRoot(
                openNowPlayingEvents = openNowPlayingEvents,
                openAddonEvents = openAddonEvents
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenNowPlayingIntent(intent)
        consumeOpenAddonIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(KEY_OPEN_NOW_PLAYING_TOKEN, openNowPlayingToken)
        outState.putLong(KEY_OPEN_ADDON_TOKEN, openAddonToken)
    }

    private fun consumeOpenNowPlayingIntent(intent: Intent?) {
        if (intent == null) return
        if (!intent.getBooleanExtra(EXTRA_OPEN_NOW_PLAYING, false)) return
        // Consume the extra so a configuration change replaying this Intent does not re-trigger it.
        intent.removeExtra(EXTRA_OPEN_NOW_PLAYING)
        openNowPlayingToken += 1L
        openNowPlayingEvents.value = openNowPlayingToken
    }

    private fun consumeOpenAddonIntent(intent: Intent?) {
        if (intent == null) return
        val packageName = intent.getStringExtra(AddonContract.EXTRA_OPEN_ADDON_PACKAGE)
        val addonId = intent.getStringExtra(AddonContract.EXTRA_OPEN_ADDON_ID)
        if (packageName == null && addonId == null) return
        // Consume both extras so a config change replaying this Intent does not re-trigger them.
        intent.removeExtra(AddonContract.EXTRA_OPEN_ADDON_PACKAGE)
        intent.removeExtra(AddonContract.EXTRA_OPEN_ADDON_ID)
        if (packageName.isNullOrBlank() || addonId.isNullOrBlank()) return
        openAddonToken += 1L
        openAddonEvents.value = OpenAddonEvent(
            token = openAddonToken,
            packageName = packageName,
            addonId = addonId
        )
    }

    private companion object {
        const val KEY_OPEN_NOW_PLAYING_TOKEN = "open_now_playing_token"
        const val KEY_OPEN_ADDON_TOKEN = "open_addon_token"
    }
}
