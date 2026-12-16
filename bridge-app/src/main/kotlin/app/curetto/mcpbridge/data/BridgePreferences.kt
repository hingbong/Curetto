package app.curetto.mcpbridge.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.bridgeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "curetto_bridge_preferences"
)

/** Persistent bridge configuration: loopback port and the per-install bearer token. */
class BridgePreferences(context: Context) {
    private val appContext = context.applicationContext

    val port: Flow<Int> = appContext.bridgeDataStore.data.map { preferences ->
        preferences[KEY_PORT] ?: DEFAULT_PORT
    }

    val bearerToken: Flow<String> = appContext.bridgeDataStore.data.map { preferences ->
        preferences[KEY_TOKEN].orEmpty()
    }

    suspend fun currentPort(): Int = port.first()

    suspend fun setPort(port: Int) {
        appContext.bridgeDataStore.edit { preferences ->
            preferences[KEY_PORT] = port.coerceIn(1024, 65535)
        }
    }

    suspend fun ensureBearerToken(): String {
        val existing = appContext.bridgeDataStore.data.first()[KEY_TOKEN]
        if (!existing.isNullOrBlank()) return existing
        var resolved = ""
        appContext.bridgeDataStore.edit { preferences ->
            val stored = preferences[KEY_TOKEN]
            if (!stored.isNullOrBlank()) {
                resolved = stored
            } else {
                val generated = UUID.randomUUID().toString()
                preferences[KEY_TOKEN] = generated
                resolved = generated
            }
        }
        return resolved
    }

    suspend fun resetBearerToken(): String {
        val generated = UUID.randomUUID().toString()
        appContext.bridgeDataStore.edit { preferences ->
            preferences[KEY_TOKEN] = generated
        }
        return generated
    }

    companion object {
        const val DEFAULT_PORT = 38420
        private val KEY_PORT = intPreferencesKey("port")
        private val KEY_TOKEN = stringPreferencesKey("bearer_token")
    }
}
