package app.curetto.player.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import app.curetto.player.core.database.entity.TrackSortKeyEntity
import app.curetto.player.core.model.CanonicalSortKey
import app.curetto.player.core.model.JapaneseSortText

data class TrackSortKeySyncResult(val updatedCount: Int, val notFoundCount: Int)

private class SyncPlan(
    val fingerprint: String,
    val semanticKey: String,
    val titleKey: String?,
    val artistKey: String?,
    val titleCanonical: CanonicalSortKey?,
    val artistCanonical: CanonicalSortKey?
)

/** Keeps each bulk `IN (:fingerprints)` lookup well inside SQLite's bound-variable limit. */
private const val LOOKUP_CHUNK_SIZE = 500

@Dao
abstract class TrackSortKeyDao {
    @Query("SELECT * FROM track_sort_keys")
    abstract suspend fun getAll(): List<TrackSortKeyEntity>

    @Query("SELECT * FROM track_sort_keys WHERE trackFingerprint = :fingerprint LIMIT 1")
    abstract suspend fun findByFingerprint(fingerprint: String): TrackSortKeyEntity?

    @Query("SELECT * FROM track_sort_keys WHERE trackFingerprint IN (:fingerprints)")
    abstract suspend fun findByFingerprints(fingerprints: List<String>): List<TrackSortKeyEntity>

    @Query(
        "SELECT * FROM track_sort_keys WHERE semanticKey = :semanticKey " +
            "ORDER BY updatedAtMs DESC LIMIT 1"
    )
    abstract suspend fun findBySemanticKey(semanticKey: String): TrackSortKeyEntity?

    @Upsert
    abstract suspend fun upsert(entity: TrackSortKeyEntity)

    @Upsert
    abstract suspend fun upsertAll(entities: List<TrackSortKeyEntity>)

    @Query("DELETE FROM track_sort_keys")
    abstract suspend fun deleteAll()

    @Query(
        "UPDATE tracks SET sortKey = COALESCE(:titleSortKey, sortKey), " +
            "titleSortCategory = COALESCE(:titleSortCategory, titleSortCategory), " +
            "titleOrderKey = COALESCE(:titleOrderKey, titleOrderKey), " +
            "titleSectionKey = COALESCE(:titleSectionKey, titleSectionKey), " +
            "artistSortKey = COALESCE(:artistSortKey, artistSortKey), " +
            "artistSortCategory = COALESCE(:artistSortCategory, artistSortCategory), " +
            "artistOrderKey = COALESCE(:artistOrderKey, artistOrderKey), " +
            "artistSectionKey = COALESCE(:artistSectionKey, artistSectionKey), " +
            "needsSortKey = CASE WHEN :titleSortKey IS NOT NULL THEN 0 ELSE needsSortKey END " +
            "WHERE trackFingerprint = :fingerprint"
    )
    abstract suspend fun applySortKeyByFingerprint(
        fingerprint: String,
        titleSortKey: String?,
        titleSortCategory: Int?,
        titleOrderKey: String?,
        titleSectionKey: String?,
        artistSortKey: String?,
        artistSortCategory: Int?,
        artistOrderKey: String?,
        artistSectionKey: String?
    ): Int

