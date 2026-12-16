package app.curetto.player.core.scanner

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Public entry point for the device-migration check. Call it before a scan or at app start: on a
 * restored database without a local device identity it generates a new UUID, clears only the
 * tracks table and runs a forced full scan to rebuild device-local MediaStore mappings.
 */
@Singleton
class DeviceMigrationGuard @Inject constructor(
    private val identityManager: DeviceIdentityManager,
    private val scanner: LibraryScanner
) {
    suspend fun ensureDeviceIdentityAndMigrate() {
        if (identityManager.ensureIdentityMigrated()) {
            scanner.scan(forceFull = true)
        }
    }
}
