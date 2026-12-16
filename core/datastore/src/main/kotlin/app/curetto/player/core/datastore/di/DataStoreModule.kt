package app.curetto.player.core.datastore.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import app.curetto.player.core.datastore.LocalDeviceStateStore
import app.curetto.player.core.datastore.LocalDeviceStateStoreImpl
import app.curetto.player.core.datastore.PreferencesRepositoryImpl
import app.curetto.player.core.model.PreferencesRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Provides the two independent Preferences DataStore files and binds their consumers.
 *
 * `user_preferences` holds user settings that may be backed up, while `local_device_state`
 * holds device-only scan state that is excluded from backup.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class DataStoreModule {
    @Binds
    @Singleton
    abstract fun bindPreferencesRepository(
        repository: PreferencesRepositoryImpl
    ): PreferencesRepository

    @Binds
    @Singleton
    abstract fun bindLocalDeviceStateStore(store: LocalDeviceStateStoreImpl): LocalDeviceStateStore

    companion object {
        private const val USER_PREFERENCES_FILE_NAME = "user_preferences"
        private const val LOCAL_DEVICE_STATE_FILE_NAME = "local_device_state"

        @Provides
        @Singleton
        @UserPreferencesDataStore
        fun provideUserPreferencesDataStore(
            @ApplicationContext context: Context
        ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            produceFile = { context.preferencesDataStoreFile(USER_PREFERENCES_FILE_NAME) }
        )

        @Provides
        @Singleton
        @LocalDeviceStateDataStore
        fun provideLocalDeviceStateDataStore(
            @ApplicationContext context: Context
        ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            produceFile = { context.preferencesDataStoreFile(LOCAL_DEVICE_STATE_FILE_NAME) }
        )
    }
}
