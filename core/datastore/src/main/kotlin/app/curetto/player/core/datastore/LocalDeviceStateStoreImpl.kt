package app.curetto.player.core.datastore

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import app.curetto.player.core.datastore.di.LocalDeviceStateDataStore
import app.curetto.player.core.model.PlayOrderMode
import app.curetto.player.core.model.RepeatMode
import app.curetto.player.core.model.WhitelistPathPolicy
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

/** Local device state backed by the `local_device_state.json` typed DataStore file. */
class LocalDeviceStateStoreImpl @Inject constructor(
    @LocalDeviceStateDataStore private val dataStore: DataStore<LocalDeviceStateData>
) : LocalDeviceStateStore {
    private val safeData: Flow<LocalDeviceStateData> = dataStore.data.catch { exception ->
        // CorruptionException extends IOException, so it must be rethrown before the IOException
        // branch. The store's corruption handler normally repairs an unreadable file and sets the
        // repair marker, so a corruption that still surfaces means the handler could not run and
        // the file is still broken; it must never be papered over with default state.
        if (exception is CorruptionException) {
            throw exception
        }
        if (exception is IOException) {
            emit(LocalDeviceStateData())
        } else {
            throw exception
        }
    }

    // Deliberately not routed through safeData: an unreadable store must not look like a fresh
    // install, because the device migration guard clears the tracks table when the id is absent.
    override suspend fun readIdentityState(): DeviceIdentityState {
        val state = dataStore.data.first()
        return DeviceIdentityState(
            deviceInstanceId = state.deviceInstanceId,
            repairedFromCorruption = state.repairedFromCorruption
        )
    }

    override suspend fun getDeviceInstanceId(): String? = dataStore.data.first().deviceInstanceId

    override suspend fun wasRepairedFromCorruption(): Boolean =
        dataStore.data.first().repairedFromCorruption

    override suspend fun setDeviceInstanceId(deviceInstanceId: String) {
        dataStore.updateData { current ->
            current.copy(
                deviceInstanceId = deviceInstanceId,
                repairedFromCorruption = if (deviceInstanceId.isNotBlank()) {
                    false
                } else {
                    current.repairedFromCorruption
                }
            )
        }
    }

    override suspend fun getLastScanMs(): Long = safeData.first().lastScanMs

    override suspend fun setLastScanMs(timestampMs: Long) {
        dataStore.updateData { current -> current.copy(lastScanMs = timestampMs) }
    }

    override suspend fun getLastPlaybackQueue(): SavedPlaybackQueue? {
        val saved = safeData.first().savedQueue ?: return null
        if (saved.fileIds.isEmpty()) return null
        return SavedPlaybackQueue(
            fileIds = saved.fileIds,
            currentFileId = saved.currentFileId ?: saved.fileIds.first(),
            playOrderMode = saved.playOrderMode,
            repeatMode = saved.repeatMode,
            currentIndex = saved.currentIndex,
            originalFileIds = saved.originalFileIds,
            positionMs = saved.positionMs.coerceAtLeast(0L),
            manualQueueCounts = saved.manualQueueCounts
        )
    }

    override suspend fun saveLastPlaybackQueue(queue: SavedPlaybackQueue?) {
        dataStore.updateData { current ->
            val saved = if (queue == null || queue.fileIds.isEmpty()) {
                null
            } else {
                SavedPlaybackQueueData(
                    fileIds = queue.fileIds,
                    currentFileId = queue.currentFileId,
                    playOrderMode = queue.playOrderMode,
                    repeatMode = queue.repeatMode,
                    currentIndex = if (queue.currentIndex >= 0) queue.currentIndex else -1,
                    originalFileIds = queue.originalFileIds,
                    positionMs = queue.positionMs.coerceAtLeast(0L),
                    manualQueueCounts = queue.manualQueueCounts
                )
            }
            current.copy(savedQueue = saved)
        }
    }

    override suspend fun updateLastQueueState(
        currentFileId: Long,
        currentIndex: Int,
        playOrderMode: PlayOrderMode,
        repeatMode: RepeatMode,
        positionMs: Long,
        manualQueueCounts: Map<Long, Int>?
    ) {
        dataStore.updateData { current ->
            val existing = current.savedQueue ?: return@updateData current
            if (existing.fileIds.isEmpty()) return@updateData current
            current.copy(
                savedQueue = existing.copy(
                    currentFileId = currentFileId,
                    currentIndex = if (currentIndex >= 0) currentIndex else -1,
                    playOrderMode = playOrderMode.name,
                    repeatMode = repeatMode.name,
                    positionMs = positionMs.coerceAtLeast(0L),
                    manualQueueCounts = manualQueueCounts ?: existing.manualQueueCounts
                )
            )
        }
    }

    override suspend fun updateLastQueueServiceState(
        currentFileId: Long,
        currentIndex: Int,
        repeatMode: RepeatMode,
        positionMs: Long
    ) {
        dataStore.updateData { current ->
            val existing = current.savedQueue ?: return@updateData current
            if (existing.fileIds.isEmpty()) return@updateData current
            current.copy(
                savedQueue = existing.copy(
                    currentFileId = currentFileId,
                    currentIndex = if (currentIndex >= 0) currentIndex else -1,
                    repeatMode = repeatMode.name,
                    positionMs = positionMs.coerceAtLeast(0L)
                )
            )
        }
    }

    override suspend fun updateLastQueueCurrentFileId(fileId: Long) {
        dataStore.updateData { current ->
            val existing = current.savedQueue ?: return@updateData current
            current.copy(savedQueue = existing.copy(currentFileId = fileId))
        }
    }

    override suspend fun updateLastQueueModes(playOrderMode: String, repeatMode: String) {
        dataStore.updateData { current ->
            val existing = current.savedQueue ?: return@updateData current
            current.copy(
                savedQueue = existing.copy(
                    playOrderMode = playOrderMode,
                    repeatMode = repeatMode
                )
            )
        }
    }

    // Deliberately not routed through safeData: a transient IOException must propagate rather
    // than masquerading as an empty SAF mapping (which would make scans clear SAF lyrics
    // bindings and whitelist cleanup revoke still-referenced grants).
    override suspend fun getSafTreeUris(): Map<String, String> = dataStore.data.first().safTreeUris

    override suspend fun putSafTreeUri(whitelistPath: String, treeUri: String) {
        val normalized = WhitelistPathPolicy.normalize(whitelistPath) ?: return
        if (treeUri.isBlank()) return
        dataStore.updateData { current ->
            if (current.safTreeUris[normalized] == treeUri) return@updateData current
            val updated = current.safTreeUris.toMutableMap()
            updated[normalized] = treeUri
            current.copy(safTreeUris = updated)
        }
    }

    override suspend fun removeSafTreeUri(whitelistPath: String) {
        val normalized = WhitelistPathPolicy.normalize(whitelistPath) ?: return
        dataStore.updateData { current ->
            if (normalized !in current.safTreeUris) return@updateData current
            val updated = current.safTreeUris.toMutableMap()
            updated.remove(normalized)
            current.copy(safTreeUris = updated)
        }
    }

    override suspend fun pruneSafTreeUris(allowedPaths: Set<String>) {
        val allowedNormalized = allowedPaths
            .mapNotNullTo(HashSet()) { path -> WhitelistPathPolicy.normalize(path) }
        dataStore.updateData { current ->
            val pruned = current.safTreeUris.filterKeys { key ->
                val normalizedKey = WhitelistPathPolicy.normalize(key) ?: return@filterKeys false
                allowedNormalized.any { root -> normalizedKey.startsWith(root, ignoreCase = true) }
            }
            if (pruned.size == current.safTreeUris.size) return@updateData current
            current.copy(safTreeUris = pruned)
        }
    }
}
