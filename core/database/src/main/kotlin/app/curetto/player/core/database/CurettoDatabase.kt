package app.curetto.player.core.database

import androidx.room3.ColumnTypeConverters
import androidx.room3.Database
import androidx.room3.RoomDatabase
import app.curetto.player.core.database.dao.FilterRuleDao
import app.curetto.player.core.database.dao.PlayEventDao
import app.curetto.player.core.database.dao.PlaylistDao
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.dao.TrackExternalLyricsDao
import app.curetto.player.core.database.dao.TrackLyricsPreferenceDao
import app.curetto.player.core.database.dao.TrackOverrideDao
import app.curetto.player.core.database.dao.TrackSortKeyDao
import app.curetto.player.core.database.entity.FilterRuleEntity
import app.curetto.player.core.database.entity.PlayEventEntity
import app.curetto.player.core.database.entity.PlaylistEntity
import app.curetto.player.core.database.entity.PlaylistTrackEntity
import app.curetto.player.core.database.entity.TrackEntity
import app.curetto.player.core.database.entity.TrackExternalLyricsEntity
import app.curetto.player.core.database.entity.TrackFtsEntity
import app.curetto.player.core.database.entity.TrackLyricsPreferenceEntity
import app.curetto.player.core.database.entity.TrackOverrideEntity
import app.curetto.player.core.database.entity.TrackSortKeyEntity

@Database(
    entities = [
        TrackEntity::class,
        TrackFtsEntity::class,
        PlaylistEntity::class,
        PlaylistTrackEntity::class,
        FilterRuleEntity::class,
        TrackOverrideEntity::class,
        TrackSortKeyEntity::class,
        TrackExternalLyricsEntity::class,
        TrackLyricsPreferenceEntity::class,
        PlayEventEntity::class
    ],
    version = 1,
    exportSchema = true
)
@ColumnTypeConverters(StringListConverter::class)
abstract class CurettoDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao

    abstract fun playlistDao(): PlaylistDao

    abstract fun filterRuleDao(): FilterRuleDao

    abstract fun trackOverrideDao(): TrackOverrideDao

    abstract fun trackSortKeyDao(): TrackSortKeyDao

    abstract fun trackExternalLyricsDao(): TrackExternalLyricsDao

    abstract fun trackLyricsPreferenceDao(): TrackLyricsPreferenceDao

    abstract fun playEventDao(): PlayEventDao
}
