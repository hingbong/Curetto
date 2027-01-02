package app.curetto.player.core.scanner

import androidx.room3.withWriteTransaction
import app.curetto.player.core.database.CurettoDatabase
import app.curetto.player.core.database.dao.FilterRuleDao
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.dao.TrackExternalLyricsDao
import app.curetto.player.core.database.dao.TrackFilterRow
import app.curetto.player.core.database.dao.TrackOverrideDao
import app.curetto.player.core.database.dao.TrackScanRow
import app.curetto.player.core.database.dao.TrackSortKeyDao
import app.curetto.player.core.database.entity.TrackEntity
import app.curetto.player.core.database.entity.TrackExternalLyricsEntity
import app.curetto.player.core.database.entity.TrackOverrideEntity
import app.curetto.player.core.database.entity.TrackSortKeyEntity
import app.curetto.player.core.database.toDomain
import app.curetto.player.core.datastore.LocalDeviceStateStore
import app.curetto.player.core.datastore.UserPreferencesRepairState
import app.curetto.player.core.model.JapaneseSortText
import app.curetto.player.core.model.ScanProgress
import app.curetto.player.core.model.SemanticKeys
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    private val database: CurettoDatabase,
    private val trackDao: TrackDao,
    private val filterRuleDao: FilterRuleDao,
    private val trackOverrideDao: TrackOverrideDao,
    private val trackSortKeyDao: TrackSortKeyDao,
    private val trackExternalLyricsDao: TrackExternalLyricsDao,
    private val preferencesRepairState: UserPreferencesRepairState,
    private val localDeviceStateStore: LocalDeviceStateStore,
    private val identityManager: DeviceIdentityManager
) {
    private val scanMutex = Mutex()
    private val externalLyricsSync = ExternalLyricsSyncCoordinator()
    private val mutableProgress = MutableStateFlow(ScanProgress())
    private val mutableScanRevision = MutableStateFlow(0L)
    private var previousStoredTitleKeys: Set<String> = emptySet()
    private var previousStoredTitleSemanticKeys: Set<String> = emptySet()
    private var previousStoredArtistKeys: Set<String> = emptySet()
    private var previousStoredArtistSemanticKeys: Set<String> = emptySet()

    val progress: StateFlow<ScanProgress> = mutableProgress.asStateFlow()
    val scanRevision: StateFlow<Long> = mutableScanRevision.asStateFlow()

    internal fun bumpScanRevision() {
        mutableScanRevision.value += 1L
    }

    internal suspend fun <T> commitExternalLyricsMutation(
        fileId: Long,
        writeTransaction: suspend () -> T
    ): T = externalLyricsSync.commitRepositoryMutation(fileId, writeTransaction)

    internal suspend fun <T> runUnderExternalLyricsDbLock(block: suspend () -> T): T =
        externalLyricsSync.runUnderDbLock(block)

    /**
     * Runs one incremental scan (or a full re-parse when [forceFull] is true). Returns true when
     * the scan completed; failures are reported through [ScanProgress.lastScanError].
     *
     * The scan body is CPU bound (rule compilation and matching, sort-key generation, entity
     * building) and therefore runs on [Dispatchers.Default]; the genuinely blocking calls - the
     * two MediaStore queries and the per-file tag read and fingerprint - hop to [Dispatchers.IO].
     */
    suspend fun scan(forceFull: Boolean = false): Boolean =
        scanWithOutcome(forceFull) == ScanOutcome.SUCCESS

    internal suspend fun scanWithOutcome(forceFull: Boolean = false): ScanOutcome =
        withContext(Dispatchers.Default) {
            scanMutex.withLock {
                var fullScan = forceFull
                try {
                    mutableProgress.value = ScanProgress(
                        isScanning = true,
                        scannedCount = 0,
                        totalFound = 0,
                        lastScanError = null
                    )
                    if (!mediaStoreScanner.hasAudioPermission()) {
                        refuseScan(MISSING_AUDIO_PERMISSION_ERROR)
                        return@withLock ScanOutcome.REFUSED_PERMANENT
                    }
                    val whitelist = preferencesRepairState.readScanFolders()
                    if (whitelist == null) {
                        refuseScan(UNTRUSTED_WHITELIST_ERROR)
                        return@withLock ScanOutcome.REFUSED_PERMANENT
                    }
                    if (whitelist.isEmpty()) {
                        // Removing the last folder can be interrupted between DataStore and Room.
                        if (!clearEmptySelection()) {
                            mutableProgress.value = mutableProgress.value.copy(isScanning = false)
                            return@withLock ScanOutcome.FAILED_TRANSIENT
                        }
                        return@withLock ScanOutcome.SUCCESS
                    }
                    val migrated = identityManager.ensureIdentityMigrated { block ->
                        externalLyricsSync.runUnderDbLock(block)
                    }
                    if (migrated) fullScan = true
                    val rows = withContext(Dispatchers.IO) {
                        mediaStoreScanner.queryTracks(whitelist)
                    }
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
                    val (externalLyricsScanStartSeq, existingExternalByFileId) =
                        externalLyricsSync.readScanSnapshot {
                            trackExternalLyricsDao.getAll().groupBy { it.fileId }
                        }
                    val storedSortKeys = StoredSortKeyIndex(trackSortKeyDao.getAll())
                    val audioKeys = rows.mapTo(HashSet()) {
                        mediaStoreScanner.lrcKey(it.relativePath, it.displayName)
                    }
                    val externalLyricsScan = withContext(Dispatchers.IO) {
                        mediaStoreScanner.queryAllExternalLyrics(
                            whitelistPaths = whitelist,
                            audioKeys = audioKeys,
                            bypassValidationCache = fullScan
                        )
                    }
                    val currentIds = HashSet<Long>()
                    val pendingUpserts = ArrayList<TrackEntity>()
                    val pendingUnchangedUpdates = ArrayList<PendingUnchangedUpdate>()
                    val pendingExternalLyricsUpdates =
                        HashMap<Long, List<TrackExternalLyricsEntity>>()
                    var scannedCount = 0
                    for (row in rows) {
                        currentCoroutineContext().ensureActive()
                        currentIds.add(row.fileId)
                        val existing = existingRows[row.fileId]
                        val trackKey = mediaStoreScanner.lrcKey(row.relativePath, row.displayName)
                        val existingExternal = existingExternalByFileId[row.fileId].orEmpty()
                        val mergedExternalEntities = mergeExternalLyricsForTrack(
                            fileId = row.fileId,
                            fresh = externalLyricsScan.byTrackKey[trackKey].orEmpty(),
                            existing = existingExternal,
                            scan = externalLyricsScan
                        )
                        if (mergedExternalEntities != existingExternal) {
                            pendingExternalLyricsUpdates[row.fileId] = mergedExternalEntities
                        }
                        val lrcUri = mergedExternalEntities.firstOrNull()?.uri
                        val unchanged = !fullScan && existing != null &&
                            existing.dateModifiedSec == row.dateModifiedSec &&
                            existing.sizeBytes == row.sizeBytes &&
                            existing.relativePath == row.relativePath &&
                            existing.fileName == row.displayName &&
                            !FingerprintGenerator.isFallback(existing.trackFingerprint)
                        if (existing != null && unchanged) {
                            val storedTitleKey = storedSortKeys.findTitleSortKey(
                                existing.trackFingerprint,
                                existing.semanticKey
                            )
                            val storedArtistKey = storedSortKeys.findArtistSortKey(
                                existing.trackFingerprint,
                                existing.semanticKey
                            )
                            val semanticKey = existing.semanticKey
                            val hadTitleBySemantic = semanticKey.isNotBlank() &&
                                semanticKey in previousStoredTitleSemanticKeys
                            val hadArtistBySemantic = semanticKey.isNotBlank() &&
                                semanticKey in previousStoredArtistSemanticKeys
                            val hadStoredTitle =
                                existing.trackFingerprint in previousStoredTitleKeys ||
                                    hadTitleBySemantic
                            val hadStoredArtist =
                                existing.trackFingerprint in previousStoredArtistKeys ||
                                    hadArtistBySemantic
                            val lostStoredTitle = storedTitleKey == null && hadStoredTitle
                            val lostStoredArtist = storedArtistKey == null && hadStoredArtist
                            val newSortKey: String?
                            val newArtistSortKey: String?
                            if (lostStoredTitle || lostStoredArtist) {
                                val baseEntity = buildEntity(
                                    row = row,
                                    lrcUri = lrcUri,
                                    storedSortKeys = storedSortKeys,
                                    fallbackSortKey = if (!lostStoredTitle) {
                                        JapaneseSortText.normalizeReadingKey(existing.sortKey)
                                    } else {
                                        null
                                    },
                                    fallbackArtistSortKey = if (!lostStoredArtist) {
                                        JapaneseSortText.normalizeReadingKey(existing.artistSortKey)
                                    } else {
                                        null
                                    }
                                )
                                pendingUpserts.add(
                                    applyFilterState(baseEntity, compiledRules, overrides)
                                )
                                scannedCount++
                                if (scannedCount % PROGRESS_STEP == 0) {
                                    mutableProgress.value = mutableProgress.value.copy(
                                        scannedCount = scannedCount
                                    )
                                }
                                continue
                            } else {
                                newSortKey = storedTitleKey
                                    ?: JapaneseSortText.normalizeReadingKey(existing.sortKey)
                                    ?: JapaneseSortText.localSortKey(existing.title)
                                newArtistSortKey = storedArtistKey
                                    ?: JapaneseSortText.normalizeReadingKey(existing.artistSortKey)
                                    ?: existing.artists.firstOrNull()?.let {
                                        JapaneseSortText.localSortKey(it)
                                    }
                            }
                            val newNeedsSortKey = newSortKey == null
                            val titleCanonical = JapaneseSortText.canonicalTitleSortKey(
                                sortKey = newSortKey,
                                title = existing.title
                            )
                            val artistCanonical = JapaneseSortText.canonicalArtistSortKey(
                                artistSortKey = newArtistSortKey,
                                firstArtist = existing.artists.firstOrNull()
                            )
                            val matched = compiledRules.firstMatch(existing.toFilterTrack())
                            val isExcluded = matched != null
                            val excludedByRuleId = matched?.id
                            val isForceIncluded = overrides[existing.trackFingerprint] ?: false
                            if (newSortKey != existing.sortKey ||
                                newArtistSortKey != existing.artistSortKey ||
                                newNeedsSortKey != existing.needsSortKey ||
                                titleCanonical.category != existing.titleSortCategory ||
                                titleCanonical.orderKey != existing.titleOrderKey ||
                                titleCanonical.sectionKey != existing.titleSectionKey ||
                                artistCanonical.category != existing.artistSortCategory ||
                                artistCanonical.orderKey != existing.artistOrderKey ||
                                artistCanonical.sectionKey != existing.artistSectionKey ||
                                lrcUri != existing.externalLrcUri ||
                                isExcluded != existing.isExcluded ||
                                excludedByRuleId != existing.excludedByRuleId ||
                                isForceIncluded != existing.isForceIncluded
                            ) {
                                pendingUnchangedUpdates.add(
                                    PendingUnchangedUpdate(
                                        fileId = existing.fileId,
                                        trackFingerprint = existing.trackFingerprint,
                                        semanticKey = existing.semanticKey,
                                        title = existing.title,
                                        firstArtist = existing.artists.firstOrNull(),
                                        externalLrcUri = lrcUri,
                                        sortKey = newSortKey,
                                        artistSortKey = newArtistSortKey,
                                        needsSortKey = newNeedsSortKey,
                                        titleSortCategory = titleCanonical.category,
                                        titleOrderKey = titleCanonical.orderKey,
                                        titleSectionKey = titleCanonical.sectionKey,
                                        artistSortCategory = artistCanonical.category,
                                        artistOrderKey = artistCanonical.orderKey,
                                        artistSectionKey = artistCanonical.sectionKey,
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
                    if (!mediaStoreScanner.hasAudioPermission()) {
                        refuseScan(MISSING_AUDIO_PERMISSION_ERROR)
                        return@withLock ScanOutcome.REFUSED_PERMANENT
                    }
                    val deletedIds = existingRows.keys.filter { it !in currentIds }
                    val latestStoredSortKeys = externalLyricsSync.commitScanWrite(
                        startSeq = externalLyricsScanStartSeq
                    ) { mutatedExternalFileIds ->
                        database.withWriteTransaction {
                            val refreshedIndex = StoredSortKeyIndex(trackSortKeyDao.getAll())
                            for (update in pendingUnchangedUpdates) {
                                val refreshed = refreshUnchangedUpdate(update, refreshedIndex)
                                val externalLrcUri = if (update.fileId in mutatedExternalFileIds) {
                                    trackExternalLyricsDao.getByFileId(update.fileId)
                                        .firstOrNull()?.uri
                                } else {
                                    refreshed.externalLrcUri
                                }
                                trackDao.updateUnchangedTrackState(
                                    fileId = refreshed.fileId,
                                    externalLrcUri = externalLrcUri,
                                    sortKey = refreshed.sortKey,
                                    artistSortKey = refreshed.artistSortKey,
                                    needsSortKey = refreshed.needsSortKey,
                                    titleSortCategory = refreshed.titleSortCategory,
                                    titleOrderKey = refreshed.titleOrderKey,
                                    titleSectionKey = refreshed.titleSectionKey,
                                    artistSortCategory = refreshed.artistSortCategory,
                                    artistOrderKey = refreshed.artistOrderKey,
                                    artistSectionKey = refreshed.artistSectionKey,
                                    isExcluded = refreshed.isExcluded,
                                    excludedByRuleId = refreshed.excludedByRuleId,
                                    isForceIncluded = refreshed.isForceIncluded
                                )
                            }
                            if (deletedIds.isNotEmpty()) {
                                trackDao.deleteByIds(deletedIds)
                                trackExternalLyricsDao.deleteByFileIds(deletedIds)
                            }
                            val refreshedUpserts = pendingUpserts.map { entity ->
                                val refreshed = refreshUpsertEntity(entity, refreshedIndex)
                                if (refreshed.fileId in mutatedExternalFileIds) {
                                    val latestUri = trackExternalLyricsDao
                                        .getByFileId(refreshed.fileId)
                                        .firstOrNull()?.uri
                                    refreshed.copy(externalLrcUri = latestUri)
                                } else {
                                    refreshed
                                }
                            }
                            upsertInBatches(refreshedUpserts)
                            for ((fileId, entries) in pendingExternalLyricsUpdates) {
                                if (fileId in mutatedExternalFileIds) continue
                                trackExternalLyricsDao.replaceForFileId(fileId, entries)
                            }
                            if (preferencesRepairState.readScanFolders() != whitelist) {
                                throw ScanFoldersChangedException()
                            }
                            refreshedIndex
                        }
                    }
                    previousStoredTitleKeys = latestStoredSortKeys.titleFingerprints
                    previousStoredTitleSemanticKeys = latestStoredSortKeys.titleSemanticKeys
                    previousStoredArtistKeys = latestStoredSortKeys.artistFingerprints
                    previousStoredArtistSemanticKeys = latestStoredSortKeys.artistSemanticKeys
                    localDeviceStateStore.setLastScanMs(System.currentTimeMillis())
                    mutableScanRevision.value += 1L
                    mutableProgress.value = ScanProgress(
                        isScanning = false,
                        scannedCount = scannedCount,
                        totalFound = rows.size,
                        lastScanError = null
                    )
                    ScanOutcome.SUCCESS
                } catch (e: CancellationException) {
                    mutableProgress.value = mutableProgress.value.copy(isScanning = false)
                    throw e
                } catch (_: ScanFoldersChangedException) {
                    mutableProgress.value = mutableProgress.value.copy(isScanning = false)
                    ScanOutcome.FAILED_TRANSIENT
                } catch (e: SecurityException) {
                    fail(e)
                    ScanOutcome.REFUSED_PERMANENT
                } catch (e: Exception) {
                    fail(e)
                    ScanOutcome.FAILED_TRANSIENT
                }
            }
        }

    internal fun recordScanError(error: Exception) {
        fail(error)
    }

    suspend fun clearTracksForEmptyWhitelist(): Boolean = withContext(Dispatchers.Default) {
        scanMutex.withLock { clearEmptySelection() }
    }

    private suspend fun clearEmptySelection(): Boolean {
        val deletedCount = externalLyricsSync.runUnderDbLock {
            database.withWriteTransaction {
                if (preferencesRepairState.readScanFolders()?.isEmpty() != true) {
                    return@withWriteTransaction -1
                }
                trackExternalLyricsDao.deleteAll()
                trackDao.deleteAll()
            }
        }
        if (deletedCount < 0) return false
        if (deletedCount > 0) {
            mutableScanRevision.value += 1L
        }
        mutableProgress.value = ScanProgress()
        return true
    }

    private class ScanFoldersChangedException : Exception()

    /**
     * Updates a track's force-include override and its materialized `tracks.isForceIncluded` flag
     * atomically under [scanMutex] -> write transaction so concurrent scans cannot clobber it.
     */
    suspend fun setForceIncluded(trackFingerprint: String, forceInclude: Boolean) {
        scanMutex.withLock {
            database.withWriteTransaction {
                trackOverrideDao.upsert(
                    TrackOverrideEntity(
                        trackFingerprint = trackFingerprint,
                        isForceIncluded = forceInclude
                    )
                )
                trackDao.setForceIncludedByFingerprint(trackFingerprint, forceInclude)
            }
        }
    }

    /**
     * Re-evaluates the current filter rules and force-include overrides for every stored track
     * without touching MediaStore. Used immediately after a rule is created/edited/deleted.
     *
     * The whole re-evaluation runs in one transaction, so a failure leaves the previous exclusion
     * state intact and is reported through the returned false. Room suspend transactions dispatch
     * themselves, so no extra dispatcher switch is needed here.
     */
    suspend fun reapplyFilters(): Boolean = withScanLockAndWriteTransaction {
        reapplyFilterStateInTransaction()
    }

    /**
     * Applies [mutateRules] and the exclusion re-evaluation it requires in a single write
     * transaction, so a rule row and the track exclusion flags derived from it commit or roll back
     * together and a failed re-apply can never leave a committed rule with stale exclusions.
     *
     * The mutation deliberately runs inside the transaction this method owns instead of the caller
     * opening one around [reapplyFilters]: Room has a single WRITE connection, so an outer
     * transaction would hold that connection and then wait for [scanMutex], while [scan] and
     * [reapplyFilters] take [scanMutex] first and the connection second - a lock-order inversion
     * that deadlocks. For the same reason [mutateRules] must not switch dispatcher (for example
     * with `withContext`), because the connection is confined to the coroutine that opened the
     * transaction.
     *
     * Exceptions (including cancellation) propagate unchanged so Room rolls back the mutation and
     * callers can report the underlying cause.
     */
    suspend fun mutateRulesAndReapplyFilters(mutateRules: suspend () -> Unit) {
        scanMutex.withLock {
            database.withWriteTransaction {
                mutateRules()
                reapplyFilterStateInTransaction()
            }
        }
    }

    /**
     * Runs a backup restore body and the filter exclusion re-evaluation it requires in a single
     * write transaction while holding [scanMutex], following the lock order shared by [scan] and
     * [reapplyFilters] ([scanMutex] first, write connection second).
     *
     * [importBody] must not switch dispatchers (the transaction connection is confined to the
     * coroutine that opened the transaction) and must not open its own committed transaction.
     * Failures are not collapsed into a boolean: exceptions (including cancellation) propagate
     * unchanged so Room rolls back every write made here and the caller can report the real cause.
     */
    suspend fun <T> runBackupImportWithFilters(importBody: suspend () -> T): T =
        scanMutex.withLock {
            database.withWriteTransaction {
                val result = importBody()
                reapplyFilterStateInTransaction()
                result
            }
        }

    /**
     * Recomputes the exclusion state of every stored track. The caller must already hold a write
     * transaction, and must not leave the coroutine that opened it.
     */
    private suspend fun reapplyFilterStateInTransaction() {
        val rules = filterRuleDao.getRules().map { it.toDomain() }
        val compiledRules = FilterEngine.compile(rules)
        val overrides = trackOverrideDao.getOverrides()
            .associate { it.trackFingerprint to it.isForceIncluded }
        for (row in trackDao.getFilterRows()) {
            val matched = compiledRules.firstMatch(row.toFilterTrack())
            val isExcluded = matched != null
            val excludedByRuleId = matched?.id
            val isForceIncluded = overrides[row.trackFingerprint] ?: false
            val unchanged = isExcluded == row.isExcluded &&
                excludedByRuleId == row.excludedByRuleId &&
                isForceIncluded == row.isForceIncluded
            if (!unchanged) {
                trackDao.updateFilterState(
                    fileId = row.fileId,
                    isExcluded = isExcluded,
                    ruleId = excludedByRuleId,
                    isForceIncluded = isForceIncluded
                )
            }
        }
    }

    /**
     * Runs [block] inside one write transaction while holding [scanMutex], which is the lock order
     * every other entry point uses. Any failure rolls the transaction back and is reported as
     * false; cancellation is rethrown.
     */
    private suspend fun withScanLockAndWriteTransaction(block: suspend () -> Unit): Boolean =
        scanMutex.withLock {
            try {
                database.withWriteTransaction { block() }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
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

    private suspend fun buildEntity(
        row: MediaStoreTrack,
        lrcUri: String?,
        storedSortKeys: StoredSortKeyIndex,
        fallbackSortKey: String? = null,
        fallbackArtistSortKey: String? = null
    ): TrackEntity {
        // Opening and reading the media stream is blocking file I/O; the parse and hash work that
        // follows is short, so the whole analysis stays on the IO dispatcher.
        val analyzed = withContext(Dispatchers.IO) {
            audioFileAnalyzer.analyze(
                contentUri = row.contentUri,
                fileName = row.displayName,
                fileSize = row.sizeBytes,
                fallbackDurationMs = row.durationMs
            )
        }
        val tags = analyzed.tags
        val title = (tags.title.usableText() ?: row.title.usableText())
            ?: row.displayName.substringBeforeLast('.').ifBlank { "Unknown Title" }
        val album = (tags.album.usableText() ?: row.album.usableText()) ?: "Unknown Album"
        val rawArtists = if (tags.artists.isNotEmpty()) {
            tags.artists
        } else {
            listOfNotNull(row.artist.usableText())
        }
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
        val storedTitleKey = storedSortKeys.findTitleSortKey(analyzed.fingerprint, semanticKey)
        val storedArtistKey = storedSortKeys.findArtistSortKey(analyzed.fingerprint, semanticKey)
        val sortKey = SortKeyGenerator.generate(
            title,
            titleSort,
            storedTitleKey ?: fallbackSortKey
        )
        val artistSortKey = artists.firstOrNull()?.let { artist ->
            SortKeyGenerator.generateArtist(
                artist,
                artistSort,
                storedArtistKey ?: fallbackArtistSortKey
            )
        }?.takeIf { it.isNotBlank() }
        val titleCanonical = JapaneseSortText.canonicalTitleSortKey(
            sortKey = sortKey,
            title = title
        )
        val artistCanonical = JapaneseSortText.canonicalArtistSortKey(
            artistSortKey = artistSortKey,
            firstArtist = artists.firstOrNull()
        )
        val albumKey = AlbumKeyNormalizer.albumKey(album, albumArtists, row.relativePath)
        val dateAddedMs = when {
            row.dateAddedSec > 0L -> row.dateAddedSec * 1000L
            row.dateModifiedSec > 0L -> row.dateModifiedSec * 1000L
            else -> 0L
        }
        val embeddedLyrics = tags.lyrics?.takeIf { it.isNotBlank() }
        val embeddedSummary = embeddedLyrics?.let { LyricsResolver.inspectText(it) }
        val hasEmbeddedLyrics = embeddedSummary?.lines?.isNotEmpty() == true
        val embeddedLyricsTimed = hasEmbeddedLyrics && embeddedSummary?.isTimed == true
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
            titleSortCategory = titleCanonical.category,
            titleOrderKey = titleCanonical.orderKey,
            titleSectionKey = titleCanonical.sectionKey,
            artistSortCategory = artistCanonical.category,
            artistOrderKey = artistCanonical.orderKey,
            artistSectionKey = artistCanonical.sectionKey,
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
            embeddedLyrics = embeddedLyrics,
            externalLrcUri = lrcUri,
            excludedByRuleId = null,
            dateModifiedSec = row.dateModifiedSec,
            sizeBytes = row.sizeBytes,
            hasEmbeddedLyrics = hasEmbeddedLyrics,
            embeddedLyricsTimed = embeddedLyricsTimed
        )
    }

    private fun refreshUpsertEntity(
        entity: TrackEntity,
        latestStoredSortKeys: StoredSortKeyIndex
    ): TrackEntity {
        val latestTitleKey = latestStoredSortKeys.findTitleSortKey(
            entity.trackFingerprint,
            entity.semanticKey
        )
        val latestArtistKey = latestStoredSortKeys.findArtistSortKey(
            entity.trackFingerprint,
            entity.semanticKey
        )
        val titleChanged = latestTitleKey != null && latestTitleKey != entity.sortKey
        val artistChanged = latestArtistKey != null && latestArtistKey != entity.artistSortKey
        if (!titleChanged && !artistChanged) return entity
        val sortKey = if (titleChanged) latestTitleKey else entity.sortKey
        val artistSortKey = if (artistChanged) latestArtistKey else entity.artistSortKey
        val titleCanonical = if (titleChanged) {
            JapaneseSortText.canonicalTitleSortKey(
                sortKey = sortKey,
                title = entity.title
            )
        } else {
            null
        }
        val artistCanonical = if (artistChanged) {
            JapaneseSortText.canonicalArtistSortKey(
                artistSortKey = artistSortKey,
                firstArtist = entity.artists.firstOrNull()
            )
        } else {
            null
        }
        return entity.copy(
            sortKey = sortKey,
            needsSortKey = if (titleChanged) false else entity.needsSortKey,
            artistSortKey = artistSortKey,
            titleSortCategory = titleCanonical?.category ?: entity.titleSortCategory,
            titleOrderKey = titleCanonical?.orderKey ?: entity.titleOrderKey,
            titleSectionKey = titleCanonical?.sectionKey ?: entity.titleSectionKey,
            artistSortCategory = artistCanonical?.category ?: entity.artistSortCategory,
            artistOrderKey = artistCanonical?.orderKey ?: entity.artistOrderKey,
            artistSectionKey = artistCanonical?.sectionKey ?: entity.artistSectionKey
        )
    }

    private fun refreshUnchangedUpdate(
        update: PendingUnchangedUpdate,
        latestStoredSortKeys: StoredSortKeyIndex
    ): PendingUnchangedUpdate {
        val latestTitleKey = latestStoredSortKeys.findTitleSortKey(
            update.trackFingerprint,
            update.semanticKey
        )
        val latestArtistKey = latestStoredSortKeys.findArtistSortKey(
            update.trackFingerprint,
            update.semanticKey
        )
        val titleChanged = latestTitleKey != null && latestTitleKey != update.sortKey
        val artistChanged = latestArtistKey != null && latestArtistKey != update.artistSortKey
        if (!titleChanged && !artistChanged) return update
        val sortKey = if (titleChanged) latestTitleKey else update.sortKey
        val artistSortKey = if (artistChanged) latestArtistKey else update.artistSortKey
        val titleCanonical = if (titleChanged) {
            JapaneseSortText.canonicalTitleSortKey(
                sortKey = sortKey,
                title = update.title
            )
        } else {
            null
        }
        val artistCanonical = if (artistChanged) {
            JapaneseSortText.canonicalArtistSortKey(
                artistSortKey = artistSortKey,
                firstArtist = update.firstArtist
            )
        } else {
            null
        }
        return update.copy(
            sortKey = sortKey,
            needsSortKey = if (titleChanged) false else update.needsSortKey,
            artistSortKey = artistSortKey,
            titleSortCategory = titleCanonical?.category ?: update.titleSortCategory,
            titleOrderKey = titleCanonical?.orderKey ?: update.titleOrderKey,
            titleSectionKey = titleCanonical?.sectionKey ?: update.titleSectionKey,
            artistSortCategory = artistCanonical?.category ?: update.artistSortCategory,
            artistOrderKey = artistCanonical?.orderKey ?: update.artistOrderKey,
            artistSectionKey = artistCanonical?.sectionKey ?: update.artistSectionKey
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

    /** Ends a scan that must not reconcile: nothing is queried, written or deleted. */
    private fun refuseScan(reason: String): Boolean {
        mutableProgress.value = ScanProgress(
            isScanning = false,
            scannedCount = 0,
            totalFound = 0,
            lastScanError = reason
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
        private const val UNTRUSTED_WHITELIST_ERROR =
            "Check your scan folders in Settings before scanning again."
        private const val MISSING_AUDIO_PERMISSION_ERROR = "Audio permission not granted."
    }

    internal enum class ScanOutcome {
        SUCCESS,
        REFUSED_PERMANENT,
        FAILED_TRANSIENT
    }
}

/**
 * Coordinates external lyrics index reads/writes between [LibraryScanner] and repository
 * mutations. Lock ordering invariant: [dbMutex] is always acquired before
 * `database.withWriteTransaction` and is never held during slow SAF/MediaStore I/O.
 */
internal class ExternalLyricsSyncCoordinator(
    private val tracker: ExternalLyricsMutationTracker = ExternalLyricsMutationTracker()
) {
    private val dbMutex = Mutex()

    suspend fun <T> runUnderDbLock(block: suspend () -> T): T = dbMutex.withLock { block() }

    suspend fun <T> readScanSnapshot(readExisting: suspend () -> T): Pair<Long, T> =
        dbMutex.withLock {
            val startSeq = tracker.currentSeq()
            val existing = readExisting()
            startSeq to existing
        }

    suspend fun <T> commitRepositoryMutation(fileId: Long, writeTransaction: suspend () -> T): T =
        dbMutex.withLock {
            val result = writeTransaction()
            tracker.markMutated(fileId)
            result
        }

    suspend fun <T> commitScanWrite(
        startSeq: Long,
        writeTransaction: suspend (mutatedFileIds: Set<Long>) -> T
    ): T = dbMutex.withLock {
        val commitSeq = tracker.currentSeq()
        val mutatedFileIds = tracker.mutatedFileIdsSince(startSeq)
        val result = writeTransaction(mutatedFileIds)
        tracker.pruneUpTo(commitSeq)
        result
    }
}

internal class ExternalLyricsMutationTracker {
    private val lock = Any()
    private var nextSeq = 0L
    private val seqByFileId = HashMap<Long, Long>()

    fun currentSeq(): Long = synchronized(lock) { nextSeq }

    fun markMutated(fileId: Long): Long = synchronized(lock) {
        val seq = ++nextSeq
        seqByFileId[fileId] = seq
        seq
    }

    fun mutatedFileIdsSince(startSeq: Long): Set<Long> = synchronized(lock) {
        seqByFileId.filterValues { it > startSeq }.keys.toSet()
    }

    fun pruneUpTo(seq: Long) = synchronized(lock) {
        val iter = seqByFileId.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value <= seq) {
                iter.remove()
            }
        }
    }
}

internal fun mergeExternalLyricsForTrack(
    fileId: Long,
    fresh: List<DiscoveredExternalLyrics>,
    existing: List<TrackExternalLyricsEntity>,
    scan: ExternalLyricsMultiScanResult
): List<TrackExternalLyricsEntity> {
    if (fresh.isEmpty() && existing.isEmpty()) return emptyList()
    val merged = ArrayList<TrackExternalLyricsEntity>(fresh.size + existing.size)
    val freshNames = HashSet<String>(fresh.size)
    for (item in fresh) {
        freshNames.add(item.displayNameLower)
        merged.add(
            TrackExternalLyricsEntity(
                fileId = fileId,
                displayNameLower = item.displayNameLower,
                displayName = item.displayName,
                uri = item.uri,
                format = item.format.name,
                isTimed = item.isTimed,
                sizeBytes = item.sizeBytes,
                dateModifiedSec = item.dateModifiedSec,
                priority = item.priority
            )
        )
    }
    for (item in existing) {
        if (item.displayNameLower in freshNames) continue
        if (isExternalLyricsSourceIncomplete(item.uri, scan)) {
            merged.add(item)
        }
    }
    merged.sortWith(
        compareByDescending<TrackExternalLyricsEntity> { it.priority }
            .thenBy { it.displayNameLower }
    )
    return merged
}

internal fun isExternalLyricsSourceIncomplete(
    uri: String,
    scan: ExternalLyricsMultiScanResult
): Boolean {
    val treePrefix = safTreePrefix(uri)
    return if (treePrefix != null) {
        scan.safAllIncomplete || treePrefix in scan.incompleteSafTreePrefixes
    } else {
        !scan.mediaStoreComplete
    }
}

/** Fields changed by a scan for an unchanged track; only applied when at least one differs. */
private data class PendingUnchangedUpdate(
    val fileId: Long,
    val trackFingerprint: String,
    val semanticKey: String,
    val title: String,
    val firstArtist: String?,
    val externalLrcUri: String?,
    val sortKey: String?,
    val artistSortKey: String?,
    val needsSortKey: Boolean,
    val titleSortCategory: Int,
    val titleOrderKey: String,
    val titleSectionKey: String,
    val artistSortCategory: Int,
    val artistOrderKey: String,
    val artistSectionKey: String,
    val isExcluded: Boolean,
    val excludedByRuleId: Long?,
    val isForceIncluded: Boolean
)

internal class StoredSortKeyIndex(entries: List<TrackSortKeyEntity>) {
    private val byFingerprint = entries.associateBy { it.trackFingerprint }
    private val titleBySemanticKey: Map<String, String> =
        buildSemanticKeyMap(entries) { it.titleSortKey }
    private val artistBySemanticKey: Map<String, String> =
        buildSemanticKeyMap(entries) { it.artistSortKey }

    val titleFingerprints: Set<String> = entries
        .filter { JapaneseSortText.normalizeReadingKey(it.titleSortKey) != null }
        .mapTo(HashSet()) { it.trackFingerprint }

    val titleSemanticKeys: Set<String> = titleBySemanticKey.keys

    val artistFingerprints: Set<String> = entries
        .filter { JapaneseSortText.normalizeReadingKey(it.artistSortKey) != null }
        .mapTo(HashSet()) { it.trackFingerprint }

    val artistSemanticKeys: Set<String> = artistBySemanticKey.keys

    fun findTitleSortKey(fingerprint: String, semanticKey: String): String? {
        val normalizedSemanticKey = semanticKey.trim()
        return JapaneseSortText.normalizeReadingKey(byFingerprint[fingerprint]?.titleSortKey)
            ?: normalizedSemanticKey.takeIf { it.isNotEmpty() }?.let { titleBySemanticKey[it] }
    }

    fun findArtistSortKey(fingerprint: String, semanticKey: String): String? {
        val normalizedSemanticKey = semanticKey.trim()
        return JapaneseSortText.normalizeReadingKey(byFingerprint[fingerprint]?.artistSortKey)
            ?: normalizedSemanticKey.takeIf { it.isNotEmpty() }?.let { artistBySemanticKey[it] }
    }

    private fun buildSemanticKeyMap(
        entries: List<TrackSortKeyEntity>,
        selector: (TrackSortKeyEntity) -> String?
    ): Map<String, String> {
        val winners = HashMap<String, Pair<TrackSortKeyEntity, String>>()
        for (entry in entries) {
            val normalizedSemanticKey = entry.semanticKey.trim()
            if (normalizedSemanticKey.isEmpty()) continue
            val normalized = JapaneseSortText.normalizeReadingKey(selector(entry)) ?: continue
            val current = winners[normalizedSemanticKey]
            if (current == null || isNewer(entry, current.first)) {
                winners[normalizedSemanticKey] = entry to normalized
            }
        }
        return winners.mapValues { it.value.second }
    }

    private fun isNewer(candidate: TrackSortKeyEntity, current: TrackSortKeyEntity): Boolean =
        candidate.updatedAtMs > current.updatedAtMs ||
            (
                candidate.updatedAtMs == current.updatedAtMs &&
                    candidate.trackFingerprint > current.trackFingerprint
                )
}