    @Query(
        "UPDATE tracks SET " +
            "sortKey = CASE WHEN :titleSortKey IS NOT NULL AND NOT EXISTS (" +
            "SELECT 1 FROM track_sort_keys k " +
            "WHERE k.trackFingerprint = tracks.trackFingerprint " +
            "AND k.titleSortKey IS NOT NULL AND trim(k.titleSortKey) != ''" +
            ") THEN :titleSortKey ELSE sortKey END, " +
            "titleSortCategory = CASE WHEN :titleSortKey IS NOT NULL AND NOT EXISTS (" +
            "SELECT 1 FROM track_sort_keys k " +
            "WHERE k.trackFingerprint = tracks.trackFingerprint " +
            "AND k.titleSortKey IS NOT NULL AND trim(k.titleSortKey) != ''" +
            ") THEN :titleSortCategory ELSE titleSortCategory END, " +
            "titleOrderKey = CASE WHEN :titleSortKey IS NOT NULL AND NOT EXISTS (" +
            "SELECT 1 FROM track_sort_keys k " +
            "WHERE k.trackFingerprint = tracks.trackFingerprint " +
            "AND k.titleSortKey IS NOT NULL AND trim(k.titleSortKey) != ''" +
            ") THEN :titleOrderKey ELSE titleOrderKey END, " +
            "titleSectionKey = CASE WHEN :titleSortKey IS NOT NULL AND NOT EXISTS (" +
            "SELECT 1 FROM track_sort_keys k " +
            "WHERE k.trackFingerprint = tracks.trackFingerprint " +
            "AND k.titleSortKey IS NOT NULL AND trim(k.titleSortKey) != ''" +
            ") THEN :titleSectionKey ELSE titleSectionKey END, " +
            "needsSortKey = CASE WHEN :titleSortKey IS NOT NULL AND NOT EXISTS (" +
            "SELECT 1 FROM track_sort_keys k " +
            "WHERE k.trackFingerprint = tracks.trackFingerprint " +
            "AND k.titleSortKey IS NOT NULL AND trim(k.titleSortKey) != ''" +
            ") THEN 0 ELSE needsSortKey END, " +
            "artistSortKey = CASE WHEN :artistSortKey IS NOT NULL AND NOT EXISTS (" +
            "SELECT 1 FROM track_sort_keys k " +
            "WHERE k.trackFingerprint = tracks.trackFingerprint " +
            "AND k.artistSortKey IS NOT NULL AND trim(k.artistSortKey) != ''" +
            ") THEN :artistSortKey ELSE artistSortKey END, " +
            "artistSortCategory = CASE WHEN :artistSortKey IS NOT NULL AND NOT EXISTS (" +
            "SELECT 1 FROM track_sort_keys k " +
            "WHERE k.trackFingerprint = tracks.trackFingerprint " +
            "AND k.artistSortKey IS NOT NULL AND trim(k.artistSortKey) != ''" +
            ") THEN :artistSortCategory ELSE artistSortCategory END, " +
            "artistOrderKey = CASE WHEN :artistSortKey IS NOT NULL AND NOT EXISTS (" +
            "SELECT 1 FROM track_sort_keys k " +
            "WHERE k.trackFingerprint = tracks.trackFingerprint " +
            "AND k.artistSortKey IS NOT NULL AND trim(k.artistSortKey) != ''" +
            ") THEN :artistOrderKey ELSE artistOrderKey END, " +
            "artistSectionKey = CASE WHEN :artistSortKey IS NOT NULL AND NOT EXISTS (" +
            "SELECT 1 FROM track_sort_keys k " +
            "WHERE k.trackFingerprint = tracks.trackFingerprint " +
            "AND k.artistSortKey IS NOT NULL AND trim(k.artistSortKey) != ''" +
            ") THEN :artistSectionKey ELSE artistSectionKey END " +
            "WHERE semanticKey = :semanticKey AND (" +
            "(:titleSortKey IS NOT NULL AND NOT EXISTS (" +
            "SELECT 1 FROM track_sort_keys k " +
            "WHERE k.trackFingerprint = tracks.trackFingerprint " +
            "AND k.titleSortKey IS NOT NULL AND trim(k.titleSortKey) != ''" +
            ")) OR (:artistSortKey IS NOT NULL AND NOT EXISTS (" +
            "SELECT 1 FROM track_sort_keys k " +
            "WHERE k.trackFingerprint = tracks.trackFingerprint " +
            "AND k.artistSortKey IS NOT NULL AND trim(k.artistSortKey) != ''" +
            ")))"
    )
    abstract suspend fun applySortKeyBySemanticKey(
        semanticKey: String,
        titleSortKey: String?,
        titleSortCategory: Int?,
        titleOrderKey: String?,
        titleSectionKey: String?,
        artistSortKey: String?,
        artistSortCategory: Int?,
        artistOrderKey: String?,
        artistSectionKey: String?
    ): Int

