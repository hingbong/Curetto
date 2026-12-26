package app.curetto.addons.runtime

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.addonHostDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "curetto_addons_host_preferences"
)

/** Cached host UI locale shared across every add-on hosted by this package. */
class AddonHostPreferences(context: Context) {
    private val appContext = context.applicationContext

    val hostLocaleTag: Flow<String?> = appContext.addonHostDataStore.data
        .map { preferences ->
            preferences[KEY_HOST_LOCALE_TAG]?.takeIf { it.isNotBlank() }
        }
        .map { tag ->
            cacheInitialHostLocaleTag(tag)
            tag
        }

    suspend fun currentHostLocaleTag(): String? =
        if (cacheInitialized) cachedLocaleTag else hostLocaleTag.first()

    suspend fun setHostLocaleTag(localeTag: String) {
        val normalized = localeTag.trim()
        if (normalized.isEmpty()) return
        updateCachedHostLocaleTag(normalized)
        persistLatestHostLocaleTag(appContext)
    }

    internal suspend fun writeHostLocaleTag(localeTag: String) {
        appContext.addonHostDataStore.edit { preferences ->
            preferences[KEY_HOST_LOCALE_TAG] = localeTag
        }
    }

    companion object {
        private val KEY_HOST_LOCALE_TAG = stringPreferencesKey("host_locale_tag")
        private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val persistenceMutex = Mutex()

        @Volatile
        private var cachedLocaleTag: String? = null

        @Volatile
        private var cacheInitialized = false

        private var lastPersistedLocaleTag: String? = null

        /** Last known locale tag without touching DataStore; safe on main/Binder threads. */
        fun cachedHostLocaleTag(): String? = if (cacheInitialized) cachedLocaleTag else null

        /**
         * Updates the in-memory cache immediately and persists the tag asynchronously.
         * Safe to call from main and Binder threads.
         */
        fun updateHostLocaleTagAsync(context: Context, localeTag: String) {
            val normalized = localeTag.trim()
            if (normalized.isEmpty()) return
            if (!updateCachedHostLocaleTagIfChanged(normalized)) return
            val appContext = context.applicationContext
            persistenceScope.launch {
                try {
                    persistLatestHostLocaleTag(appContext)
                } catch (_: Exception) {
                    // Locale persistence is best-effort; the cached tag remains usable.
                }
            }
        }

        private suspend fun persistLatestHostLocaleTag(appContext: Context) {
            persistenceMutex.withLock {
                val latest = cachedLocaleTag ?: return@withLock
                if (lastPersistedLocaleTag == latest) return@withLock
                AddonHostPreferences(appContext).writeHostLocaleTag(latest)
                lastPersistedLocaleTag = latest
            }
        }

        @Synchronized
        private fun cacheInitialHostLocaleTag(localeTag: String?) {
            if (!cacheInitialized) {
                cachedLocaleTag = localeTag
                cacheInitialized = true
            }
        }

        @Synchronized
        private fun updateCachedHostLocaleTag(localeTag: String?) {
            cachedLocaleTag = localeTag
            cacheInitialized = true
        }

        @Synchronized
        private fun updateCachedHostLocaleTagIfChanged(localeTag: String): Boolean {
            if (cacheInitialized && cachedLocaleTag == localeTag) return false
            cachedLocaleTag = localeTag
            cacheInitialized = true
            return true
        }
    }
}
