package app.curetto.player.core.database.di

import android.content.Context
import androidx.room3.Room
import androidx.room3.migration.Migration
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.curetto.player.core.database.CurettoDatabase
import app.curetto.player.core.database.dao.FilterRuleDao
import app.curetto.player.core.database.dao.PlayEventDao
import app.curetto.player.core.database.dao.PlaylistDao
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.dao.TrackExternalLyricsDao
import app.curetto.player.core.database.dao.TrackLyricsPreferenceDao
import app.curetto.player.core.database.dao.TrackOverrideDao
import app.curetto.player.core.database.dao.TrackSortKeyDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Explicit schema migrations registered for [CurettoDatabase]. */
val CURETTO_MIGRATIONS: Array<Migration> = emptyArray()

/**
 * Provides the Room database and its DAOs. The database is a process-wide singleton because
 * Room, and the raw creation callback that seeds preset filter rules, assume a single instance.
 */
@Module
@InstallIn(SingletonComponent::class)
object CurettoDatabaseModule {
    private const val DATABASE_NAME = "curetto.db"

    @Provides
    @Singleton
    fun provideCurettoDatabase(@ApplicationContext context: Context): CurettoDatabase =
        Room.databaseBuilder<CurettoDatabase>(context, DATABASE_NAME)
            .setDriver(BundledSQLiteDriver())
            .addCallback(CurettoDatabaseCallback())
            .addMigrations(*CURETTO_MIGRATIONS)
            .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
            .build()

    @Provides
    @Singleton
    fun provideTrackDao(database: CurettoDatabase): TrackDao = database.trackDao()

    @Provides
    @Singleton
    fun providePlaylistDao(database: CurettoDatabase): PlaylistDao = database.playlistDao()

    @Provides
    @Singleton
    fun provideFilterRuleDao(database: CurettoDatabase): FilterRuleDao = database.filterRuleDao()

    @Provides
    @Singleton
    fun provideTrackOverrideDao(database: CurettoDatabase): TrackOverrideDao =
        database.trackOverrideDao()

    @Provides
    @Singleton
    fun provideTrackSortKeyDao(database: CurettoDatabase): TrackSortKeyDao =
        database.trackSortKeyDao()

    @Provides
    @Singleton
    fun provideTrackExternalLyricsDao(database: CurettoDatabase): TrackExternalLyricsDao =
        database.trackExternalLyricsDao()

    @Provides
    @Singleton
    fun provideTrackLyricsPreferenceDao(database: CurettoDatabase): TrackLyricsPreferenceDao =
        database.trackLyricsPreferenceDao()

    @Provides
    @Singleton
    fun providePlayEventDao(database: CurettoDatabase): PlayEventDao = database.playEventDao()
}
