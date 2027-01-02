package app.curetto.player.core.database

import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Groundwork for schema migration tests: opens [CurettoDatabase] at the current version from the
 * exported schema and asserts that the version-1 schema is the one the app still ships.
 *
 * Exported schemas under `schemas/` (such as
 * `core/database/schemas/app.curetto.player.core.database.CurettoDatabase/1.json`) are versioned
 * test assets checked into git. The Room Gradle plugin's schema copy task packages the matching
 * version schema into the androidTest assets automatically; after changing the schema, update the
 * exported files via the Room schema export task during compilation before running this test.
 */
@RunWith(AndroidJUnit4::class)
class CurettoDatabaseMigrationTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation = instrumentation,
        databaseClass = CurettoDatabase::class,
        driver = BundledSQLiteDriver(),
        file = instrumentation.targetContext.getDatabasePath(TEST_DATABASE_NAME)
    )

    /**
     * `createDatabase` builds the database from the exported version-1 schema and fails when the
     * exported file is missing or does not match, so reaching the assertion already proves that
     * version 1 opens and matches the schema Room exports today.
     */
    @Test
    fun version1OpensAndMatchesExportedSchema() = runTest {
        val connection = helper.createDatabase(CURETTO_DATABASE_VERSION)
        try {
            val expectedTables = listOf(
                "tracks",
                "track_external_lyrics",
                "track_lyrics_preferences"
            )
            for (tableName in expectedTables) {
                val exists = connection.prepare(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = '$tableName'"
                ).use { statement -> statement.step() }
                assertTrue("Expected the version 1 schema to contain the $tableName table", exists)
            }
            val trackColumns = HashSet<String>()
            connection.prepare("PRAGMA table_info(tracks)").use { statement ->
                while (statement.step()) {
                    trackColumns.add(statement.getText(1))
                }
            }
            assertTrue(
                "Expected tracks table to contain hasEmbeddedLyrics column",
                "hasEmbeddedLyrics" in trackColumns
            )
            assertTrue(
                "Expected tracks table to contain embeddedLyricsTimed column",
                "embeddedLyricsTimed" in trackColumns
            )
        } finally {
            connection.close()
        }
    }

    private companion object {
        const val TEST_DATABASE_NAME = "curetto-migration-test.db"
        const val CURETTO_DATABASE_VERSION = 1
    }
}
