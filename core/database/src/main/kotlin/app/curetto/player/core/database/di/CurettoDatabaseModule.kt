package app.curetto.player.core.database.di

import android.content.Context
import androidx.room3.Room
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import app.curetto.player.core.database.CurettoDatabase
import app.curetto.player.core.database.dao.FilterRuleDao
import app.curetto.player.core.database.dao.PlayEventDao
import app.curetto.player.core.database.dao.PlaylistDao
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.dao.TrackOverrideDao
import app.curetto.player.core.database.dao.TrackSortKeyDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Provides the Room database and its DAOs. The database is a process-wide singleton because
 * Room, and the raw creation callback that seeds preset filter rules, assume a single instance.
 */
@Module
@InstallIn(SingletonComponent::class)
object CurettoDatabaseModule {
    private const val DATABASE_NAME = "curetto.db"

    private val MIGRATION_1_2 = object : Migration(1, 2) {
        override suspend fun migrate(connection: SQLiteConnection) {
            connection.prepare(
                "ALTER TABLE play_events ADD COLUMN isManualSelection INTEGER NOT NULL DEFAULT 0"
            ).use { statement -> statement.step() }
        }
    }

    @Provides
    @Singleton
    fun provideCurettoDatabase(@ApplicationContext context: Context): CurettoDatabase =
        Room.databaseBuilder<CurettoDatabase>(context, DATABASE_NAME)
            .setDriver(AndroidSQLiteDriver())
            .addCallback(CurettoDatabaseCallback())
            .addMigrations(MIGRATION_1_2)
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
    fun providePlayEventDao(database: CurettoDatabase): PlayEventDao = database.playEventDao()
}
