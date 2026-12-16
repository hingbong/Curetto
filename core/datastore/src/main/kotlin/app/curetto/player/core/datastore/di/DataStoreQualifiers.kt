package app.curetto.player.core.datastore.di

import javax.inject.Qualifier

/** Qualifies the DataStore file that holds backup-eligible user preferences. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class UserPreferencesDataStore

/** Qualifies the DataStore file that holds device-local state excluded from backup. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class LocalDeviceStateDataStore
