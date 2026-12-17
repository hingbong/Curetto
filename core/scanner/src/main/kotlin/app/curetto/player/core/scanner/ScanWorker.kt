package app.curetto.player.core.scanner

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import app.curetto.player.core.database.dao.PlayEventDao
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * WorkManager entry point for background library scans. The worker is created by the
 * application's [HiltWorkerFactory]; it retries when a scan fails (for example because media
 * permission has not been granted yet).
 */
@HiltWorker
class ScanWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val scanner: LibraryScanner,
    private val migrationGuard: DeviceMigrationGuard,
    private val playEventDao: PlayEventDao
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = try {
        migrationGuard.ensureDeviceIdentityAndMigrate()
        if (scanner.scan(forceFull = false)) {
            pruneExpiredTransientEvents()
            Result.success()
        } else {
            Result.retry()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.retry()
    }

    private suspend fun pruneExpiredTransientEvents() {
        runCatching {
            playEventDao.pruneExpiredTransientEvents(
                System.currentTimeMillis() - TRANSIENT_RETENTION_MS
            )
        }.onFailure { error ->
            if (error is CancellationException) throw error
        }
    }

    companion object {
        const val PERIODIC_WORK_NAME = "curetto_library_scan"
        private const val TRANSIENT_RETENTION_MS = 90L * 24L * 60L * 60L * 1000L
    }
}