    /**
     * Persists the sort keys and applies them (along with their canonical sort/section columns)
     * to the current tracks in one transaction. Rows are matched by fingerprint first and by
     * semanticKey when the fingerprint misses.
     *
     * By default (`protectNewer` = false, used by live bridge writes) entries overwrite existing
     * rows even when the stored `updatedAtMs` is newer, so a future-dated row cannot block a live
     * write. Backup restore passes `protectNewer` = true to apply newer-wins protection (checking
     * both fingerprint and semanticKey fallback rows) and clamps incoming timestamps above the
     * current time to now so future timestamps do not poison later comparisons. Entries that carry
     * no usable key are counted as not found.
     */
    @Transaction
    open suspend fun upsertAndSyncTracks(
        entries: List<TrackSortKeyEntity>,
        protectNewer: Boolean = false
    ): TrackSortKeySyncResult {
        if (entries.isEmpty()) return TrackSortKeySyncResult(0, 0)
        val now = System.currentTimeMillis()
        val stored = loadByFingerprints(entries)
        val latestSemanticTimestamps = HashMap<String, Long>()
        val toUpsert = ArrayList<TrackSortKeyEntity>(entries.size)
        val syncPlans = ArrayList<SyncPlan>(entries.size)
        var updatedCount = 0
        var notFoundCount = 0
        for (entry in entries) {
            val fingerprint = entry.trackFingerprint.trim()
            if (fingerprint.isEmpty()) {
                notFoundCount++
                continue
            }
            val titleKey = JapaneseSortText.normalizeReadingKey(entry.titleSortKey)
            val artistKey = JapaneseSortText.normalizeReadingKey(entry.artistSortKey)
            if (titleKey == null && artistKey == null) {
                notFoundCount++
                continue
            }
            val existing = stored[fingerprint]
            val incomingUpdatedAtMs = if (protectNewer) {
                entry.updatedAtMs.coerceIn(0L, now)
            } else {
                entry.updatedAtMs.coerceAtLeast(0L)
            }
            if (protectNewer && existing != null && existing.updatedAtMs > incomingUpdatedAtMs) {
                continue
            }
            val semanticKey = entry.semanticKey.trim().ifEmpty { existing?.semanticKey.orEmpty() }
            if (protectNewer && semanticKey.isNotEmpty()) {
                val existingSemanticMs = latestSemanticTimestamps[semanticKey]
                    ?: findBySemanticKey(semanticKey)?.updatedAtMs
                if (existingSemanticMs != null) {
                    latestSemanticTimestamps[semanticKey] = existingSemanticMs
                    if (existingSemanticMs > incomingUpdatedAtMs) {
                        continue
                    }
                }
            }
            val effectiveUpdatedAtMs = if (incomingUpdatedAtMs > 0L) incomingUpdatedAtMs else now
            val merged = entry.copy(
                trackFingerprint = fingerprint,
                semanticKey = semanticKey,
                titleSortKey = titleKey ?: existing?.titleSortKey,
                artistSortKey = artistKey ?: existing?.artistSortKey,
                updatedAtMs = effectiveUpdatedAtMs
            )
            stored[fingerprint] = merged
            toUpsert.add(merged)
            if (semanticKey.isNotEmpty()) {
                val previous = latestSemanticTimestamps[semanticKey]
                latestSemanticTimestamps[semanticKey] = maxOf(previous ?: 0L, effectiveUpdatedAtMs)
            }
            val titleCanonical = titleKey?.let {
                JapaneseSortText.canonicalTitleSortKey(sortKey = it, title = it)
            }
            val artistCanonical = artistKey?.let {
                JapaneseSortText.canonicalArtistSortKey(artistSortKey = it, firstArtist = it)
            }
            syncPlans.add(
                SyncPlan(
                    fingerprint = fingerprint,
                    semanticKey = semanticKey,
                    titleKey = titleKey,
                    artistKey = artistKey,
                    titleCanonical = titleCanonical,
                    artistCanonical = artistCanonical
                )
            )
        }
        // Persist exact-fingerprint rows before semantic fallbacks so applySortKeyBySemanticKey's
        // NOT EXISTS guard sees rows from the same batch.
        if (toUpsert.isNotEmpty()) upsertAll(toUpsert)
        for (plan in syncPlans) {
            var affected = applySortKeyByFingerprint(
                fingerprint = plan.fingerprint,
                titleSortKey = plan.titleKey,
                titleSortCategory = plan.titleCanonical?.category,
                titleOrderKey = plan.titleCanonical?.orderKey,
                titleSectionKey = plan.titleCanonical?.sectionKey,
                artistSortKey = plan.artistKey,
                artistSortCategory = plan.artistCanonical?.category,
                artistOrderKey = plan.artistCanonical?.orderKey,
                artistSectionKey = plan.artistCanonical?.sectionKey
            )
            if (affected == 0 && plan.semanticKey.isNotEmpty()) {
                // The only local match might be a different recording.
                affected = applySortKeyBySemanticKey(
                    semanticKey = plan.semanticKey,
                    titleSortKey = plan.titleKey,
                    titleSortCategory = plan.titleCanonical?.category,
                    titleOrderKey = plan.titleCanonical?.orderKey,
                    titleSectionKey = plan.titleCanonical?.sectionKey,
                    artistSortKey = plan.artistKey,
                    artistSortCategory = plan.artistCanonical?.category,
                    artistOrderKey = plan.artistCanonical?.orderKey,
                    artistSectionKey = plan.artistCanonical?.sectionKey
                )
            }
            if (affected > 0) {
                updatedCount++
            } else {
                notFoundCount++
            }
        }
        return TrackSortKeySyncResult(updatedCount, notFoundCount)
    }

    private suspend fun loadByFingerprints(
        entries: List<TrackSortKeyEntity>
    ): MutableMap<String, TrackSortKeyEntity> {
        val fingerprints = entries.map { it.trackFingerprint.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val result = HashMap<String, TrackSortKeyEntity>(fingerprints.size)
        var index = 0
        while (index < fingerprints.size) {
            val end = minOf(index + LOOKUP_CHUNK_SIZE, fingerprints.size)
            for (entity in findByFingerprints(fingerprints.subList(index, end))) {
                result[entity.trackFingerprint] = entity
            }
            index = end
        }
        return result
    }
}
