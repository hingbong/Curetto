package app.curetto.player.core.scanner

import app.curetto.player.core.database.dao.FilterRuleDao
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.dao.TrackFilterRow
import app.curetto.player.core.database.dao.TrackOverrideDao
import app.curetto.player.core.database.dao.TrackScanRow
import app.curetto.player.core.database.dao.TrackSortKeyDao
import app.curetto.player.core.database.entity.TrackEntity
import app.curetto.player.core.database.entity.TrackSortKeyEntity
import app.curetto.player.core.database.toDomain
import app.curetto.player.core.datastore.LocalDeviceStateStore
import app.curetto.player.core.model.JapaneseSortText
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.ScanProgress
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Incremental MediaStore scanner.
 *
 * A scan compares MediaStore rows against [TrackDao.getScanRows]: unchanged files (same
 * dateModifiedSec + sizeBytes) are never opened; filter rules and overrides are still re-applied.
 * Deleted files are removed, new/changed files are tag-parsed and fingerprinted. Only one scan
 * can run at a time (a [Mutex] serialises UI, WorkManager and ContentObserver callers).
 */
@Singleton
class LibraryScanner @Inject constructor(
    private val mediaStoreScanner: MediaStoreScanner,
    private val audioFileAnalyzer: AudioFileAnalyzer,
    private val trackDao: TrackDao,
    private val filterRuleDao: FilterRuleDao,
    private val trackOverrideDao: TrackOverrideDao,
    private val trackSortKeyDao: TrackSortKeyDao,
    private val preferencesRepository: PreferencesRepository,
    private val localDeviceStateStore: LocalDeviceStateStore,
    private val identityManager: DeviceIdentityManager
) {
    private val scanMutex = Mutex()
    private val mutableProgress = MutableStateFlow(ScanProgress())

    val progress: StateFlow<ScanProgress> = mutableProgress.asStateFlow()

    /**
     * Runs one incremental scan (or a full re-parse when [forceFull] is true). Returns true when
     * the scan completed; failures are reported through [ScanProgress.lastScanError].
     */
    suspend fun scan(forceFull: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        scanMutex.withLock {
            var fullScan = forceFull
            try {
                mutableProgress.value = ScanProgress(
                    isScanning = true,
                    scannedCount = 0,
                    totalFound = 0,
                    lastScanError = null
                )
                if (identityManager.ensureIdentityMigrated()) fullScan = true
                val whitelist = preferencesRepository.observePreferences().first().whitelistPaths
                val rows = mediaStoreScanner.queryTracks(whitelist)
                mutableProgress.value = ScanProgress(
                    isScanning = true,
                    scannedCount = 0,
                    totalFound = rows.size,
                    lastScanError = null
                )
                val rules = filterRuleDao.getRules().map { it.toDomain() }
                val compiledRules = FilterEngine.compile(rules)
                val overrides = trackOverrideDao.getOverrides()
                    .associate { it.trackFingerprint to it.isForceIncluded }
                val existingRows = trackDao.getScanRows().associateBy { it.fileId }
                val storedSortKeys = StoredSortKeyIndex(trackSortKeyDao.getAll())
                val lrcFiles = mediaStoreScanner.queryLrcFiles(whitelist)
                val currentIds = HashSet<Long>()
                val pendingUpserts = ArrayList<TrackEntity>()
                val pendingUnchangedUpdates = ArrayList<PendingUnchangedUpdate>()
                var scannedCount = 0
                for (row in rows) {
                    currentIds.add(row.fileId)
                    val existing = existingRows[row.fileId]
                    val lrcUri = if (lrcFiles != null) {
                        lrcFiles[mediaStoreScanner.lrcKey(row.relativePath, row.displayName)]
                    } else {
                        existing?.externalLrcUri
                    }
                    val unchanged = !fullScan && existing != null &&
                        existing.dateModifiedSec == row.dateModifiedSec &&
                        existing.sizeBytes == row.sizeBytes &&
                        !FingerprintGenerator.isFallback(existing.trackFingerprint)
                    if (unchanged && existing != null) {
                        val stored = storedSortKeys.find(
                            existing.trackFingerprint,
                            existing.semanticKey
                        )
                        val storedTitleKey = JapaneseSortText.normalizeKey(stored?.titleSortKey)
                        val storedArtistKey = JapaneseSortText.normalizeKey(stored?.artistSortKey)
                        val newSortKey = storedTitleKey ?: existing.sortKey
                        val newArtistSortKey = storedArtistKey ?: existing.artistSortKey
                        val newNeedsSortKey = if (storedTitleKey != null) {
                            false
                        } else {
                            existing.needsSortKey
                        }
                        val matched = compiledRules.firstMatch(existing.toFilterTrack())
                        val isExcluded = matched != null
                        val excludedByRuleId = matched?.id
                        val isForceIncluded = overrides[existing.trackFingerprint] ?: false
                        if (newSortKey != existing.sortKey ||
                            newArtistSortKey != existing.artistSortKey ||
                            newNeedsSortKey != existing.needsSortKey ||
                            lrcUri != existing.externalLrcUri ||
                            isExcluded != existing.isExcluded ||
                            excludedByRuleId != existing.excludedByRuleId ||
                            isForceIncluded != existing.isForceIncluded
                        ) {
                            pendingUnchangedUpdates.add(
                                PendingUnchangedUpdate(
                                    fileId = existing.fileId,
                                    externalLrcUri = lrcUri,
                                    sortKey = newSortKey,
                                    artistSortKey = newArtistSortKey,
                                    needsSortKey = newNeedsSortKey,
                                    isExcluded = isExcluded,
                                    excludedByRuleId = excludedByRuleId,
                                    isForceIncluded = isForceIncluded
                                )
                            )
                        }
                    } else {
                        val baseEntity = buildEntity(row, lrcUri, storedSortKeys)
                        pendingUpserts.add(
                            applyFilterState(baseEntity, compiledRules, overrides)
                        )
                    }
                    scannedCount++
                    if (scannedCount % PROGRESS_STEP == 0) {
                        mutableProgress.value = mutableProgress.value.copy(
                            scannedCount = scannedCount
                        )
                    }
                }
                for (update in pendingUnchangedUpdates) {
                    trackDao.updateUnchangedTrackState(
                        fileId = update.fileId,
                        externalLrcUri = update.externalLrcUri,
                        sortKey = update.sortKey,
                        artistSortKey = update.artistSortKey,
                        needsSortKey = update.needsSortKey,
                        isExcluded = update.isExcluded,
                        excludedByRuleId = update.excludedByRuleId,
                        isForceIncluded = update.isForceIncluded
                    )
                }
                val deletedIds = existingRows.keys.filter { it !in currentIds }
                if (deletedIds.isNotEmpty()) trackDao.deleteByIds(deletedIds)
                upsertInBatches(pendingUpserts)
                localDeviceStateStore.setLastScanMs(System.currentTimeMillis())
                mutableProgress.value = ScanProgress(
                    isScanning = false,
                    scannedCount = scannedCount,
                    totalFound = rows.size,
                    lastScanError = null
                )
                true
            } catch (e: CancellationException) {
                mutableProgress.value = mutableProgress.value.copy(isScanning = false)
                throw e
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    /**
     * Re-evaluates the current filter rules and force-include overrides for every stored track
     * without touching MediaStore. Used immediately after a rule is created/edited/deleted.
     */
    suspend fun reapplyFilters(): Boolean = withContext(Dispatchers.IO) {
        scanMutex.withLock {
            try {
                val rules = filterRuleDao.getRules().map { it.toDomain() }
                val compiledRules = FilterEngine.compile(rules)
                val overrides = trackOverrideDao.getOverrides()
                    .associate { it.trackFingerprint to it.isForceIncluded }
                for (row in trackDao.getFilterRows()) {
                    val matched = compiledRules.firstMatch(row.toFilterTrack())
                    val isExcluded = matched != null
                    val excludedByRuleId = matched?.id
                    val isForceIncluded = overrides[row.trackFingerprint] ?: false
                    if (isExcluded == row.isExcluded &&
                        excludedByRuleId == row.excludedByRuleId &&
                        isForceIncluded == row.isForceIncluded
                    ) {
                        continue
                    }
                    trackDao.updateFilterState(
                        fileId = row.fileId,
                        isExcluded = isExcluded,
                        ruleId = excludedByRuleId,
                        isForceIncluded = isForceIncluded
                    )
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
        }
    }

    private fun applyFilterState(
        entity: TrackEntity,
        compiledRules: CompiledFilterRules,
        overrides: Map<String, Boolean>
    ): TrackEntity {
        val forceIncluded = overrides[entity.trackFingerprint] ?: false
        val matched = compiledRules.firstMatch(entity.toFilterTrack())
        return entity.copy(
            isExcluded = matched != null,
            excludedByRuleId = matched?.id,
            isForceIncluded = forceIncluded
        )
    }

    private fun buildEntity(
        row: MediaStoreTrack,
        lrcUri: String?,
        storedSortKeys: StoredSortKeyIndex
    ): TrackEntity {
        val analyzed = audioFileAnalyzer.analyze(
            contentUri = row.contentUri,
            fileName = row.displayName,
            fileSize = row.sizeBytes,
            fallbackDurationMs = row.durationMs
        )
        val tags = analyzed.tags
        val title = (row.title.usableText() ?: tags.title.usableText())
            ?: row.displayName.substringBeforeLast('.').ifBlank { "Unknown Title" }
        val album = (row.album.usableText() ?: tags.album.usableText()) ?: "Unknown Album"
        val mediaArtist = row.artist.usableText()
        val rawArtists = if (mediaArtist != null) listOf(mediaArtist) else tags.artists
        val artists = rawArtists.flatMap { ArtistSplitter.split(it) }.distinct()
        val rawAlbumArtists = if (tags.albumArtists.isNotEmpty()) {
            tags.albumArtists
        } else {
            listOfNotNull(row.albumArtist.usableText())
        }
        val albumArtists = rawAlbumArtists.flatMap { ArtistSplitter.split(it) }.distinct()
        val rawGenres = if (tags.genres.isNotEmpty()) tags.genres else splitGenres(row.genre)
        val genres = rawGenres.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val year = tags.year?.takeIf { it > 0 } ?: row.year?.takeIf { it > 0 }
        val trackNumber = tags.trackNumber ?: row.trackNumber
        val discNumber = tags.discNumber ?: row.discNumber
        val durationMs = if (tags.durationMs > 0L) tags.durationMs else row.durationMs
        val sampleRate = tags.sampleRate.coerceAtLeast(0)
        val bitDepth = tags.bitDepth.coerceAtLeast(0)
        val bitRate = if (tags.bitRate > 0) tags.bitRate else (row.bitRate ?: 0)
        val format = tags.format?.takeIf { it.isNotBlank() }
            ?: formatFromFileName(row.displayName, row.mimeType)
        val titleSort = tags.titleSort.usableText()
        val artistSort = tags.artistSort.usableText()
        val semanticKey = SemanticKeys.generate(title, artists, durationMs)
        val stored = storedSortKeys.find(analyzed.fingerprint, semanticKey)
        val sortKey = SortKeyGenerator.generate(title, titleSort, stored?.titleSortKey)
        val artistSortKey = artists.firstOrNull()?.let { artist ->
            SortKeyGenerator.generateArtist(artist, artistSort, stored?.artistSortKey)
        }?.takeIf { it.isNotBlank() }
        val albumKey = AlbumKeyNormalizer.albumKey(album, albumArtists, row.relativePath)
        val dateAddedMs = when {
            row.dateAddedSec > 0L -> row.dateAddedSec * 1000L
            row.dateModifiedSec > 0L -> row.dateModifiedSec * 1000L
            else -> 0L
        }
        return TrackEntity(
            fileId = row.fileId,
            trackFingerprint = analyzed.fingerprint,
            semanticKey = semanticKey,
            contentUri = row.contentUri,
            relativePath = row.relativePath,
            fileName = row.displayName,
            title = title,
            sortKey = sortKey,
            needsSortKey = sortKey == null,
            artistSortKey = artistSortKey,
            albumKey = albumKey,
            albumName = album,
            albumArtists = albumArtists,
            artists = artists,
            genres = genres,
            year = year,
            trackNumber = trackNumber,
            discNumber = discNumber,
            durationMs = durationMs,
            format = format,
            sampleRate = sampleRate,
            bitRate = bitRate,
            bitDepth = bitDepth,
            hasArtwork = tags.hasArtwork,
            isHiRes = sampleRate >= HI_RES_SAMPLE_RATE && bitDepth >= HI_RES_BIT_DEPTH,
            dateAddedMs = dateAddedMs,
            isExcluded = false,
            isForceIncluded = false,
            embeddedLyrics = tags.lyrics?.takeIf { it.isNotBlank() },
            externalLrcUri = lrcUri,
            excludedByRuleId = null,
            dateModifiedSec = row.dateModifiedSec,
            sizeBytes = row.sizeBytes
        )
    }

    private suspend fun upsertInBatches(entities: List<TrackEntity>) {
        if (entities.isEmpty()) return
        var index = 0
        while (index < entities.size) {
            val end = minOf(index + UPSERT_BATCH_SIZE, entities.size)
            trackDao.upsertAll(entities.subList(index, end))
            index = end
        }
    }

    private fun fail(error: Exception): Boolean {
        mutableProgress.value = mutableProgress.value.copy(
            isScanning = false,
            lastScanError = error.message ?: error.javaClass.simpleName
        )
        return false
    }

    private fun splitGenres(raw: String?): List<String> {
        val text = raw.usableText() ?: return emptyList()
        return text.split(';', '/', '、', ',')
    }

    private fun formatFromFileName(fileName: String, mimeType: String?): String {
        val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val fromExtension = when (extension) {
            "flac" -> "FLAC"
            "mp3", "mpeg", "mpga" -> "MP3"
            "wav", "wave" -> "WAV"
            "m4a", "m4b", "mp4", "alac" -> "M4A"
            "ogg", "oga" -> "OGG"
            "opus" -> "OPUS"
            "aac" -> "AAC"
            "wma" -> "WMA"
            "aiff", "aif" -> "AIFF"
            else -> null
        }
        if (fromExtension != null) return fromExtension
        val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()
        return when {
            mime.contains("flac") -> "FLAC"
            mime.contains("mpeg") -> "MP3"
            mime.contains("wav") -> "WAV"
            mime.contains("mp4") || mime.contains("m4a") -> "M4A"
            mime.contains("ogg") -> "OGG"
            mime.contains("opus") -> "OPUS"
            extension.isNotEmpty() -> extension.uppercase(Locale.ROOT)
            else -> "UNKNOWN"
        }
    }

    private fun TrackEntity.toFilterTrack(): FilterTrack = FilterTrack(
        title = title,
        fileName = fileName,
        relativePath = relativePath,
        artists = artists,
        durationMs = durationMs
    )

    private fun TrackScanRow.toFilterTrack(): FilterTrack = FilterTrack(
        title = title,
        fileName = fileName,
        relativePath = relativePath,
        artists = artists,
        durationMs = durationMs
    )

    private fun TrackFilterRow.toFilterTrack(): FilterTrack = FilterTrack(
        title = title,
        fileName = fileName,
        relativePath = relativePath,
        artists = artists,
        durationMs = durationMs
    )

    companion object {
        private const val PROGRESS_STEP = 25
        private const val UPSERT_BATCH_SIZE = 200
        private const val HI_RES_SAMPLE_RATE = 48_000
        private const val HI_RES_BIT_DEPTH = 24
    }
}

/** Fields changed by a scan for an unchanged track; only applied when at least one differs. */
private data class PendingUnchangedUpdate(
    val fileId: Long,
    val externalLrcUri: String?,
    val sortKey: String?,
    val artistSortKey: String?,
    val needsSortKey: Boolean,
    val isExcluded: Boolean,
    val excludedByRuleId: Long?,
    val isForceIncluded: Boolean
)

private class StoredSortKeyIndex(entries: List<TrackSortKeyEntity>) {
    private val byFingerprint = entries.associateBy { it.trackFingerprint }
    private val bySemanticKey = entries
        .filter { it.semanticKey.isNotBlank() }
        .associateBy { it.semanticKey }

    fun find(fingerprint: String, semanticKey: String): TrackSortKeyEntity? =
        byFingerprint[fingerprint] ?: bySemanticKey[semanticKey]
}
