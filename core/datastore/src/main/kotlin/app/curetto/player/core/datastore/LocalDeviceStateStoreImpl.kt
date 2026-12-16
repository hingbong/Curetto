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

    private companion object {
        val DEVICE_INSTANCE_ID = stringPreferencesKey("device_instance_id")
        val LAST_SCAN_MS = longPreferencesKey("last_scan_ms")
    }
}
