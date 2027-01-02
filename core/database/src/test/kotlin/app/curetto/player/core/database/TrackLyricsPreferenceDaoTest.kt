package app.curetto.player.core.database

import app.curetto.player.core.database.dao.TrackLyricsPreferenceDao
import app.curetto.player.core.database.dao.normalizeLyricsPreferenceEntity
import app.curetto.player.core.database.entity.TrackLyricsPreferenceEntity
import app.curetto.player.core.model.LyricsSelectionMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackLyricsPreferenceDaoTest {
    @Test
    fun normalizeClampsFieldsAndFixesInvalidModes() {
        val now = 1_000_000L

        assertNull(
            normalizeLyricsPreferenceEntity(
                entry = TrackLyricsPreferenceEntity(
                    trackFingerprint = "   ",
                    semanticKey = "sem",
                    selectionMode = "AUTO",
                    selectedFileName = null,
                    offsetMs = 0L,
                    updatedAtMs = 10L
                ),
                nowMs = now,
                protectNewer = true
            )
        )

        val fallback = normalizeLyricsPreferenceEntity(
            entry = TrackLyricsPreferenceEntity(
                trackFingerprint = " fp-1 ",
                semanticKey = " sem-1 ",
                selectionMode = "EXTERNAL_FILE",
                selectedFileName = "   ",
                offsetMs = 9_999_999L,
                updatedAtMs = now + 50_000L
            ),
            nowMs = now,
            protectNewer = true
        )
        assertEquals(
            TrackLyricsPreferenceEntity(
                trackFingerprint = "fp-1",
                semanticKey = "sem-1",
                selectionMode = LyricsSelectionMode.AUTO.name,
                selectedFileName = null,
                offsetMs = 3_600_000L,
                updatedAtMs = now
            ),
            fallback
        )

        val unknownMode = normalizeLyricsPreferenceEntity(
            entry = TrackLyricsPreferenceEntity(
                trackFingerprint = "fp-2",
                semanticKey = "sem-2",
                selectionMode = "LEGACY_MODE",
                selectedFileName = " track.lrc ",
                offsetMs = -9_999_999L,
                updatedAtMs = -100L
            ),
            nowMs = now,
            protectNewer = false
        )
        assertEquals(
            TrackLyricsPreferenceEntity(
                trackFingerprint = "fp-2",
                semanticKey = "sem-2",
                selectionMode = LyricsSelectionMode.AUTO.name,
                selectedFileName = "track.lrc",
                offsetMs = -3_600_000L,
                updatedAtMs = 0L
            ),
            unknownMode
        )
    }

    @Test
    fun importPreferencesReturnsZeroForEmptyOrBlankEntries() = runBlocking {
        val dao = FakeTrackLyricsPreferenceDao()

        assertEquals(0, dao.importPreferences(emptyList()))
        assertEquals(
            0,
            dao.importPreferences(
                listOf(
                    TrackLyricsPreferenceEntity(
                        trackFingerprint = "  ",
                        semanticKey = "sem",
                        selectionMode = "EMBEDDED",
                        selectedFileName = null,
                        offsetMs = 0L,
                        updatedAtMs = 1_000L
                    )
                )
            )
        )
        assertTrue(dao.upsertedEntities.isEmpty())
    }

    @Test
    fun importPreferencesClampsFutureTimestampAndProtectsNewerFingerprint() = runBlocking {
        val now = System.currentTimeMillis()
        val existing = TrackLyricsPreferenceEntity(
            trackFingerprint = "fp-1",
            semanticKey = "sem-1",
            selectionMode = LyricsSelectionMode.EMBEDDED.name,
            selectedFileName = null,
            offsetMs = 200L,
            updatedAtMs = now - 1_000L
        )
        val dao = FakeTrackLyricsPreferenceDao(listOf(existing))

        val skippedCount = dao.importPreferences(
            entries = listOf(
                existing.copy(
                    selectionMode = LyricsSelectionMode.NONE.name,
                    updatedAtMs = now - 5_000L
                )
            ),
            protectNewer = true
        )
        assertEquals(0, skippedCount)
        assertEquals(existing, dao.findByFingerprint("fp-1"))

        val updatedCount = dao.importPreferences(
            entries = listOf(
                TrackLyricsPreferenceEntity(
                    trackFingerprint = "fp-1",
                    semanticKey = "",
                    selectionMode = "EXTERNAL_FILE",
                    selectedFileName = " lyric.ttml ",
                    offsetMs = 5_000_000L,
                    updatedAtMs = now + 60_000L
                )
            ),
            protectNewer = true
        )
        assertEquals(1, updatedCount)
        val saved = dao.findByFingerprint("fp-1")!!
        assertEquals("sem-1", saved.semanticKey)
        assertEquals(LyricsSelectionMode.EXTERNAL_FILE.name, saved.selectionMode)
        assertEquals("lyric.ttml", saved.selectedFileName)
        assertEquals(3_600_000L, saved.offsetMs)
        assertTrue(saved.updatedAtMs <= System.currentTimeMillis())
    }

    @Test
    fun importPreferencesProtectsNewerSemanticKeyAcrossStoreAndBatch() = runBlocking {
        val now = System.currentTimeMillis()
        val local = TrackLyricsPreferenceEntity(
            trackFingerprint = "fp-local",
            semanticKey = "sem-1",
            selectionMode = LyricsSelectionMode.EMBEDDED.name,
            selectedFileName = null,
            offsetMs = 0L,
            updatedAtMs = now - 2_000L
        )
        val dao = FakeTrackLyricsPreferenceDao(listOf(local))

        val imported = dao.importPreferences(
            entries = listOf(
                TrackLyricsPreferenceEntity(
                    trackFingerprint = "fp-older",
                    semanticKey = "sem-1",
                    selectionMode = LyricsSelectionMode.NONE.name,
                    selectedFileName = null,
                    offsetMs = 0L,
                    updatedAtMs = now - 5_000L
                ),
                TrackLyricsPreferenceEntity(
                    trackFingerprint = "fp-newer",
                    semanticKey = "sem-1",
                    selectionMode = LyricsSelectionMode.EXTERNAL_FILE.name,
                    selectedFileName = "new.lrc",
                    offsetMs = -100L,
                    updatedAtMs = now - 500L
                ),
                TrackLyricsPreferenceEntity(
                    trackFingerprint = "fp-stale-in-batch",
                    semanticKey = "sem-1",
                    selectionMode = LyricsSelectionMode.NONE.name,
                    selectedFileName = null,
                    offsetMs = 0L,
                    updatedAtMs = now - 1_000L
                )
            ),
            protectNewer = true
        )

        assertEquals(1, imported)
        assertEquals(listOf("fp-newer"), dao.upsertedEntities.map { it.trackFingerprint })
        assertEquals(local, dao.findByFingerprint("fp-local"))
        assertNull(dao.findByFingerprint("fp-older"))
        assertNull(dao.findByFingerprint("fp-stale-in-batch"))
    }

    @Test
    fun importPreferencesWithProtectNewerFalseOverwritesNewerRow() = runBlocking {
        val now = System.currentTimeMillis()
        val local = TrackLyricsPreferenceEntity(
            trackFingerprint = "fp-1",
            semanticKey = "sem-1",
            selectionMode = LyricsSelectionMode.EMBEDDED.name,
            selectedFileName = null,
            offsetMs = 0L,
            updatedAtMs = now + 60_000L
        )
        val dao = FakeTrackLyricsPreferenceDao(listOf(local))

        val imported = dao.importPreferences(
            entries = listOf(
                TrackLyricsPreferenceEntity(
                    trackFingerprint = "fp-1",
                    semanticKey = "sem-1",
                    selectionMode = "NONE",
                    selectedFileName = null,
                    offsetMs = -4_000_000L,
                    updatedAtMs = -10L
                )
            ),
            protectNewer = false
        )

        assertEquals(1, imported)
        val saved = dao.findByFingerprint("fp-1")!!
        assertEquals(LyricsSelectionMode.NONE.name, saved.selectionMode)
        assertEquals(-3_600_000L, saved.offsetMs)
        assertEquals(0L, saved.updatedAtMs)
    }

    private class FakeTrackLyricsPreferenceDao(
        initialRows: List<TrackLyricsPreferenceEntity> = emptyList()
    ) : TrackLyricsPreferenceDao() {
        private val rows = initialRows.associateBy { it.trackFingerprint }.toMutableMap()
        private val flow = MutableStateFlow(rows.values.toList())
        val upsertedEntities = ArrayList<TrackLyricsPreferenceEntity>()

        override fun observeAll(): Flow<List<TrackLyricsPreferenceEntity>> = flow

        override suspend fun getAll(): List<TrackLyricsPreferenceEntity> = rows.values.toList()

        override suspend fun findByFingerprint(fingerprint: String): TrackLyricsPreferenceEntity? =
            rows[fingerprint]

        override suspend fun findByFingerprints(
            fingerprints: List<String>
        ): List<TrackLyricsPreferenceEntity> = fingerprints.mapNotNull { rows[it] }

        override suspend fun findBySemanticKey(semanticKey: String): TrackLyricsPreferenceEntity? =
            rows.values
                .filter { it.semanticKey == semanticKey }
                .maxByOrNull { it.updatedAtMs }

        override suspend fun upsert(entity: TrackLyricsPreferenceEntity) {
            rows[entity.trackFingerprint] = entity
            upsertedEntities.add(entity)
            flow.value = rows.values.toList()
        }

        override suspend fun upsertAll(entities: List<TrackLyricsPreferenceEntity>) {
            for (entity in entities) {
                rows[entity.trackFingerprint] = entity
                upsertedEntities.add(entity)
            }
            flow.value = rows.values.toList()
        }

        override suspend fun deleteByFingerprint(fingerprint: String) {
            rows.remove(fingerprint)
            flow.value = rows.values.toList()
        }

        override suspend fun deleteAll() {
            rows.clear()
            flow.value = emptyList()
        }
    }
}
