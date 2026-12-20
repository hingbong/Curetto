package app.curetto.player.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.curetto.player.core.datastore.di.LocalDeviceStateDataStore
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

/** Local device state backed by the `local_device_state` DataStore file. */
class LocalDeviceStateStoreImpl @Inject constructor(
    @LocalDeviceStateDataStore private val dataStore: DataStore<Preferences>
) : LocalDeviceStateStore {
    private val safeData: Flow<Preferences> = dataStore.data.catch { exception ->
        if (exception is IOException) {
            emit(emptyPreferences())
        } else {
            throw exception
        }
    }

    override suspend fun getDeviceInstanceId(): String? = safeData.first()[DEVICE_INSTANCE_ID]

    override suspend fun setDeviceInstanceId(deviceInstanceId: String) {
        dataStore.edit { preferences ->
            preferences[DEVICE_INSTANCE_ID] = deviceInstanceId
        }
    }

    override suspend fun getLastScanMs(): Long = safeData.first()[LAST_SCAN_MS] ?: 0L

    override suspend fun setLastScanMs(timestampMs: Long) {
        dataStore.edit { preferences ->
            preferences[LAST_SCAN_MS] = timestampMs
        }
    }

    override suspend fun getLastPlaybackQueue(): SavedPlaybackQueue? {
        val preferences = safeData.first()
        val fileIds = decodeQueueFileIds(preferences[LAST_QUEUE_FILE_IDS])
        if (fileIds.isEmpty()) return null
        return SavedPlaybackQueue(
            fileIds = fileIds,
            currentFileId = preferences[LAST_QUEUE_CURRENT_FILE_ID] ?: fileIds.first(),
            playOrderMode = preferences[LAST_QUEUE_PLAY_ORDER_MODE] ?: "",
            repeatMode = preferences[LAST_QUEUE_REPEAT_MODE] ?: ""
        )
    }

    override suspend fun saveLastPlaybackQueue(queue: SavedPlaybackQueue?) {
        dataStore.edit { preferences ->
            if (queue == null || queue.fileIds.isEmpty()) {
                preferences.remove(LAST_QUEUE_FILE_IDS)
                preferences.remove(LAST_QUEUE_CURRENT_FILE_ID)
                preferences.remove(LAST_QUEUE_PLAY_ORDER_MODE)
                preferences.remove(LAST_QUEUE_REPEAT_MODE)
            } else {
                preferences[LAST_QUEUE_FILE_IDS] = encodeQueueFileIds(queue.fileIds)
                preferences[LAST_QUEUE_CURRENT_FILE_ID] = queue.currentFileId
                preferences[LAST_QUEUE_PLAY_ORDER_MODE] = queue.playOrderMode
                preferences[LAST_QUEUE_REPEAT_MODE] = queue.repeatMode
            }
        }
    }

    override suspend fun updateLastQueueCurrentFileId(fileId: Long) {
        dataStore.edit { preferences ->
            preferences[LAST_QUEUE_CURRENT_FILE_ID] = fileId
        }
    }

    override suspend fun updateLastQueueModes(playOrderMode: String, repeatMode: String) {
        dataStore.edit { preferences ->
            preferences[LAST_QUEUE_PLAY_ORDER_MODE] = playOrderMode
            preferences[LAST_QUEUE_REPEAT_MODE] = repeatMode
        }
    }

    private companion object {
        val DEVICE_INSTANCE_ID = stringPreferencesKey("device_instance_id")
        val LAST_SCAN_MS = longPreferencesKey("last_scan_ms")
        val LAST_QUEUE_FILE_IDS = stringPreferencesKey("last_queue_file_ids")
        val LAST_QUEUE_CURRENT_FILE_ID = longPreferencesKey("last_queue_current_file_id")
        val LAST_QUEUE_PLAY_ORDER_MODE = stringPreferencesKey("last_queue_play_order_mode")
        val LAST_QUEUE_REPEAT_MODE = stringPreferencesKey("last_queue_repeat_mode")
    }
}

internal fun encodeQueueFileIds(fileIds: List<Long>): String = fileIds.joinToString(",")

internal fun decodeQueueFileIds(encoded: String?): List<Long> =
    encoded?.split(',')?.mapNotNull { it.trim().toLongOrNull() } ?: emptyList()
