package app.curetto.player.core.scanner

import app.curetto.player.core.database.dao.TrackDao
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
 */
@Singleton
class DeviceIdentityManager @Inject constructor(
    private val localDeviceStateStore: LocalDeviceStateStore,
    private val trackDao: TrackDao
) {
    private val mutex = Mutex()

    /** Returns true when a new device identity was created and the tracks table was cleared. */
    suspend fun ensureIdentityMigrated(): Boolean = mutex.withLock {
        val existing = localDeviceStateStore.getDeviceInstanceId()
        if (!existing.isNullOrBlank()) return@withLock false
        localDeviceStateStore.setDeviceInstanceId(UUID.randomUUID().toString())
        trackDao.deleteAll()
        true
    }
}
