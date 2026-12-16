package app.curetto.player.core.scanner

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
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
    private val migrationGuard: DeviceMigrationGuard
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = try {
        migrationGuard.ensureDeviceIdentityAndMigrate()
        if (scanner.scan(forceFull = false)) Result.success() else Result.retry()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.retry()
    }

    companion object {
        const val PERIODIC_WORK_NAME = "curetto_library_scan"
    }
}
