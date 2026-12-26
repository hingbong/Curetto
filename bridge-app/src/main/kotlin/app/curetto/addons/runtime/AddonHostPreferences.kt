package app.curetto.addons.runtime

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.addonHostDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "curetto_addons_host_preferences"
)

/** Cached host UI locale shared across every add-on hosted by this package. */
class AddonHostPreferences(context: Context) {
    private val appContext = context.applicationContext

    val hostLocaleTag: Flow<String?> = appContext.addonHostDataStore.data.map { preferences ->
        preferences[KEY_HOST_LOCALE_TAG]?.takeIf { it.isNotBlank() }
    }

    suspend fun currentHostLocaleTag(): String? = hostLocaleTag.first()

    suspend fun setHostLocaleTag(localeTag: String) {
        appContext.addonHostDataStore.edit { preferences ->
            preferences[KEY_HOST_LOCALE_TAG] = localeTag
        }
    }

    companion object {
        private val KEY_HOST_LOCALE_TAG = stringPreferencesKey("host_locale_tag")
    }
}
