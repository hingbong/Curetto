package app.curetto.player.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import app.curetto.player.core.database.entity.TrackLyricsPreferenceEntity
import app.curetto.player.core.model.LyricsSelectionMode
import kotlinx.coroutines.flow.Flow

/** Keeps each bulk `IN (:fingerprints)` lookup well inside SQLite's bound-variable limit. */
private const val LOOKUP_CHUNK_SIZE = 500
private const val MIN_OFFSET_MS = -3_600_000L
private const val MAX_OFFSET_MS = 3_600_000L

@Dao
abstract class TrackLyricsPreferenceDao {
    @Query("SELECT * FROM track_lyrics_preferences")
    abstract fun observeAll(): Flow<List<TrackLyricsPreferenceEntity>>

    @Query("SELECT * FROM track_lyrics_preferences")
    abstract suspend fun getAll(): List<TrackLyricsPreferenceEntity>

    @Query(
        "SELECT * FROM track_lyrics_preferences WHERE trackFingerprint = :fingerprint LIMIT 1"
    )
    abstract suspend fun findByFingerprint(fingerprint: String): TrackLyricsPreferenceEntity?

    @Query(
        "SELECT * FROM track_lyrics_preferences WHERE trackFingerprint IN (:fingerprints)"
    )
    abstract suspend fun findByFingerprints(
        fingerprints: List<String>
    ): List<TrackLyricsPreferenceEntity>

    @Query(
        "SELECT * FROM track_lyrics_preferences WHERE semanticKey = :semanticKey " +
            "ORDER BY updatedAtMs DESC LIMIT 1"
    )
    abstract suspend fun findBySemanticKey(semanticKey: String): TrackLyricsPreferenceEntity?

    @Upsert
    abstract suspend fun upsert(entity: TrackLyricsPreferenceEntity)

    @Upsert
    abstract suspend fun upsertAll(entities: List<TrackLyricsPreferenceEntity>)

    @Query("DELETE FROM track_lyrics_preferences WHERE trackFingerprint = :fingerprint")
    abstract suspend fun deleteByFingerprint(fingerprint: String)

    @Query("DELETE FROM track_lyrics_preferences")
    abstract suspend fun deleteAll()

    /**
     * Imports normalized lyrics preferences in one transaction. When [protectNewer] is true,
     * incoming timestamps above [System.currentTimeMillis] are clamped to now and rows older than
     * an existing fingerprint or semantic-key entry are skipped.
     */
    @Transaction
    open suspend fun importPreferences(
        entries: List<TrackLyricsPreferenceEntity>,
        protectNewer: Boolean = true
    ): Int {
        if (entries.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val stored = loadByFingerprints(entries)
        val latestSemanticTimestamps = HashMap<String, Long>()
        val toUpsert = ArrayList<TrackLyricsPreferenceEntity>(entries.size)
        for (entry in entries) {
            val normalized = normalizeLyricsPreferenceEntity(entry, now, protectNewer) ?: continue
            val existing = stored[normalized.trackFingerprint]
            if (protectNewer &&
                existing != null &&
                existing.updatedAtMs > normalized.updatedAtMs
            ) {
                continue
            }
            val semanticKey = normalized.semanticKey.ifEmpty { existing?.semanticKey.orEmpty() }
            if (protectNewer && semanticKey.isNotEmpty()) {
                val existingSemanticMs = latestSemanticTimestamps[semanticKey]
                    ?: findBySemanticKey(semanticKey)?.updatedAtMs
                if (existingSemanticMs != null) {
                    latestSemanticTimestamps[semanticKey] = existingSemanticMs
                    if (existingSemanticMs > normalized.updatedAtMs) {
                        continue
                    }
                }
            }
            val merged = if (semanticKey == normalized.semanticKey) {
                normalized
            } else {
                normalized.copy(semanticKey = semanticKey)
            }
            stored[merged.trackFingerprint] = merged
            toUpsert.add(merged)
            if (semanticKey.isNotEmpty()) {
                val previous = latestSemanticTimestamps[semanticKey]
                latestSemanticTimestamps[semanticKey] = maxOf(previous ?: 0L, merged.updatedAtMs)
            }
        }
        if (toUpsert.isNotEmpty()) {
            upsertAll(toUpsert)
        }
        return toUpsert.size
    }

    private suspend fun loadByFingerprints(
        entries: List<TrackLyricsPreferenceEntity>
    ): MutableMap<String, TrackLyricsPreferenceEntity> {
        val fingerprints = entries.map { it.trackFingerprint.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val result = HashMap<String, TrackLyricsPreferenceEntity>(fingerprints.size)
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

internal fun normalizeLyricsPreferenceEntity(
    entry: TrackLyricsPreferenceEntity,
    nowMs: Long,
    protectNewer: Boolean
): TrackLyricsPreferenceEntity? {
    val fingerprint = entry.trackFingerprint.trim()
    if (fingerprint.isEmpty()) return null
    val selectedFileName = entry.selectedFileName?.trim()?.takeIf { it.isNotEmpty() }
    val rawMode = entry.selectionMode.trim()
    val parsedMode = LyricsSelectionMode.entries.firstOrNull { it.name == rawMode }
        ?: LyricsSelectionMode.AUTO
    val selectionMode = if (
        parsedMode == LyricsSelectionMode.EXTERNAL_FILE && selectedFileName == null
    ) {
        LyricsSelectionMode.AUTO.name
    } else {
        parsedMode.name
    }
    val updatedAtMs = if (protectNewer) {
        entry.updatedAtMs.coerceIn(0L, nowMs)
    } else {
        entry.updatedAtMs.coerceAtLeast(0L)
    }
    return TrackLyricsPreferenceEntity(
        trackFingerprint = fingerprint,
        semanticKey = entry.semanticKey.trim(),
        selectionMode = selectionMode,
        selectedFileName = selectedFileName,
        offsetMs = entry.offsetMs.coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS),
        updatedAtMs = updatedAtMs
    )
}
