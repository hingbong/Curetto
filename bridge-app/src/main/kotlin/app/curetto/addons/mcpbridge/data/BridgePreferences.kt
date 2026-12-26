package app.curetto.addons.mcpbridge.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.bridgeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "curetto_bridge_preferences"
)

/** Persistent bridge configuration: loopback port, bearer token and idle timeout. */
class BridgePreferences(context: Context) {
    private val appContext = context.applicationContext

    val port: Flow<Int> = appContext.bridgeDataStore.data.map { preferences ->
        preferences[KEY_PORT] ?: DEFAULT_PORT
    }

    val bearerToken: Flow<String> = appContext.bridgeDataStore.data.map { preferences ->
        preferences[KEY_TOKEN].orEmpty()
    }

    val idleTimeoutMinutes: Flow<Int> = appContext.bridgeDataStore.data.map { preferences ->
        val stored = preferences[KEY_IDLE_TIMEOUT_MINUTES] ?: DEFAULT_IDLE_TIMEOUT_MINUTES
        sanitizeIdleTimeoutMinutes(stored)
    }

    suspend fun currentPort(): Int = port.first()

    suspend fun currentIdleTimeoutMinutes(): Int = idleTimeoutMinutes.first()

    suspend fun setPort(port: Int) {
        appContext.bridgeDataStore.edit { preferences ->
            preferences[KEY_PORT] = port.coerceIn(1024, 65535)
        }
    }

    suspend fun setIdleTimeoutMinutes(minutes: Int) {
        appContext.bridgeDataStore.edit { preferences ->
            preferences[KEY_IDLE_TIMEOUT_MINUTES] = sanitizeIdleTimeoutMinutes(minutes)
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
        const val DEFAULT_IDLE_TIMEOUT_MINUTES = 10
        val IDLE_TIMEOUT_OPTIONS = listOf(10, 30, 60)
        private val KEY_PORT = intPreferencesKey("port")
        private val KEY_TOKEN = stringPreferencesKey("bearer_token")
        private val KEY_IDLE_TIMEOUT_MINUTES = intPreferencesKey("idle_timeout_minutes")
    }
}

private fun sanitizeIdleTimeoutMinutes(minutes: Int): Int =
    BridgePreferences.IDLE_TIMEOUT_OPTIONS.minByOrNull { option -> abs(option - minutes) }
        ?: BridgePreferences.DEFAULT_IDLE_TIMEOUT_MINUTES
