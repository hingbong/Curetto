package app.curetto.player.core.scanner

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Registers the MediaStore content observer and schedules periodic scanning. The app injects
 * this singleton and calls [start] once from `Application.onCreate` (after Hilt injection).
 *
 * [start] is idempotent and returns immediately: the initial scan runs on an IO coroutine, and
 * every MediaStore change triggers a debounced incremental scan. Periodic work is enqueued as a
 * unique 12 hour job so the library stays current even when no observer event arrives.
 */
@Singleton
class ScanBootstrap @Inject constructor(
    @ApplicationContext private val context: Context,
    private val scanner: LibraryScanner,
    private val migrationGuard: DeviceMigrationGuard
) {
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false
    private var debounceJob: Job? = null

    fun start() {
        synchronized(lock) {
            if (started) return
            started = true
        }
        registerMediaObserver()
        schedulePeriodicScan()
        scope.launch {
            try {
                migrationGuard.ensureDeviceIdentityAndMigrate()
                scanner.scan(forceFull = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The failure is recorded in ScanProgress.lastScanError.
            }
        }
    }

    private fun registerMediaObserver() {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                scheduleDebouncedScan()
            }

            override fun onChange(selfChange: Boolean, uri: Uri?) {
                scheduleDebouncedScan()
            }
        }
        val uris = listOf(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        )
        for (uri in uris) {
            try {
                context.contentResolver.registerContentObserver(uri, true, observer)
            } catch (e: SecurityException) {
                // Missing media permission: scans triggered later will surface the error.
            }
        }
    }

    private fun scheduleDebouncedScan() {
        synchronized(lock) {
            debounceJob?.cancel()
            debounceJob = scope.launch {
                delay(DEBOUNCE_MS)
                try {
                    scanner.scan(forceFull = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The failure is recorded in ScanProgress.lastScanError.
                }
            }
        }
    }

    private fun schedulePeriodicScan() {
        try {
            val constraints = Constraints.Builder()
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<ScanWorker>(
                PERIODIC_INTERVAL_HOURS,
                TimeUnit.HOURS
            ).setConstraints(constraints).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                ScanWorker.PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        } catch (e: RuntimeException) {
            // WorkManager may be unavailable (for example in isolated processes); the
            // observer and initial in-process scan still work.
        }
    }

    companion object {
        private const val DEBOUNCE_MS = 1500L
        private const val PERIODIC_INTERVAL_HOURS = 12L
    }
}
