package app.curetto.player.core.scanner

import androidx.room3.withWriteTransaction
import app.curetto.player.core.database.CurettoDatabase
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.dao.TrackExternalLyricsDao
import app.curetto.player.core.datastore.LocalDeviceStateStore
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the device identity check that heals a database restored from another phone. Track
 * rows hold device-local MediaStore ids/content URIs, so they must be dropped and rebuilt by a
 * full scan. Play events, playlists, filter rules and overrides are global data and are never
 * touched here.
 *
 * The `tracks` table is cleared only when the identity is genuinely absent, which happens when a
 * database arrives without its `local_device_state` file (that file is excluded from cloud backup
 * and device transfer). An unreadable `local_device_state` file is a different state: its
 * corruption handler repairs it to a sentinel instead of to empty preferences, and
 * [LocalDeviceStateStore.wasRepairedFromCorruption] reports it. In that case the id is lost but the
 * library on this device is still valid, so the existing rows are adopted and only a fresh id is
 * written. A file that never existed yields the serializer's default value and never reaches the
 * handler, so a fresh install and a restored database keep clearing the table as before.
 */
@Singleton
class DeviceIdentityManager @Inject constructor(
    private val localDeviceStateStore: LocalDeviceStateStore,
    private val database: CurettoDatabase,
    private val trackDao: TrackDao,
    private val trackExternalLyricsDao: TrackExternalLyricsDao
) {
    private val mutex = Mutex()

    /**
     * Returns true when a new device identity was created, which forces the caller into a full
     * scan. The tracks table is cleared only when the previous identity was genuinely absent.
     */
    suspend fun ensureIdentityMigrated(
        runUnderDbLock: suspend (suspend () -> Unit) -> Unit = { it() }
    ): Boolean = mutex.withLock {
        // An unreadable store throws instead of reporting "no identity", so a transient DataStore
        // error can never clear the library. Read both keys from one snapshot.
        val state = localDeviceStateStore.readIdentityState()
        if (!state.deviceInstanceId.isNullOrBlank()) return@withLock false
        if (state.repairedFromCorruption) {
            // The tracks table still belongs to this device; store a fresh id (which clears the
            // repair marker) and skip forcing a full re-hash.
            localDeviceStateStore.setDeviceInstanceId(UUID.randomUUID().toString())
            return@withLock false
        }
        // Rows are dropped before the identity is persisted: a kill in between only repeats an
        // idempotent delete, while the reverse order would strand foreign-device rows forever.
        runUnderDbLock {
            database.withWriteTransaction {
                trackExternalLyricsDao.deleteAll()
                trackDao.deleteAll()
            }
        }
        localDeviceStateStore.setDeviceInstanceId(UUID.randomUUID().toString())
        true
    }
}
