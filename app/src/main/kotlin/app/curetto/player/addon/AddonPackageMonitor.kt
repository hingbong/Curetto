package app.curetto.player.addon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Observes package add/remove/replace broadcasts to trigger add-on rediscovery. */
@Singleton
class AddonPackageMonitor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val lock = Any()

    @Volatile
    private var listener: (() -> Unit)? = null

    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            listener?.invoke()
        }
    }

    /** Registers the receiver once and routes subsequent package changes to [onPackageChanged]. */
    fun start(onPackageChanged: () -> Unit) {
        synchronized(lock) {
            listener = onPackageChanged
            if (registered) return
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }
            ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            registered = true
        }
    }
}
