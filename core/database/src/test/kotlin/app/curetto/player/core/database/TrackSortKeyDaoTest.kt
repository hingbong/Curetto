package app.curetto.player.core.database

import app.curetto.player.core.database.dao.TrackSortKeyDao
import app.curetto.player.core.database.entity.TrackSortKeyEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackSortKeyDaoTest {
    @Test
    fun newerFallbackKeepsTheLocalReading() = runBlocking {
        val local = TrackSortKeyEntity("local", "song", "かな", null, 1L)
        val dao = FakeTrackSortKeyDao(listOf(local))
        val backup = TrackSortKeyEntity("other", "song", "べつ", "ひと", 2L)

        dao.upsertAndSyncTracks(listOf(backup), protectNewer = true)

        assertEquals(local, dao.findByFingerprint("local"))
        assertEquals(backup, dao.findByFingerprint("other"))
        assertEquals(listOf("song"), dao.semanticUpdates)
    }

    @Test
    fun protectNewerBlocksSemanticOlderEntryBeforeUpsertAndTrackUpdates() = runBlocking {
        val now = System.currentTimeMillis()
        val dao = FakeTrackSortKeyDao(
            initialRows = listOf(
                TrackSortKeyEntity(
                    trackFingerprint = "fp-local",
                    semanticKey = "sem-1",
                    titleSortKey = "あたらしい",
                    artistSortKey = "あーてぃすと",
                    updatedAtMs = now - 1_000L
                )
            )
        )

        val result = dao.upsertAndSyncTracks(
            entries = listOf(
                TrackSortKeyEntity(
                    trackFingerprint = "fp-backup",
                    semanticKey = "sem-1",
                    titleSortKey = "ふるい",
                    artistSortKey = "ふるいあーてぃすと",
                    updatedAtMs = now - 5_000L
                )
            ),
            protectNewer = true
        )

        assertEquals(0, result.updatedCount)
        assertEquals(0, result.notFoundCount)
        assertTrue(dao.upsertedEntities.isEmpty())
        assertTrue(dao.fingerprintUpdates.isEmpty())
        assertTrue(dao.semanticUpdates.isEmpty())
    }

    @Test
    fun protectNewerAllowsSemanticNewerEntryAndUpserts() = runBlocking {
        val now = System.currentTimeMillis()
        val dao = FakeTrackSortKeyDao(
            initialRows = listOf(
                TrackSortKeyEntity(
                    trackFingerprint = "fp-local",
                    semanticKey = "sem-1",
                    titleSortKey = "ふるい",
                    artistSortKey = null,
                    updatedAtMs = now - 5_000L
                )
            ),
            semanticAffected = 1
        )

        val result = dao.upsertAndSyncTracks(
            entries = listOf(
                TrackSortKeyEntity(
                    trackFingerprint = "fp-backup",
                    semanticKey = "sem-1",
                    titleSortKey = "あたらしい",
                    artistSortKey = null,
                    updatedAtMs = now - 1_000L
                )
            ),
            protectNewer = true
        )

        assertEquals(1, result.updatedCount)
        assertEquals(0, result.notFoundCount)
        assertEquals(listOf("fp-backup"), dao.upsertedEntities.map { it.trackFingerprint })
        assertEquals(listOf("fp-backup"), dao.fingerprintUpdates)
        assertEquals(listOf("sem-1"), dao.semanticUpdates)
    }

    @Test
    fun protectNewerBlocksOlderEntryInSameBatchWithSameSemanticKey() = runBlocking {
        val now = System.currentTimeMillis()
        val dao = FakeTrackSortKeyDao(fingerprintAffected = 1)

        val result = dao.upsertAndSyncTracks(
            entries = listOf(
                TrackSortKeyEntity(
                    trackFingerprint = "fp-new",
                    semanticKey = "sem-1",
                    titleSortKey = "あたらしい",
                    artistSortKey = null,
                    updatedAtMs = now - 1_000L
                ),
                TrackSortKeyEntity(
                    trackFingerprint = "fp-old",
                    semanticKey = "sem-1",
                    titleSortKey = "ふるい",
                    artistSortKey = null,
                    updatedAtMs = now - 5_000L
                )
            ),
            protectNewer = true
        )

        assertEquals(1, result.updatedCount)
        assertEquals(0, result.notFoundCount)
        assertEquals(listOf("fp-new"), dao.upsertedEntities.map { it.trackFingerprint })
        assertEquals(listOf("fp-new"), dao.fingerprintUpdates)
        assertTrue(dao.semanticUpdates.isEmpty())
    }

    @Test
    fun protectNewerFalseAlwaysOverwritesEvenWhenStoredRowIsNewer() = runBlocking {
        val now = System.currentTimeMillis()
        val dao = FakeTrackSortKeyDao(
            initialRows = listOf(
                TrackSortKeyEntity(
                    trackFingerprint = "fp-local",
                    semanticKey = "sem-1",
                    titleSortKey = "あたらしい",
                    artistSortKey = null,
                    updatedAtMs = now + 60_000L
                )
            ),
            semanticAffected = 1
        )

        val result = dao.upsertAndSyncTracks(
            entries = listOf(
                TrackSortKeyEntity(
                    trackFingerprint = "fp-backup",
                    semanticKey = "sem-1",
                    titleSortKey = "うわがき",
                    artistSortKey = null,
                    updatedAtMs = now - 5_000L
                )
            ),
            protectNewer = false
        )

        assertEquals(1, result.updatedCount)
        assertEquals(0, result.notFoundCount)
        assertEquals(listOf("fp-backup"), dao.upsertedEntities.map { it.trackFingerprint })
        assertEquals(listOf("fp-backup"), dao.fingerprintUpdates)
        assertEquals(listOf("sem-1"), dao.semanticUpdates)
    }

    private class FakeTrackSortKeyDao(
        initialRows: List<TrackSortKeyEntity> = emptyList(),
        private val fingerprintAffected: Int = 0,
        private val semanticAffected: Int = 0
    ) : TrackSortKeyDao() {
        private val rows = initialRows.associateBy { it.trackFingerprint }.toMutableMap()
        val upsertedEntities = ArrayList<TrackSortKeyEntity>()
        val fingerprintUpdates = ArrayList<String>()
        val semanticUpdates = ArrayList<String>()

        override suspend fun getAll(): List<TrackSortKeyEntity> = rows.values.toList()

        override suspend fun findByFingerprint(fingerprint: String): TrackSortKeyEntity? =
            rows[fingerprint]

        override suspend fun findByFingerprints(
            fingerprints: List<String>
        ): List<TrackSortKeyEntity> = fingerprints.mapNotNull { rows[it] }

        override suspend fun findBySemanticKey(semanticKey: String): TrackSortKeyEntity? =
            rows.values
                .filter { it.semanticKey == semanticKey }
                .maxByOrNull { it.updatedAtMs }

        override suspend fun upsert(entity: TrackSortKeyEntity) {
            rows[entity.trackFingerprint] = entity
            upsertedEntities.add(entity)
        }

        override suspend fun upsertAll(entities: List<TrackSortKeyEntity>) {
            for (entity in entities) {
                rows[entity.trackFingerprint] = entity
                upsertedEntities.add(entity)
            }
        }

        override suspend fun deleteAll() {
            rows.clear()
        }

        override suspend fun applySortKeyByFingerprint(
            fingerprint: String,
            titleSortKey: String?,
            titleSortCategory: Int?,
            titleOrderKey: String?,
            titleSectionKey: String?,
            artistSortKey: String?,
            artistSortCategory: Int?,
            artistOrderKey: String?,
            artistSectionKey: String?
        ): Int {
            fingerprintUpdates.add(fingerprint)
            return fingerprintAffected
        }

        override suspend fun applySortKeyBySemanticKey(
            semanticKey: String,
            titleSortKey: String?,
            titleSortCategory: Int?,
            titleOrderKey: String?,
            titleSectionKey: String?,
            artistSortKey: String?,
            artistSortCategory: Int?,
            artistOrderKey: String?,
            artistSectionKey: String?
        ): Int {
            semanticUpdates.add(semanticKey)
            return semanticAffected
        }
    }
}
