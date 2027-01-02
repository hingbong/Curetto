package app.curetto.player.core.scanner

import app.curetto.player.core.database.entity.PlayEventEntity
import app.curetto.player.core.model.ImportResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStreamWriter
import java.io.StringWriter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupRepositoryImplTest {
    private val json = backupJson()

    @Test
    fun reportsUnusableFoldersWithoutRequestingAScan() {
        val result = ImportResult(1, 2, 3, 4, 5)
        val kept = result.withRestoredFolders(listOf("../"), false, true)
        assertEquals(result.copy(preferencesApplied = false), kept)
    }

    @Test
    fun keepsLocalFoldersWhenTheBackupOmitsThem() {
        val result = ImportResult(1, 2, 3, 4, 5)
        for (text in listOf("{}", """{"whitelistPaths":[]}""")) {
            val dto = json.decodeFromString(BackupUserPreferencesDto.serializer(), text)
            assertEquals(result, result.withRestoredFolders(dto.whitelistPaths, false, true))
        }
    }

    @Test
    fun requestsAScanOnlyForChangedFolders() {
        val result = ImportResult(1, 2, 3, 4, 5)
        val folders = listOf("Music/")
        assertEquals(result, result.withRestoredFolders(folders, true, false))
        assertTrue(result.withRestoredFolders(folders, true, true).whitelistChanged)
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
            ),
            trackLyricsPreferences = listOf(
                BackupTrackLyricsPreferenceDto(
                    trackFingerprint = "fingerprint",
                    semanticKey = "semantic",
                    selectionMode = "EXTERNAL_FILE",
                    selectedFileName = "song.lrc",
                    offsetMs = -250L,
                    updatedAtMs = 11L
                )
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
            trackLyricsPreferences = backup.trackLyricsPreferences,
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
    fun streamingImportRoundTripsEveryNonEventFieldAndEventOrder() = runTest {
        val events = (0 until 650).map { index ->
            event(
                uuid = "event-$index",
                title = "Title $index 日本語 \"quoted\"",
                startedAtMs = 1_000L + index,
                hourOfDay = index % 24,
                listenedMs = index * 1_000L
            )
        }
        val playlists = listOf(
            BackupPlaylistDto(
                playlistUuid = "p-1",
                name = "First list",
                updatedAtMs = 123L,
                entries = listOf(
                    BackupPlaylistEntryDto(
                        position = 0,
                        trackFingerprint = "fp-1",
                        semanticKey = "sk-1",
                        titleSnapshot = "T1",
                        artistSnapshot = "A1"
                    )
                )
            ),
            BackupPlaylistDto(playlistUuid = "p-2", name = "Empty list", updatedAtMs = 456L)
        )
        val rules = listOf(
            BackupFilterRuleDto(name = "rule-1", pattern = "pat-1", maxDurationSec = 90),
            BackupFilterRuleDto(name = "rule-2", pattern = "pat-2", isEnabled = false)
        )
        val overrides = listOf(
            BackupTrackOverrideDto(trackFingerprint = "fp-1", isForceIncluded = true)
        )
        val sortKeys = listOf(
            BackupTrackSortKeyDto(
                trackFingerprint = "fp-1",
                semanticKey = "sk-1",
                titleSortKey = "title-key",
                artistSortKey = null,
                updatedAtMs = 777L
            )
        )
        val preferences = BackupUserPreferencesDto(
            whitelistPaths = listOf("Music/sync/", "Music/podcasts/"),
            audioOffloading = false,
            trackSortField = "ARTIST",
            trackSortDirection = "DESCENDING"
        )
        val meta = BackupMetaDto(
            format = BACKUP_FORMAT,
            schemaVersion = BACKUP_SCHEMA_VERSION,
            appVersion = "3.2.1",
            exportedAtMs = 99L
        )
        val document = StringWriter()
        writeBackupJson(
            writer = document,
            json = json,
            meta = meta,
            playlists = playlists,
            filterRules = rules,
            trackOverrides = overrides,
            trackSortKeys = sortKeys,
            userPreferences = preferences,
            writePlayEvents = { emit ->
                for (event in events) emit(event)
            }
        )

        val (header, decodedEvents) = readStreaming(document.toString())

        assertEquals(meta, header.meta)
        assertEquals(events, decodedEvents)
        assertEquals(playlists, header.playlists)
        assertEquals(rules, header.filterRules)
        assertEquals(overrides, header.trackOverrides)
        assertEquals(sortKeys, header.trackSortKeys)
        assertEquals(preferences, header.userPreferences)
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
    fun duplicateUuidsWithinAndAcrossStreamBatchesAreSkipped() = runTest {
        val events = buildList {
            for (index in 0 until 600) add(event(uuid = "event-$index"))
            // Same uuid repeated consecutively (caught inside one accumulator batch) plus ids from
            // an earlier batch (caught by the store's unique index), plus one blank uuid.
            repeat(50) { add(event(uuid = "event-10")) }
            repeat(50) { add(event(uuid = "event-${it % 100}")) }
            add(event(uuid = "   "))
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
                for (event in events) emit(event)
            }
        )

        val store = FakePlayEventStore()
        val result = importDocument(document.toString(), store)
        assertEquals(600, result.inserted)
        assertEquals(101, result.skipped)
        assertEquals(600, store.byUuid.size)
    }

    @Test
    fun importTreatsExplicitNullCollectionsAsEmpty() = runTest {
        // Fields are deliberately out of order, include unknown members, and end with a null
        // collection so the decoder must recover correctly whether null is followed by ',' or '}'.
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

        val (imported, playEvents) = readStreaming(handWritten)

        assertTrue(playEvents.isEmpty())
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

        val (imported, playEvents) = readStreaming(handWritten)

        assertTrue(playEvents.isEmpty())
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

        val (imported, playEvents) = readStreaming(handWritten)

        assertTrue(playEvents.isEmpty())
        assertEquals(BackupMetaDto(), imported.meta)
    }

    @Test
    fun legacyDocumentWithoutMetaIsAccepted() = runTest {
        // Real exports from the first release carry no meta member at all.
        val legacy = """
            {"playEvents":[{"eventUuid":"legacy-1"}],"playlists":[],"trackSortKeys":[]}
        """.trimIndent()

        val store = FakePlayEventStore()
        val result = importDocument(legacy, store)
        assertEquals(1, result.inserted)
        assertEquals(0, result.skipped)
        assertEquals(BackupMetaDto(), result.meta)
    }

    @Test
    fun legacyDocumentWithoutTrackLyricsPreferencesDefaultsToEmpty() = runTest {
        val legacy = """
            {
              "meta": {"format": "curetto-backup-v1.json", "schemaVersion": 1},
              "playEvents": [],
              "playlists": []
            }
        """.trimIndent()

        val (header, _) = readStreaming(legacy)
        assertTrue(header.trackLyricsPreferences.isEmpty())

        val withPrefs = """
            {
              "meta": {"format": "curetto-backup-v1.json", "schemaVersion": 1},
              "trackLyricsPreferences": [
                {
                  "trackFingerprint": "fp-1",
                  "semanticKey": "sk-1",
                  "selectionMode": "EXTERNAL_FILE",
                  "selectedFileName": "song.lrc",
                  "offsetMs": 300,
                  "updatedAtMs": 99
                }
              ]
            }
        """.trimIndent()
        val (roundTripped, _) = readStreaming(withPrefs)
        assertEquals(
            listOf(
                BackupTrackLyricsPreferenceDto(
                    trackFingerprint = "fp-1",
                    semanticKey = "sk-1",
                    selectionMode = "EXTERNAL_FILE",
                    selectedFileName = "song.lrc",
                    offsetMs = 300L,
                    updatedAtMs = 99L
                )
            ),
            roundTripped.trackLyricsPreferences
        )
    }

    @Test
    fun documentWithoutMembersIsRejected() = runTest {
        for (document in listOf("{}", "  {  }  ", "\n{\n}\n")) {
            val failure = readFailure(document)
            assertNotNull("An empty document must not restore: $document", failure)
            assertTrue(failure is IOException)
            assertEquals("Backup document has no members", failure?.message)
        }
    }

    @Test
    fun documentWithOnlyUnknownMembersIsRejected() = runTest {
        val failure = readFailure("""{"unknown":1}""")
        assertNotNull("An unrelated JSON document must not restore", failure)
        assertTrue(failure is IOException)
        assertEquals("Backup document contains no recognized members", failure?.message)
    }

    @Test
    fun trailingDataAfterTheDocumentIsRejected() = runTest {
        val failure = readFailure("""{"meta":{}} {"meta":{}}""")
        assertNotNull("Trailing data must be rejected", failure)
    }

    @Test
    fun truncatedDocumentIsRejected() = runTest {
        assertNotNull(readFailure("""{"meta":{}"""))
        assertNotNull(readFailure("""{"playEvents":[{"eventUuid":"a"}"""))
        assertNotNull(readFailure("""{"playlists":[{"playlistUuid":"a"}"""))
    }

    @Test
    fun mismatchedBracketIsRejected() = runTest {
        assertNotNull(readFailure("""{"meta":{}}]"""))
        assertNotNull(readFailure("""{"playlists":[{"playlistUuid":"a"}}"""))
    }

    @Test
    fun malformedPlayEventIsRejected() = runTest {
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

        assertNotNull("Malformed playEvents must fail", readFailure(handWritten))
    }

    @Test
    fun overCapPlayEventCountIsRejected() = runTest {
        val document = json.encodeToString(
            BackupFileDto.serializer(),
            BackupFileDto(playEvents = (0 until 3).map { event(uuid = "event-$it") })
        )
        val failure = readFailure(document, maxPlayEvents = 2)
        assertTrue(failure is IOException)
        assertEquals("Backup exceeds the supported maximum of 2 play events", failure?.message)

        // With maxPlayEvents = 3 the fourth event is rejected immediately, before its batch ships.
        val fourEvents = """{"playEvents":[
            {"eventUuid":"e1"},{"eventUuid":"e2"},{"eventUuid":"e3"},{"eventUuid":"e4"}
        ]}"""
        val delivered = mutableListOf<BackupPlayEventDto>()
        val fourFailure = runCatching {
            readBackupDocumentStreaming(
                stream = stream(fourEvents),
                json = json,
                maxPlayEvents = 3,
                onPlayEvents = { batch -> delivered.addAll(batch) }
            )
        }.exceptionOrNull()
        assertTrue(fourFailure is IOException)
        assertEquals("Backup exceeds the supported maximum of 3 play events", fourFailure?.message)
        assertTrue(delivered.size <= 3)
    }

    @Test
    fun overCapPlaylistCountIsRejected() = runTest {
        val playlists = (0 until 10_001).map { BackupPlaylistDto(playlistUuid = "playlist-$it") }
        val document = """{"playlists":${
            json.encodeToString(ListSerializer(BackupPlaylistDto.serializer()), playlists)
        }}"""

        val failure = readFailure(document)
        assertTrue(failure is IOException)
        assertEquals(
            "Backup playlists exceed the supported maximum of 10000",
            failure?.message
        )
    }

    @Test
    fun overCapPlaylistEntryCountIsRejected() = runTest {
        val entries = (0 until 100_001).map { BackupPlaylistEntryDto(position = it) }
        val playlist = BackupPlaylistDto(playlistUuid = "playlist-1", entries = entries)
        val document = """{"playlists":${
            json.encodeToString(ListSerializer(BackupPlaylistDto.serializer()), listOf(playlist))
        }}"""

        val failure = readFailure(document)
        assertTrue(failure is IOException)
        assertEquals(
            "Backup playlist entries exceed the supported maximum of 100000",
            failure?.message
        )
    }

    @Test
    fun overCapPlayEventValueIsRejected() = runTest {
        val oversized = "x".repeat((1 shl 20) + 1)
        val document = """{"playEvents":[{"eventUuid":"a","titleSnapshot":"$oversized"}]}"""

        val failure = readFailure(document)
        assertTrue(failure is IOException)
        assertEquals("Backup value exceeds the supported maximum size", failure?.message)
    }

    @Test
    fun overCapArtistSnapshotCharactersAreRejectedBeforeBatchDelivery() = runTest {
        val artist = "y".repeat((1 shl 20) + 1)
        val document = """{"playEvents":[{"eventUuid":"a","artistsSnapshot":["$artist"]}]}"""
        var deliveredCount = 0
        val failure = runCatching {
            readBackupDocumentStreaming(
                stream = stream(document),
                json = json,
                onPlayEvents = { batch -> deliveredCount += batch.size }
            )
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertEquals("Backup value exceeds the supported maximum size", failure?.message)
        assertEquals(0, deliveredCount)
    }

    @Test
    fun validateMetaRejectsUnsupportedSchemaVersion() = runTest {
        val handWritten = """
            {
              "meta": {"schemaVersion": 2, "appVersion": "future"},
              "playEvents": [{"eventUuid": "should-not-be-imported"}]
            }
        """.trimIndent()
        var deliveredCount = 0

        val failure = runCatching {
            readBackupDocumentStreaming(
                stream = stream(handWritten),
                json = json,
                validateMeta = { meta ->
                    require(meta.schemaVersion in 1..BACKUP_SCHEMA_VERSION) {
                        "Unsupported backup schema version: ${meta.schemaVersion}"
                    }
                },
                onPlayEvents = { batch -> deliveredCount += batch.size }
            )
        }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertEquals("Unsupported backup schema version: 2", failure?.message)
        // Meta comes before playEvents, so it fails before a single event is decoded or delivered.
        assertEquals(0, deliveredCount)
    }

    @Test
    fun validateMetaRejectsUnsupportedFormat() = runTest {
        val handWritten = """{"meta": {"format": "some-other-app.json", "schemaVersion": 1}}"""

        val failure = runCatching {
            readBackupDocumentStreaming(
                stream = stream(handWritten),
                json = json,
                validateMeta = { meta ->
                    require(meta.format == BACKUP_FORMAT) {
                        "Unsupported backup format: ${meta.format}"
                    }
                }
            )
        }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertEquals("Unsupported backup format: some-other-app.json", failure?.message)
    }

    @Test
    fun consumerFailureStopsReadingLongBeforeEndOfLargeEventStream() = runTest {
        val output = ByteArrayOutputStream()
        writeBackupJson(
            writer = OutputStreamWriter(output, Charsets.UTF_8),
            json = json,
            meta = BackupMetaDto(),
            playlists = emptyList(),
            filterRules = emptyList(),
            trackOverrides = emptyList(),
            trackSortKeys = emptyList(),
            userPreferences = null,
            writePlayEvents = { emit ->
                for (index in 0 until 50_000) {
                    emit(
                        event(
                            uuid = "event-$index",
                            title = "Title $index with enough text to make a sizeable stream"
                        )
                    )
                }
            }
        )
        val bytes = output.toByteArray()
        val counting = CountingInputStream(ByteArrayInputStream(bytes))
        var batchesConsumed = 0
        var eventsConsumed = 0

        val failure = runCatching {
            readBackupDocumentStreaming(
                stream = counting,
                json = json,
                onPlayEvents = { batch ->
                    batchesConsumed++
                    eventsConsumed += batch.size
                    if (batchesConsumed == 2) throw IOException("consumer stopped on batch 2")
                }
            )
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertEquals("consumer stopped on batch 2", failure?.message)
        assertEquals(2, batchesConsumed)
        assertEquals(1_000, eventsConsumed)
        assertTrue(counting.bytesRead > 0)
        assertTrue(
            "Expected producer to stop well before EOF: " +
                "read ${counting.bytesRead} of ${bytes.size}",
            counting.bytesRead < bytes.size / 2
        )
    }

    @Test
    fun lateInvalidMetaRollsBackEarlierStreamedBatchesInSimulatedTransaction() = runTest {
        val events = (0 until 1_250).map { index -> event(uuid = "event-$index") }
        // meta deliberately comes after playEvents and playlists.
        val document = """{"playEvents":${
            json.encodeToString(ListSerializer(BackupPlayEventDto.serializer()), events)
        },"playlists":[{"playlistUuid":"p-1","name":"P1"}],"meta":{"schemaVersion":2}}"""

        val committedStore = FakePlayEventStore()
        val stagedStore = FakePlayEventStore()
        val deliveredEvents = mutableListOf<BackupPlayEventDto>()
        val firstBatchDelivered = CountDownLatch(1)
        var completed = false
        val failure = try {
            runStreamedTransactionLikeImport(
                document = document,
                store = stagedStore,
                validateMeta = { meta ->
                    if (meta.schemaVersion !in 1..BACKUP_SCHEMA_VERSION) {
                        // Guarantee one batch reached the consumer before the producer closes the
                        // channel with an error; closing with a cause drops buffered batches.
                        firstBatchDelivered.await(5, TimeUnit.SECONDS)
                    }
                    require(meta.schemaVersion in 1..BACKUP_SCHEMA_VERSION) {
                        "Unsupported backup schema version: ${meta.schemaVersion}"
                    }
                },
                onBatchDelivered = { batch ->
                    deliveredEvents.addAll(batch)
                    firstBatchDelivered.countDown()
                }
            )
            completed = true
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Simulated rollback: staged tables are discarded, never copied to committed state.
            e
        }

        assertFalse("Late meta failure must abort the transaction", completed)
        assertTrue(failure is IllegalArgumentException)
        assertEquals("Unsupported backup schema version: 2", failure?.message)
        assertTrue(
            "First streamed batch must precede the meta failure",
            deliveredEvents.size >= 500
        )
        assertTrue(deliveredEvents.size <= events.size)
        assertTrue(stagedStore.batchSizes.all { it == 500 })
        assertTrue(
            "Committed store must stay empty after rollback",
            committedStore.byUuid.isEmpty()
        )
    }

    @Test
    fun trailingGarbageAfterAllEventsRollsBackSimulatedTransaction() = runTest {
        val events = (0 until 1_200).map { index -> event(uuid = "event-$index") }
        val document = """{"meta":{"schemaVersion":1},"playEvents":${
            json.encodeToString(ListSerializer(BackupPlayEventDto.serializer()), events)
        },"playlists":[]} this-is-trailing-garbage"""

        val committedStore = FakePlayEventStore()
        val stagedStore = FakePlayEventStore()
        var failure: Throwable? = null
        try {
            runStreamedTransactionLikeImport(document = document, store = stagedStore)
            committedStore.byUuid.putAll(stagedStore.byUuid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e
        }

        assertNotNull("Trailing garbage after valid events must fail", failure)
        assertTrue(failure is IllegalArgumentException)
        // How many full batches consumer staged before producer closed the channel with the EOF
        // error depends on scheduling; only full 500-event batches flush, and none of the staged
        // writes may reach the committed store.
        assertTrue(stagedStore.batchSizes.all { it == 500 })
        assertEquals(stagedStore.batchSizes.sum(), stagedStore.byUuid.size)
        assertTrue(stagedStore.byUuid.size <= events.size)
        assertTrue(committedStore.byUuid.isEmpty())
    }

    @Test
    fun consumerDatabaseFailureCancelsProducerWithoutDeadlock() = runTest {
        val events = (0 until 20_000).map { index -> event(uuid = "event-$index") }
        val document = """{"playEvents":${
            json.encodeToString(ListSerializer(BackupPlayEventDto.serializer()), events)
        }}"""
        val stagedStore = FakePlayEventStore()
        val committedStore = FakePlayEventStore()
        var failure: Throwable? = null
        var insertedIntoStaged = 0

        try {
            readBackupDocumentStreaming(
                stream = stream(document),
                json = json,
                onPlayEvents = { batch ->
                    insertedIntoStaged += batch.size
                    if (insertedIntoStaged > 500) throw IOException("simulated DB write failure")
                    for (event in batch) stagedStore.byUuid[event.eventUuid] = event.toEntity()
                }
            )
            committedStore.byUuid.putAll(stagedStore.byUuid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e
        }

        assertTrue(failure is IOException)
        assertEquals("simulated DB write failure", failure?.message)
        assertTrue("Consumer must fail early, not after all events", insertedIntoStaged <= 2_500)
        assertTrue("Simulated transaction rolled back", committedStore.byUuid.isEmpty())
    }

    @Test
    fun whitelistPathsDefaultsToEmptyWhenOmittedOrNull() = runTest {
        val omitted = """{"userPreferences":{"audioOffloading":false}}"""
        val (omittedHeader, _) = readStreaming(omitted)
        assertEquals(emptyList<String>(), omittedHeader.userPreferences?.whitelistPaths)
        assertEquals(false, omittedHeader.userPreferences?.audioOffloading)

        val explicitNull = """{"userPreferences":{"whitelistPaths":null}}"""
        val (nullHeader, _) = readStreaming(explicitNull)
        assertEquals(emptyList<String>(), nullHeader.userPreferences?.whitelistPaths)

        val explicitEmpty = """{"userPreferences":{"whitelistPaths":[]}}"""
        val (emptyHeader, _) = readStreaming(explicitEmpty)
        assertEquals(emptyList<String>(), emptyHeader.userPreferences?.whitelistPaths)

        // Omitted userPreferences remains null so the importer leaves all preferences untouched.
        val (noPrefsHeader, _) = readStreaming("""{"playEvents":[]}""")
        assertNull(noPrefsHeader.userPreferences)

        assertEquals(emptyList<String>(), BackupUserPreferencesDto().whitelistPaths)
    }

    @Test
    fun nonEmptyWhitelistSurvivesExportAndStreamingImport() = runTest {
        val preferences = BackupUserPreferencesDto(
            whitelistPaths = listOf("Music/sync/", "Music/podcasts/")
        )
        val document = StringWriter()
        writeBackupJson(
            writer = document,
            json = json,
            meta = BackupMetaDto(),
            playlists = emptyList(),
            filterRules = emptyList(),
            trackOverrides = emptyList(),
            trackSortKeys = emptyList(),
            userPreferences = preferences,
            writePlayEvents = {}
        )
        val exportedJson = document.toString()
        assertTrue(
            exportedJson.contains("\"whitelistPaths\":[\"Music/sync/\",\"Music/podcasts/\"]")
        )

        val (header, _) = readStreaming(exportedJson)
        assertEquals(preferences, header.userPreferences)
        assertEquals(
            listOf("Music/sync/", "Music/podcasts/"),
            header.userPreferences?.whitelistPaths
        )
    }

    @Test
    fun totalPlaylistEntriesCapIsEnforcedAcrossPlaylists() = runTest {
        val playlists = (0 until 4).map { index ->
            BackupPlaylistDto(
                playlistUuid = "playlist-$index",
                entries = (0 until 3).map { position ->
                    BackupPlaylistEntryDto(position = position)
                }
            )
        }
        // Each playlist stays within maxPlaylistEntries = 3, and 12 == total cap is accepted.
        checkPlaylistsLimits(
            playlists = playlists,
            maxPlaylists = 4,
            maxPlaylistEntries = 3,
            maxTotalPlaylistEntries = 12
        )

        val helperFailure = runCatching {
            checkPlaylistsLimits(
                playlists = playlists,
                maxPlaylists = 4,
                maxPlaylistEntries = 3,
                maxTotalPlaylistEntries = 10
            )
        }.exceptionOrNull()
        assertTrue(helperFailure is IOException)
        assertEquals(
            "Backup total playlist entries exceed the supported maximum of 10",
            helperFailure?.message
        )

        // Per-playlist cap is still enforced independently when total is below its cap.
        val perListFailure = runCatching {
            checkPlaylistsLimits(
                playlists = playlists,
                maxPlaylists = 4,
                maxPlaylistEntries = 2,
                maxTotalPlaylistEntries = 100
            )
        }.exceptionOrNull()
        assertTrue(perListFailure is IOException)
        assertEquals(
            "Backup playlist entries exceed the supported maximum of 2",
            perListFailure?.message
        )

        // End-to-end through the streaming reader with a small injected total cap.
        val document = """{"playlists":${
            json.encodeToString(ListSerializer(BackupPlaylistDto.serializer()), playlists)
        }}"""
        val streamFailure = runCatching {
            readStreaming(document, maxTotalPlaylistEntries = 10)
        }.exceptionOrNull()
        assertTrue(streamFailure is IOException)
        assertEquals(
            "Backup total playlist entries exceed the supported maximum of 10",
            streamFailure?.message
        )
    }

    private suspend fun runStreamedTransactionLikeImport(
        document: String,
        store: FakePlayEventStore,
        validateMeta: (BackupMetaDto) -> Unit = {},
        onBatchDelivered: (List<BackupPlayEventDto>) -> Unit = {}
    ) {
        val accumulator = PlayEventImportAccumulator(
            batchSize = 500,
            entityFor = { dto -> dto.toEntity() },
            insertBatch = { events -> store.insertAll(events) }
        )
        readBackupDocumentStreaming(
            stream = stream(document),
            json = json,
            validateMeta = validateMeta,
            onPlayEvents = { batch ->
                onBatchDelivered(batch)
                for (event in batch) accumulator.add(event)
            }
        )
        accumulator.finish()
    }

    private fun stream(document: String): InputStream =
        ByteArrayInputStream(document.toByteArray(Charsets.UTF_8))

    private suspend fun readStreaming(
        document: String,
        maxPlayEvents: Int = MAX_IMPORT_PLAY_EVENTS,
        maxTotalPlaylistEntries: Int = MAX_TOTAL_PLAYLIST_ENTRIES
    ): Pair<BackupImportHeader, List<BackupPlayEventDto>> {
        val events = ArrayList<BackupPlayEventDto>()
        val header = readBackupDocumentStreaming(
            stream = stream(document),
            json = json,
            maxPlayEvents = maxPlayEvents,
            maxTotalPlaylistEntries = maxTotalPlaylistEntries,
            onPlayEvents = { batch -> events.addAll(batch) }
        )
        return header to events
    }

    private suspend fun readFailure(
        document: String,
        maxPlayEvents: Int = MAX_IMPORT_PLAY_EVENTS
    ): Throwable? = runCatching {
        readBackupDocumentStreaming(
            stream = stream(document),
            json = json,
            maxPlayEvents = maxPlayEvents
        )
    }.exceptionOrNull()

    private suspend fun importDocument(
        document: String,
        store: FakePlayEventStore,
        maxPlayEvents: Int = MAX_IMPORT_PLAY_EVENTS
    ): ImportCounts {
        val accumulator = PlayEventImportAccumulator(
            batchSize = 500,
            entityFor = { dto -> dto.toEntity() },
            insertBatch = { events -> store.insertAll(events) }
        )
        val header = readBackupDocumentStreaming(
            stream = stream(document),
            json = json,
            maxPlayEvents = maxPlayEvents,
            onPlayEvents = { batch ->
                for (event in batch) accumulator.add(event)
            }
        )
        val (inserted, skipped) = accumulator.finish()
        return ImportCounts(inserted = inserted, skipped = skipped, meta = header.meta)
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

    private class CountingInputStream(private val delegate: InputStream) : InputStream() {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val value = delegate.read()
            if (value >= 0) bytesRead++
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = delegate.read(buffer, offset, length)
            if (count > 0) bytesRead += count
            return count
        }
    }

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
