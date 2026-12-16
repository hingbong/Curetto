package app.curetto.player.core.database.di

import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import app.curetto.player.core.database.PresetFilterRules

/**
 * Seeds the five preset filter rules when Room creates the database for the first time.
 *
 * [onCreate] runs inside the initial schema transaction after all tables exist, so these raw
 * inserts commit atomically with the schema. The count guard keeps seeding idempotent.
 */
class CurettoDatabaseCallback : RoomDatabase.Callback() {
    override suspend fun onCreate(connection: SQLiteConnection) {
        if (hasAnyFilterRule(connection)) return
        connection.prepare(INSERT_PRESET_RULE_SQL).use { statement ->
            PresetFilterRules.all.forEach { rule ->
                statement.bindText(1, rule.name)
                statement.bindText(2, rule.pattern)
                statement.bindText(3, rule.matchType.name)
                statement.bindText(4, rule.targetField.name)
                statement.bindNull(5)
                statement.bindLong(6, if (rule.isEnabled) 1L else 0L)
                statement.bindLong(7, 1L)
                statement.step()
                statement.reset()
            }
        }
    }

    private fun hasAnyFilterRule(connection: SQLiteConnection): Boolean =
        connection.prepare(COUNT_FILTER_RULES_SQL).use { statement ->
            statement.step()
            statement.getLong(0) > 0L
        }

    private companion object {
        const val COUNT_FILTER_RULES_SQL = "SELECT COUNT(*) FROM filter_rules"
        const val INSERT_PRESET_RULE_SQL = "INSERT INTO filter_rules " +
            "(name, pattern, matchType, targetField, maxDurationSec, isEnabled, isPreset) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?)"
    }
}
