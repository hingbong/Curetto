package app.curetto.player.core.scanner

import app.curetto.player.core.database.entity.PlayEventEntity
import java.io.StringReader
import java.io.StringWriter
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupRepositoryImplTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun streamedWriterMatchesWholeDocumentSerialization() = runTest {
        val events = listOf(
            event(uuid = "event-1", title = "First \"quoted\" title"),
            event(uuid = "event-2", title = "Second")
        )
        val backup = BackupFileDto(
            meta = BackupMetaDto(
                format = BACKUP_FORMAT,
                schemaVersion = BACKUP_SCHEMA_VERSION,
                appVersion = "1.2.3",
                exportedAtMs = 42L
            ),
            playEvents = events,
            playlists = listOf(
                BackupPlaylistDto(
                    playlistUuid = "playlist-1",
                    name = "Favorites",
                    updatedAtMs = 7L,
                    entries = listOf(
                        BackupPlaylistEntryDto(
                            position = 0,
                            trackFingerprint = "fingerprint",
                            semanticKey = "semantic",
                            titleSnapshot = "First",
                            artistSnapshot = "Artist"
                        )
                    )
                )
            ),
            filterRules = listOf(
                BackupFilterRuleDto(
                    name = "Off Vocal",
                    pattern = "off vocal",
                    matchType = "CONTAINS_IGNORE_CASE",
                    targetField = "TITLE_OR_FILENAME",
                    isEnabled = true,
                    isPreset = true
                )
            ),
            trackOverrides = listOf(
                BackupTrackOverrideDto(trackFingerprint = "fingerprint", isForceIncluded = true)
            ),
            trackSortKeys = listOf(
                BackupTrackSortKeyDto(
                    trackFingerprint = "fingerprint",
                    semanticKey = "semantic",
                    titleSortKey = "title",
                    artistSortKey = "artist",
                    updatedAtMs = 9L
                )
            ),
            userPreferences = BackupUserPreferencesDto(
                whitelistPaths = listOf("Music/sync/"),
                trackSortField = "ARTIST"
            )
        )
        val expected = json.encodeToString(BackupFileDto.serializer(), backup)

        val output = StringWriter()
        writeBackupJson(
            writer = output,
            json = json,
            meta = backup.meta,
            playlists = backup.playlists,
            filterRules = backup.filterRules,
            trackOverrides = backup.trackOverrides,
            trackSortKeys = backup.trackSortKeys,
            userPreferences = backup.userPreferences,
            writePlayEvents = { emit ->
                for (event in backup.playEvents) emit(event)
            }
        )

        assertEquals(expected, output.toString())
    }

    @Test
    fun streamedImportRoundTripsMoreThanOneBatchAndSkipsDuplicates() = runTest {
        val original = (0 until 1_250).map { index ->
            event(
                uuid = "event-$index",
                title = "Title $index",
                startedAtMs = index.toLong(),
                hourOfDay = index % 24,
                listenedMs = index.toLong() * 10
            )
        }
        val document = StringWriter()
        writeBackupJson(
            writer = document,
            json = json,
            meta = BackupMetaDto(),
            playlists = emptyList(),
            filterRules = emptyList(),
            trackOverrides = emptyList(),
            trackSortKeys = emptyList(),
            userPreferences = null,
            writePlayEvents = { emit ->
                for (event in original) emit(event)
            }
        )

        val store = FakePlayEventStore()
        val firstImport = importDocument(document.toString(), store)
        assertEquals(1_250, firstImport.inserted)
        assertEquals(0, firstImport.skipped)
        assertEquals(listOf(500, 500, 250), store.batchSizes)
        assertEquals(1_250, store.byUuid.size)
        assertEquals("Title 1249", store.byUuid.getValue("event-1249").titleSnapshot)
        assertEquals(12_490L, store.byUuid.getValue("event-1249").listenedMs)
        assertEquals(1_249 % 24, store.byUuid.getValue("event-1249").hourOfDay)

        val secondImport = importDocument(document.toString(), store)
        assertEquals(0, secondImport.inserted)
        assertEquals(1_250, secondImport.skipped)
        assertEquals(1_250, store.byUuid.size)
    }

    @Test
    fun importAcceptsKeyOrderUnknownFieldsBlankUuidAndEmptyEvents() = runTest {
        val handWritten = """
            {
              "unknownTopLevel": {"nested": [1, 2, {"text": "}"}]},
              "playEvents": [
                {"eventUuid": "first", "titleSnapshot": "First", "futureField": "ignored"},
                {"eventUuid": "   ", "titleSnapshot": "Blank uuid"},
                {"eventUuid": "second", "titleSnapshot": "Second"}
              ],
              "userPreferences": null,
              "meta": {
                "format": "curetto-backup-v1.json",
                "schemaVersion": 1,
                "appVersion": "9.9.9",
                "exportedAtMs": 123
              },
              "playlists": [],
              "unknownTail": null
            }
        """.trimIndent()

        val store = FakePlayEventStore()
        val result = importDocument(handWritten, store)
        assertEquals(2, result.inserted)
        assertEquals(1, result.skipped)
        assertEquals(setOf("first", "second"), store.byUuid.keys)
        assertEquals(BACKUP_SCHEMA_VERSION, result.meta.schemaVersion)
        assertEquals("9.9.9", result.meta.appVersion)

        val emptyEvents = """
            {"meta":{"schemaVersion":1},"playEvents":[],"playlists":[]}
        """.trimIndent()
        val emptyStore = FakePlayEventStore()
        val emptyResult = importDocument(emptyEvents, emptyStore)
        assertEquals(0, emptyResult.inserted)
        assertEquals(0, emptyResult.skipped)
        assertTrue(emptyStore.byUuid.isEmpty())
        assertEquals(BACKUP_SCHEMA_VERSION, emptyResult.meta.schemaVersion)
    }

    @Test
    fun importTreatsExplicitNullCollectionsAsEmpty() = runTest {
        // Fields are deliberately out of order, include unknown members, and end with a null
        // collection so the parser must recover correctly whether null is followed by ',' or '}'.
        val handWritten = """
            {
              "playEvents": null,
              "meta": {"format": "curetto-backup-v1.json", "schemaVersion": 1},
              "unknownTopLevel": {"nested": [1, 2, {"text": "}"}]},
              "playlists": null,
              "filterRules": null,
              "trackOverrides": null,
              "userPreferences": null,
              "trackSortKeys": null
            }
        """.trimIndent()

        val store = FakePlayEventStore()
        val accumulator = PlayEventImportAccumulator(
            batchSize = 500,
            entityFor = { dto -> dto.toEntity() },
            insertBatch = { events -> store.insertAll(events) }
        )
        val imported = readBackupDocument(
            reader = StringReader(handWritten),
            json = json,
            onPlayEvent = { dto -> accumulator.add(dto) }
        )
        val (inserted, skipped) = accumulator.finish()

        assertEquals(0, inserted)
        assertEquals(0, skipped)
        assertTrue(store.batchSizes.isEmpty())
        assertTrue(store.byUuid.isEmpty())
        assertTrue(imported.playlists.isEmpty())
        assertTrue(imported.filterRules.isEmpty())
        assertTrue(imported.trackOverrides.isEmpty())
        assertTrue(imported.trackSortKeys.isEmpty())
        assertNull(imported.userPreferences)
        assertEquals(BACKUP_SCHEMA_VERSION, imported.meta.schemaVersion)
    }

    @Test
    fun importContinuesWithNonNullValuesAfterNullCollections() = runTest {
        val handWritten = """
            {
              "trackSortKeys": null,
              "filterRules": [{"name": "rule", "pattern": "value"}],
              "playEvents": null,
              "playlists": [{"playlistUuid": "playlist-1", "name": "List"}],
              "trackOverrides": [],
              "userPreferences": {"whitelistPaths": ["Music/sync/"]}
            }
        """.trimIndent()

        val events = mutableListOf<BackupPlayEventDto>()
        val imported = readBackupDocument(
            reader = StringReader(handWritten),
            json = json,
            onPlayEvent = { dto -> events.add(dto) }
        )

        assertTrue(events.isEmpty())
        assertEquals(listOf("rule"), imported.filterRules.map { it.name })
        assertEquals(listOf("playlist-1"), imported.playlists.map { it.playlistUuid })
        assertTrue(imported.trackSortKeys.isEmpty())
        assertTrue(imported.trackOverrides.isEmpty())
        assertNotNull(imported.userPreferences)
        assertEquals(listOf("Music/sync/"), imported.userPreferences?.whitelistPaths)
        // A document without a meta member defaults to schema version 1.
        assertEquals(BackupMetaDto(), imported.meta)
    }

    @Test
    fun importTreatsExplicitNullMetaAsDefault() = runTest {
        val handWritten = """
            {"meta": null, "playEvents": []}
        """.trimIndent()

        val events = mutableListOf<BackupPlayEventDto>()
        val imported = readBackupDocument(
            reader = StringReader(handWritten),
            json = json,
            onPlayEvent = { dto -> events.add(dto) }
        )

        assertTrue(events.isEmpty())
        assertEquals(BackupMetaDto(), imported.meta)
    }

    @Test
    fun validateMetaRejectsUnsupportedVersionBeforeLaterPlayEvents() = runTest {
        val handWritten = """
            {
              "meta": {"schemaVersion": 2, "appVersion": "future"},
              "playEvents": [
                {"eventUuid": "should-not-be-emitted"}
              ]
            }
        """.trimIndent()
        val seenMeta = mutableListOf<BackupMetaDto>()
        val events = mutableListOf<BackupPlayEventDto>()
        var failure: Throwable? = null
        try {
            readBackupDocument(
                reader = StringReader(handWritten),
                json = json,
                onPlayEvent = { dto -> events.add(dto) },
                validateMeta = { meta ->
                    seenMeta.add(meta)
                    require(meta.schemaVersion in 1..BACKUP_SCHEMA_VERSION) {
                        "Unsupported backup schema version: ${meta.schemaVersion}"
                    }
                }
            )
        } catch (e: Exception) {
            failure = e
        }

        assertTrue(failure is IllegalArgumentException)
        assertEquals("Unsupported backup schema version: 2", failure?.message)
        assertEquals(listOf(2), seenMeta.map { it.schemaVersion })
        assertEquals("future", seenMeta.single().appVersion)
        assertTrue(events.isEmpty())
    }

    @Test
    fun validateMetaRejectsUnsupportedVersionAfterEarlierPlayEventsWhenMetaIsLast() = runTest {
        val handWritten = """
            {
              "playEvents": [
                {"eventUuid": "before-meta"}
              ],
              "meta": {"schemaVersion": 2}
            }
        """.trimIndent()
        val eventUuids = mutableListOf<String>()
        var failure: Throwable? = null
        try {
            readBackupDocument(
                reader = StringReader(handWritten),
                json = json,
                onPlayEvent = { dto -> eventUuids.add(dto.eventUuid) },
                validateMeta = { meta ->
                    require(meta.schemaVersion in 1..BACKUP_SCHEMA_VERSION) {
                        "Unsupported backup schema version: ${meta.schemaVersion}"
                    }
                }
            )
        } catch (e: Exception) {
            failure = e
        }

        assertTrue(failure is IllegalArgumentException)
        // Events streamed before meta was seen have already reached onPlayEvent. The importer
        // runs reading and accumulator inserts in one write transaction, so validation throwing
        // here rolls those earlier inserts back.
        assertEquals(listOf("before-meta"), eventUuids)
    }

    @Test
    fun malformedJsonInsidePlayEventsThrowsAfterEarlierEventsWereStreamed() = runTest {
        val handWritten = """
            {
              "meta": {"schemaVersion": 1},
              "playEvents": [
                {"eventUuid": "first"},
                {"eventUuid": "second", "titleSnapshot":}
              ],
              "playlists": []
            }
        """.trimIndent()

        val store = FakePlayEventStore()
        val accumulator = PlayEventImportAccumulator(
            batchSize = 1,
            entityFor = { dto -> dto.toEntity() },
            insertBatch = { events -> store.insertAll(events) }
        )
        var failure: Throwable? = null
        try {
            readBackupDocument(
                reader = StringReader(handWritten),
                json = json,
                onPlayEvent = { dto -> accumulator.add(dto) }
            )
        } catch (e: Exception) {
            failure = e
        }

        assertNotNull("Malformed playEvents must fail", failure)
        // The first event was streamed and already flushed to the store. The real importer wraps
        // reading and accumulator flushing in one database.withWriteTransaction, so a failure
        // like this rolls that partial batch back instead of committing it.
        assertEquals(setOf("first"), store.byUuid.keys)
        assertEquals(listOf(1), store.batchSizes)
    }

    private suspend fun importDocument(document: String, store: FakePlayEventStore): ImportCounts {
        val accumulator = PlayEventImportAccumulator(
            batchSize = 500,
            entityFor = { dto -> dto.toEntity() },
            insertBatch = { events -> store.insertAll(events) }
        )
        val imported = readBackupDocument(
            reader = StringReader(document),
            json = json,
            onPlayEvent = { dto -> accumulator.add(dto) }
        )
        val (inserted, skipped) = accumulator.finish()
        return ImportCounts(inserted = inserted, skipped = skipped, meta = imported.meta)
    }

    private fun BackupPlayEventDto.toEntity(): PlayEventEntity = PlayEventEntity(
        eventUuid = eventUuid,
        trackFingerprint = trackFingerprint,
        semanticKey = semanticKey,
        titleSnapshot = titleSnapshot,
        albumKeySnapshot = albumKeySnapshot,
        albumNameSnapshot = albumNameSnapshot,
        artistsSnapshotJson = "[]",
        startedAtMs = startedAtMs,
        hourOfDay = hourOfDay,
        listenedMs = listenedMs,
        trackDurationMs = trackDurationMs,
        isValidPlay = isValidPlay,
        isHiRes = isHiRes,
        isManualSelection = isManualSelection,
        endReason = endReason
    )

    private fun event(
        uuid: String,
        title: String = "Title",
        startedAtMs: Long = 1L,
        hourOfDay: Int = 0,
        listenedMs: Long = 0L
    ): BackupPlayEventDto = BackupPlayEventDto(
        eventUuid = uuid,
        trackFingerprint = "fingerprint-$uuid",
        semanticKey = "semantic-$uuid",
        titleSnapshot = title,
        startedAtMs = startedAtMs,
        hourOfDay = hourOfDay,
        listenedMs = listenedMs
    )

    private data class ImportCounts(val inserted: Int, val skipped: Int, val meta: BackupMetaDto)

    /** Simulates the play_events unique UUID index and the IGNORE insert conflict strategy. */
    private class FakePlayEventStore {
        val byUuid = LinkedHashMap<String, PlayEventEntity>()
        val batchSizes = mutableListOf<Int>()

        suspend fun insertAll(events: List<PlayEventEntity>): List<Long> {
            batchSizes += events.size
            return events.map { event ->
                if (byUuid.containsKey(event.eventUuid)) {
                    -1L
                } else {
                    byUuid[event.eventUuid] = event
                    1L
                }
            }
        }
    }
}
