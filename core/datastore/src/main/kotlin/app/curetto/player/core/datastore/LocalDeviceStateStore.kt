package app.curetto.player.core.datastore

data class SavedPlaybackQueue(
    val fileIds: List<Long>,
    val currentFileId: Long,
    val playOrderMode: String,
    val repeatMode: String
)

/**
 * Device-local state stored in local_device_state.preferences_pb. This file is deliberately
 * excluded from cloud backup for device transfer (see data_extraction_rules.xml).
 */
interface LocalDeviceStateStore {
    suspend fun getDeviceInstanceId(): String?

    suspend fun setDeviceInstanceId(deviceInstanceId: String)

    suspend fun getLastScanMs(): Long

    suspend fun setLastScanMs(timestampMs: Long)

    suspend fun getLastPlaybackQueue(): SavedPlaybackQueue?

    suspend fun saveLastPlaybackQueue(queue: SavedPlaybackQueue?)

    suspend fun updateLastQueueCurrentFileId(fileId: Long)

    suspend fun updateLastQueueModes(playOrderMode: String, repeatMode: String)
}
