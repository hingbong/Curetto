package app.curetto.player.core.scanner

import android.content.Context
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.room3.withReadTransaction
import app.curetto.player.core.database.CurettoDatabase
import app.curetto.player.core.database.PresetFilterRule
import app.curetto.player.core.database.PresetFilterRules
import app.curetto.player.core.database.dao.FilterRuleDao
import app.curetto.player.core.database.dao.PlayEventDao
import app.curetto.player.core.database.dao.PlaylistDao
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.dao.TrackLyricsPreferenceDao
import app.curetto.player.core.database.dao.TrackOverrideDao
import app.curetto.player.core.database.dao.TrackSortKeyDao
import app.curetto.player.core.database.entity.PlaylistEntity
import app.curetto.player.core.database.entity.PlaylistTrackEntity
import app.curetto.player.core.database.entity.TrackLyricsPreferenceEntity
import app.curetto.player.core.database.entity.TrackOverrideEntity
import app.curetto.player.core.database.entity.TrackSortKeyEntity
import app.curetto.player.core.database.toDomain
import app.curetto.player.core.database.toEntity
import app.curetto.player.core.database.toRecord
import app.curetto.player.core.datastore.UserPreferencesRepairState
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.AppBuildInfo
import app.curetto.player.core.model.AppThemeMode
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.BackupRepository
import app.curetto.player.core.model.FilterPatternPolicy
import app.curetto.player.core.model.FilterRule
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.ImportResult
import app.curetto.player.core.model.PlayEndReason
import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.RuleMatchType
import app.curetto.player.core.model.RuleTargetField
import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.UserPreferences
import app.curetto.player.core.model.WhitelistPathPolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.enums.enumEntries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * SAF backup/restore of the global library state as `curetto-backup-v1.json`.
 *
 * Exported content: meta (format marker, schemaVersion 1, app version, export timestamp), every
 * play event, all playlists with their entries, filter rules, track overrides and user
 * preferences. Filter rules export includes every non-preset rule plus any preset rule whose
 * enabled state differs from the seeded default (presets themselves are recreated locally, so
 * unchanged presets are not duplicated in backups).
 *
 * Export reads the database inside one transaction so the header and the streamed play events
 * describe the same snapshot, and writes to a temporary file that is copied over the destination
 * only once it is complete, so a failed export never destroys the previous backup.
 *
 * Import is idempotent: play events are decoded in bounded streaming batches and written with
 * the `eventUuid` unique index using IGNORE inside one write transaction together with all other
 * tables and the filter exclusion re-evaluation, so any decode, limit or database failure rolls
 * the whole restore back. Playlists are merged by `playlistUuid` (appending only entries not
 * already present), rules are skipped when an equivalent rule exists and presets only get their
 * enabled flag updated. Sort keys keep newer local rows (`protectNewer`) and an existing override
 * row is never overwritten. User preferences are applied to DataStore after the database commit;
 * preferences that omit a whitelist keep the local whitelist. Playlist entries are relinked
 * against the current library by fingerprint first, then by semanticKey with a 2 second duration
 * tolerance; entries resolved through the fallback have their fingerprint and semanticKey
 * rewritten to the local track and are counted in `relinkedTracksCount`.
 */
@Singleton
class BackupRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: CurettoDatabase,
    private val playEventDao: PlayEventDao,
    private val playlistDao: PlaylistDao,
    private val filterRuleDao: FilterRuleDao,
    private val trackOverrideDao: TrackOverrideDao,
    private val trackSortKeyDao: TrackSortKeyDao,
    private val trackLyricsPreferenceDao: TrackLyricsPreferenceDao,
    private val trackDao: TrackDao,
    private val preferencesRepository: PreferencesRepository,
    private val preferencesRepairState: UserPreferencesRepairState,
    private val scanner: LibraryScanner,
    private val buildInfo: AppBuildInfo
) : BackupRepository {
    private val json = backupJson()

    override suspend fun exportBackupToUri(outputUriString: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                if (preferencesRepairState.wasRepairedFromCorruption()) {
                    return@withContext Result.failure(
                        IOException(
                            "Preferences were repaired from corruption; " +
                                "re-confirm or reset scan folders before exporting a backup."
                        )
                    )
                }
                val uri = outputUriString.toUri()
                val preferences = preferencesRepository.readPreferences()
                val tempFile = File.createTempFile(EXPORT_TEMP_PREFIX, ".json", context.cacheDir)
                try {
                    tempFile.outputStream().bufferedWriter(Charsets.UTF_8).use { writer ->
                        database.withReadTransaction {
                            val backup = buildBackup(preferences)
                            writeBackupJson(
                                writer = writer,
                                json = json,
                                meta = backup.meta,
                                playlists = backup.playlists,
                                filterRules = backup.filterRules,
                                trackOverrides = backup.trackOverrides,
                                trackSortKeys = backup.trackSortKeys,
                                userPreferences = backup.userPreferences,
                                trackLyricsPreferences = backup.trackLyricsPreferences,
                                writePlayEvents = { emit ->
                                    var lastId = 0L
                                    while (true) {
                                        val batch = playEventDao.getAfterId(
                                            afterId = lastId,
                                            limit = PLAY_EVENT_BATCH_SIZE
                                        )
                                        if (batch.isEmpty()) break
                                        lastId = batch.last().id
                                        for (entity in batch) {
                                            emit(entity.toRecord().toDto())
                                        }
                                    }
                                }
                            )
                        }
                    }
                    val output = context.contentResolver.openOutputStream(uri, "wt")
                        ?: throw IOException("Unable to open output stream: $outputUriString")
                    output.use { stream ->
                        tempFile.inputStream().use { input -> input.copyTo(stream) }
                    }
                } finally {
                    tempFile.delete()
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    override suspend fun importBackupFromUri(inputUriString: String): Result<ImportResult> =
        withContext(Dispatchers.IO) {
            try {
                val uri = inputUriString.toUri()
                val declaredSize = try {
                    context.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.SIZE),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIndex >= 0 && cursor.moveToFirst() && !cursor.isNull(sizeIndex)) {
                            cursor.getLong(sizeIndex)
                        } else {
                            null
                        }
                    }
                } catch (_: Exception) {
                    null
                }
                if (declaredSize != null && declaredSize > MAX_IMPORT_BACKUP_BYTES) {
                    throw IOException(BACKUP_TOO_LARGE_MESSAGE)
                }
                // Copy the SAF stream to a local temp file before acquiring scanMutex or the
                // SQLite write lock so slow SAF I/O never stalls scans, writes, or cancellation.
                val tempFile = File.createTempFile(IMPORT_TEMP_PREFIX, ".json", context.cacheDir)
                val (userPreferences, importResult) = try {
                    val inputStream = context.contentResolver.openInputStream(uri)
                        ?: throw IOException("Unable to open input stream: $inputUriString")
                    inputStream.use { input ->
                        tempFile.outputStream().use { output ->
                            copyWithCancellation(input, output)
                        }
                    }
                    // Play-event batches, all other tables and the filter exclusion re-evaluation
                    // run in one write transaction owned by runBackupImportWithFilters.
                    // TrackIndex is built inside scanMutex so it never sees a pre-migration state.
                    scanner.runBackupImportWithFilters {
                        val index = TrackIndex(trackDao.getAllTrackProjections())
                        tempFile.inputStream().use { stream ->
                            val accumulator = PlayEventImportAccumulator(
                                batchSize = PLAY_EVENT_BATCH_SIZE,
                                entityFor = { dto -> dto.toRecord().toEntity() },
                                insertBatch = { events -> playEventDao.insertAll(events) }
                            )
                            val header = readBackupDocumentStreaming(
                                stream = stream,
                                json = json,
                                validateMeta = ::validateMeta,
                                onPlayEvents = { batch ->
                                    for (event in batch) accumulator.add(event)
                                }
                            )
                            val (insertedEvents, skippedEvents) = accumulator.finish()
                            val result = applyImportInTransaction(
                                backup = header,
                                insertedEvents = insertedEvents,
                                skippedEvents = skippedEvents,
                                index = index
                            )
                            header.userPreferences to result
                        }
                    }
                } finally {
                    tempFile.delete()
                }
                // Database rows and filter exclusion flags committed atomically above. Preferences
                // live in DataStore outside Room: a preference failure after commit must not be
                // reported as a failed restore of data that has already been committed.
                val result = if (userPreferences != null) {
                    try {
                        applyPreferences(userPreferences, importResult)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(LOG_TAG, "Failed to apply imported preferences after commit", e)
                        importResult.copy(preferencesApplied = false)
                    }
                } else {
                    importResult
                }
                Result.success(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun validateMeta(meta: BackupMetaDto) {
        require(meta.schemaVersion in 1..BACKUP_SCHEMA_VERSION) {
            "Unsupported backup schema version: ${meta.schemaVersion}"
        }
        require(meta.format == BACKUP_FORMAT) {
            "Unsupported backup format: ${meta.format}"
        }
    }

    private suspend fun buildBackup(preferences: UserPreferences): BackupExportHeader {
        val playlists = playlistDao.getAllPlaylists()
        val entriesByPlaylist = playlistDao.getAllEntries().groupBy { it.playlistId }
        val playlistDtos = playlists.map { playlist ->
            BackupPlaylistDto(
                playlistUuid = playlist.playlistUuid,
                name = playlist.name,
                updatedAtMs = playlist.updatedAtMs,
                entries = entriesByPlaylist[playlist.id].orEmpty()
                    .sortedBy { it.position }
                    .map { entry ->
                        BackupPlaylistEntryDto(
                            position = entry.position,
                            trackFingerprint = entry.trackFingerprint,
                            semanticKey = entry.semanticKey,
                            titleSnapshot = entry.titleSnapshot,
                            artistSnapshot = entry.artistSnapshot
                        )
                    }
            )
        }
        val rules = filterRuleDao.getRules()
            .map { it.toDomain() }
            .filter { shouldExportRule(it) }
            .map { it.toDto() }
        val overrides = trackOverrideDao.getOverrides().map { override ->
            BackupTrackOverrideDto(
                trackFingerprint = override.trackFingerprint,
                isForceIncluded = override.isForceIncluded
            )
        }
        val sortKeys = trackSortKeyDao.getAll()
            .sortedBy { it.trackFingerprint }
            .map { sortKey ->
                BackupTrackSortKeyDto(
                    trackFingerprint = sortKey.trackFingerprint,
                    semanticKey = sortKey.semanticKey,
                    titleSortKey = sortKey.titleSortKey,
                    artistSortKey = sortKey.artistSortKey,
                    updatedAtMs = sortKey.updatedAtMs
                )
            }
        val lyricsPreferences = trackLyricsPreferenceDao.getAll()
            .sortedBy { it.trackFingerprint }
            .map { pref ->
                BackupTrackLyricsPreferenceDto(
                    trackFingerprint = pref.trackFingerprint,
                    semanticKey = pref.semanticKey,
                    selectionMode = pref.selectionMode,
                    selectedFileName = pref.selectedFileName,
                    offsetMs = pref.offsetMs,
                    updatedAtMs = pref.updatedAtMs
                )
            }
        return BackupExportHeader(
            meta = BackupMetaDto(
                format = BACKUP_FORMAT,
                schemaVersion = BACKUP_SCHEMA_VERSION,
                appVersion = buildInfo.appVersion,
                exportedAtMs = System.currentTimeMillis()
            ),
            playlists = playlistDtos,
            filterRules = rules,
            trackOverrides = overrides,
            trackSortKeys = sortKeys,
            userPreferences = preferences.toDto(),
            trackLyricsPreferences = lyricsPreferences
        )
    }

    /**
     * Applies all imported database state. The caller must already hold a write transaction, so
     * this method must not open a nested one.
     */
    private suspend fun applyImportInTransaction(
        backup: BackupImportHeader,
        insertedEvents: Int,
        skippedEvents: Int,
        index: TrackIndex
    ): ImportResult {
        val mergedPlaylistUuids = HashSet<String>()
        var importedRules = 0
        var relinkedTracks = 0
        for (playlistDto in backup.playlists) {
            val outcome = mergePlaylist(playlistDto, index)
            if (outcome.merged) {
                mergedPlaylistUuids.add(playlistDto.playlistUuid)
            }
            relinkedTracks += outcome.relinkedCount
        }
        importedRules = importRules(backup.filterRules)
        importOverrides(backup.trackOverrides)
        importTrackSortKeys(backup.trackSortKeys)
        importTrackLyricsPreferences(backup.trackLyricsPreferences)
        return ImportResult(
            insertedPlayEvents = insertedEvents,
            skippedDuplicateEvents = skippedEvents,
            mergedPlaylists = mergedPlaylistUuids.size,
            importedRules = importedRules,
            relinkedTracksCount = relinkedTracks
        )
    }

    /**
     * `track_overrides` carries no timestamp, so an override that already exists locally is kept:
     * restoring an older backup must not revert a newer force-include toggle. Rows the device does
     * not have yet are batch-inserted; `runBackupImportWithFilters` reapplies filters right after.
     */
    private suspend fun importOverrides(overrides: List<BackupTrackOverrideDto>) {
        if (overrides.isEmpty()) return
        val known = trackOverrideDao.getOverrides().map { it.trackFingerprint }.toHashSet()
        val toInsert = ArrayList<TrackOverrideEntity>()
        for (override in overrides) {
            if (override.trackFingerprint.isBlank()) continue
            if (!known.add(override.trackFingerprint)) continue
            toInsert.add(
                TrackOverrideEntity(
                    trackFingerprint = override.trackFingerprint,
                    isForceIncluded = override.isForceIncluded
                )
            )
        }
        if (toInsert.isNotEmpty()) {
            trackOverrideDao.upsertAll(toInsert)
        }
    }

    private suspend fun importTrackSortKeys(sortKeys: List<BackupTrackSortKeyDto>) {
        if (sortKeys.isEmpty()) return
        val entries = sortKeys
            .filter { it.trackFingerprint.isNotBlank() }
            .map { sortKey ->
                TrackSortKeyEntity(
                    trackFingerprint = sortKey.trackFingerprint,
                    semanticKey = sortKey.semanticKey,
                    titleSortKey = sortKey.titleSortKey,
                    artistSortKey = sortKey.artistSortKey,
                    updatedAtMs = sortKey.updatedAtMs
                )
            }
        trackSortKeyDao.upsertAndSyncTracks(entries, protectNewer = true)
    }

    private suspend fun importTrackLyricsPreferences(
        preferences: List<BackupTrackLyricsPreferenceDto>
    ) {
        if (preferences.isEmpty()) return
        val entries = preferences
            .filter { it.trackFingerprint.isNotBlank() }
            .map { pref ->
                TrackLyricsPreferenceEntity(
                    trackFingerprint = pref.trackFingerprint,
                    semanticKey = pref.semanticKey,
                    selectionMode = pref.selectionMode,
                    selectedFileName = pref.selectedFileName,
                    offsetMs = pref.offsetMs,
                    updatedAtMs = pref.updatedAtMs
                )
            }
        trackLyricsPreferenceDao.importPreferences(entries, protectNewer = true)
    }

    private suspend fun mergePlaylist(
        playlistDto: BackupPlaylistDto,
        index: TrackIndex
    ): PlaylistMergeOutcome {
        if (playlistDto.playlistUuid.isBlank()) {
            return PlaylistMergeOutcome(merged = false, relinkedCount = 0)
        }
        val sortedEntries = playlistDto.entries.sortedBy { it.position }
        val existing = playlistDao.findByUuid(playlistDto.playlistUuid)
        if (existing != null) {
            return mergeIntoExistingPlaylist(existing, playlistDto, sortedEntries, index)
        }
        val insertedId = playlistDao.insertPlaylist(
            PlaylistEntity(
                playlistUuid = playlistDto.playlistUuid,
                name = playlistDto.name.ifBlank {
                    ContextCompat.getContextForLanguage(context)
                        .getString(R.string.default_playlist_name)
                },
                updatedAtMs = if (playlistDto.updatedAtMs > 0L) {
                    playlistDto.updatedAtMs
                } else {
                    System.currentTimeMillis()
                }
            )
        )
        // The insert is IGNORE on the unique uuid, so a concurrent writer can turn it into a
        // no-op that returns -1; the entries then belong to the row that already exists.
        if (insertedId <= 0L) {
            val raced = playlistDao.findByUuid(playlistDto.playlistUuid)
            if (raced == null) {
                Log.w(LOG_TAG, "Unable to create playlist ${playlistDto.playlistUuid}")
                return PlaylistMergeOutcome(merged = false, relinkedCount = 0)
            }
            return mergeIntoExistingPlaylist(raced, playlistDto, sortedEntries, index)
        }
        var position = playlistDao.maxPosition(insertedId) + 1
        var relinked = 0
        val entities = ArrayList<PlaylistTrackEntity>()
        for (entry in sortedEntries) {
            val (relinkedEntry, wasRelinked) = relinkEntry(entry, index)
            if (wasRelinked) relinked++
            entities.add(
                PlaylistTrackEntity(
                    playlistId = insertedId,
                    position = position++,
                    trackFingerprint = relinkedEntry.trackFingerprint,
                    semanticKey = relinkedEntry.semanticKey,
                    titleSnapshot = entry.titleSnapshot,
                    artistSnapshot = entry.artistSnapshot
                )
            )
        }
        if (entities.isNotEmpty()) playlistDao.insertEntries(entities)
        return PlaylistMergeOutcome(merged = true, relinkedCount = relinked)
    }

    private suspend fun mergeIntoExistingPlaylist(
        existing: PlaylistEntity,
        playlistDto: BackupPlaylistDto,
        sortedEntries: List<BackupPlaylistEntryDto>,
        index: TrackIndex
    ): PlaylistMergeOutcome {
        val existingEntries = playlistDao.getEntries(existing.id)
        val remainingExistingCounts = HashMap<String, Int>()
        for (entry in existingEntries) {
            val key = playlistEntryIdentityKey(
                trackFingerprint = entry.trackFingerprint,
                semanticKey = entry.semanticKey,
                titleSnapshot = entry.titleSnapshot,
                artistSnapshot = entry.artistSnapshot,
                index = index
            )
            remainingExistingCounts[key] = (remainingExistingCounts[key] ?: 0) + 1
        }
        var position = (existingEntries.maxOfOrNull { it.position } ?: -1) + 1
        var relinked = 0
        val toAdd = ArrayList<PlaylistTrackEntity>()
        for (entry in sortedEntries) {
            val (relinkedEntry, wasRelinked) = relinkEntry(entry, index)
            val key = playlistEntryIdentityKey(
                trackFingerprint = relinkedEntry.trackFingerprint,
                semanticKey = relinkedEntry.semanticKey,
                titleSnapshot = entry.titleSnapshot,
                artistSnapshot = entry.artistSnapshot,
                index = index
            )
            val fallbackSkKey = relinkedEntry.semanticKey
                .takeIf { it.isNotBlank() }
                ?.let { "sk:$it" }
            val matchedKey = when {
                (remainingExistingCounts[key] ?: 0) > 0 -> key
                fallbackSkKey != null &&
                    fallbackSkKey != key &&
                    (remainingExistingCounts[fallbackSkKey] ?: 0) > 0 -> fallbackSkKey
                else -> null
            }
            if (matchedKey != null) {
                val remaining = (remainingExistingCounts[matchedKey] ?: 0) - 1
                if (remaining > 0) {
                    remainingExistingCounts[matchedKey] = remaining
                } else {
                    remainingExistingCounts.remove(matchedKey)
                }
                continue
            }
            toAdd.add(
                PlaylistTrackEntity(
                    playlistId = existing.id,
                    position = position++,
                    trackFingerprint = relinkedEntry.trackFingerprint,
                    semanticKey = relinkedEntry.semanticKey,
                    titleSnapshot = entry.titleSnapshot,
                    artistSnapshot = entry.artistSnapshot
                )
            )
            if (wasRelinked) relinked++
        }
        if (toAdd.isNotEmpty()) playlistDao.insertEntries(toAdd)
        val mergedName = if (
            playlistDto.updatedAtMs > existing.updatedAtMs && playlistDto.name.isNotBlank()
        ) {
            playlistDto.name
        } else {
            existing.name
        }
        val mergedUpdatedAt = maxOf(existing.updatedAtMs, playlistDto.updatedAtMs)
        if (mergedUpdatedAt != existing.updatedAtMs || mergedName != existing.name) {
            playlistDao.updatePlaylist(
                existing.copy(name = mergedName, updatedAtMs = mergedUpdatedAt)
            )
        }
        return PlaylistMergeOutcome(merged = true, relinkedCount = relinked)
    }

    private fun playlistEntryIdentityKey(
        trackFingerprint: String,
        semanticKey: String,
        titleSnapshot: String,
        artistSnapshot: String,
        index: TrackIndex
    ): String {
        val resolved = index.resolve(trackFingerprint, semanticKey)
        val resolvedFp = resolved?.trackFingerprint?.takeIf { it.isNotBlank() }
        return when {
            resolvedFp != null -> "fp:$resolvedFp"
            trackFingerprint.isNotBlank() -> "fp:$trackFingerprint"
            semanticKey.isNotBlank() -> "sk:$semanticKey"
            else -> "raw:$titleSnapshot|$artistSnapshot"
        }
    }

    private fun relinkEntry(
        entry: BackupPlaylistEntryDto,
        index: TrackIndex
    ): Pair<BackupPlaylistEntryDto, Boolean> {
        val resolved = index.resolve(entry.trackFingerprint, entry.semanticKey)
            ?: return entry to false
        val relinked = resolved.trackFingerprint != entry.trackFingerprint
        val updated = entry.copy(
            trackFingerprint = resolved.trackFingerprint,
            semanticKey = resolved.semanticKey
        )
        return updated to relinked
    }

    private suspend fun importRules(ruleDtos: List<BackupFilterRuleDto>): Int {
        if (ruleDtos.isEmpty()) return 0
        val existing = filterRuleDao.getRules().map { it.toDomain() }.toMutableList()
        var imported = 0
        for (dto in ruleDtos) {
            val rule = dto.toDomainOrNull() ?: continue
            val exact = existing.firstOrNull { candidate ->
                candidate.name == rule.name &&
                    candidate.pattern == rule.pattern &&
                    candidate.matchType == rule.matchType &&
                    candidate.targetField == rule.targetField &&
                    candidate.maxDurationSec == rule.maxDurationSec
            }
            if (exact != null) {
                if (exact.isPreset && rule.isPreset && exact.isEnabled != rule.isEnabled) {
                    filterRuleDao.setEnabled(exact.id, rule.isEnabled)
                    val position = existing.indexOfFirst { it.id == exact.id }
                    if (position >= 0) existing[position] = exact.copy(isEnabled = rule.isEnabled)
                    imported++
                }
                continue
            }
            val newRule = rule.copy(id = 0L)
            val newId = filterRuleDao.upsert(newRule.toEntity())
            existing.add(newRule.copy(id = newId))
            imported++
        }
        return imported
    }

    private suspend fun applyPreferences(
        preferences: BackupUserPreferencesDto,
        result: ImportResult
    ): ImportResult {
        val sanitizedWhitelist = WhitelistPathPolicy.normalizeList(preferences.whitelistPaths)
        val wasRepaired = try {
            preferencesRepairState.wasRepairedFromCorruption()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        val previousWhitelist = try {
            WhitelistPathPolicy.normalizeList(
                preferencesRepository.readPreferences().whitelistPaths
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val trackSortField = parseEnum(preferences.trackSortField, TrackSortField.TITLE)
        val albumSortField = parseEnum(preferences.albumSortField, AlbumSortField.TITLE)
        val artistSortField = parseEnum(preferences.artistSortField, ArtistSortField.NAME)
        val playlistSortField = parseEnum(preferences.playlistSortField, PlaylistSortField.NAME)
        val whitelistApplied = preferencesRepository.applyImportedPreferences(
            UserPreferences(
                whitelistPaths = sanitizedWhitelist,
                audioOffloading = preferences.audioOffloading,
                artworkColorMode = parseEnum(
                    preferences.artworkColorMode,
                    ArtworkColorMode.VIBRANT_FIRST
                ),
                themeMode = parseEnum(preferences.themeMode, AppThemeMode.SYSTEM),
                gridDensity = parseEnum(preferences.gridDensity, GridDensity.STANDARD),
                trackSortField = trackSortField,
                trackSortDirection = parseEnum(
                    preferences.trackSortDirection,
                    trackSortField.defaultDirection
                ),
                albumSortField = albumSortField,
                albumSortDirection = parseEnum(
                    preferences.albumSortDirection,
                    albumSortField.defaultDirection
                ),
                artistSortField = artistSortField,
                artistSortDirection = parseEnum(
                    preferences.artistSortDirection,
                    artistSortField.defaultDirection
                ),
                playlistSortField = playlistSortField,
                playlistSortDirection = parseEnum(
                    preferences.playlistSortDirection,
                    playlistSortField.defaultDirection
                )
            )
        )
        if (!whitelistApplied && preferences.whitelistPaths.isNotEmpty()) {
            Log.w(
                LOG_TAG,
                "No usable folders in backup, keeping local folders"
            )
        }
        return result.withRestoredFolders(
            preferences.whitelistPaths,
            whitelistApplied = whitelistApplied,
            foldersDiffer = wasRepaired || previousWhitelist != sanitizedWhitelist
        )
    }

    /**
     * Non-preset rules always export. A preset rule only exports when its enabled flag differs
     * from the seeded default; unknown presets are exported conservatively.
     */
    private fun shouldExportRule(rule: FilterRule): Boolean {
        if (!rule.isPreset) return true
        val defaultEnabled = matchingPreset(rule)?.isEnabled ?: return true
        return rule.isEnabled != defaultEnabled
    }

    private fun matchingPreset(rule: FilterRule): PresetFilterRule? {
        if (rule.maxDurationSec != null) return null
        return PresetFilterRules.all.firstOrNull { preset ->
            preset.name == rule.name &&
                preset.pattern == rule.pattern &&
                preset.matchType == rule.matchType &&
                preset.targetField == rule.targetField
        }
    }

    private inline fun <reified T : Enum<T>> parseEnum(name: String, fallback: T): T =
        enumEntries<T>().firstOrNull { it.name.equals(name, ignoreCase = true) } ?: fallback

    private fun parsePlayEndReason(value: String): PlayEndReason =
        PlayEndReason.entries.firstOrNull { it.name == value } ?: PlayEndReason.UNKNOWN

    private fun PlayEventRecord.toDto(): BackupPlayEventDto = BackupPlayEventDto(
        eventUuid = eventUuid,
        trackFingerprint = trackFingerprint,
        semanticKey = semanticKey,
        titleSnapshot = titleSnapshot,
        albumKeySnapshot = albumKeySnapshot,
        albumNameSnapshot = albumNameSnapshot,
        artistsSnapshot = artistsSnapshot,
        startedAtMs = startedAtMs,
        hourOfDay = hourOfDay,
        listenedMs = listenedMs,
        trackDurationMs = trackDurationMs,
        isValidPlay = isValidPlay,
        isHiRes = isHiRes,
        isManualSelection = isManualSelection,
        endReason = endReason.name
    )

    private fun BackupPlayEventDto.toRecord(): PlayEventRecord = PlayEventRecord(
        eventUuid = eventUuid,
        trackFingerprint = trackFingerprint,
        semanticKey = semanticKey,
        titleSnapshot = titleSnapshot,
        albumKeySnapshot = albumKeySnapshot,
        albumNameSnapshot = albumNameSnapshot,
        artistsSnapshot = artistsSnapshot,
        startedAtMs = startedAtMs,
        hourOfDay = hourOfDay,
        listenedMs = listenedMs.coerceAtLeast(0L),
        trackDurationMs = trackDurationMs.coerceAtLeast(0L),
        isValidPlay = isValidPlay,
        isHiRes = isHiRes,
        isManualSelection = isManualSelection,
        endReason = parsePlayEndReason(endReason)
    )

    private fun FilterRule.toDto(): BackupFilterRuleDto = BackupFilterRuleDto(
        name = name,
        pattern = pattern,
        matchType = matchType.name,
        targetField = targetField.name,
        maxDurationSec = maxDurationSec,
        isEnabled = isEnabled,
        isPreset = isPreset
    )

    private fun BackupFilterRuleDto.toDomainOrNull(): FilterRule? {
        val parsedMatchType = enumEntries<RuleMatchType>().firstOrNull { it.name == matchType }
            ?: return null
        val parsedTargetField = enumEntries<RuleTargetField>()
            .firstOrNull { it.name == targetField }
            ?: return null
        if (name.isBlank() && pattern.isBlank()) return null
        if (pattern.isBlank() && maxDurationSec == null) return null
        if (maxDurationSec != null && maxDurationSec <= 0) return null
        if (parsedMatchType == RuleMatchType.REGEX &&
            pattern.isNotBlank() &&
            FilterPatternPolicy.compileRegex(pattern) == null
        ) {
            return null
        }
        val candidate = FilterRule(
            id = 0L,
            name = name,
            pattern = pattern,
            matchType = parsedMatchType,
            targetField = parsedTargetField,
            maxDurationSec = maxDurationSec,
            isEnabled = isEnabled,
            isPreset = false
        )
        // Never let an unknown imported rule claim isPreset = true (UI blocks deleting presets).
        val verifiedPreset = isPreset && matchingPreset(candidate) != null
        return candidate.copy(isPreset = verifiedPreset)
    }

    internal suspend fun copyWithCancellation(
        input: InputStream,
        output: OutputStream,
        maxBytes: Long = MAX_IMPORT_BACKUP_BYTES
    ) {
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        var totalBytes = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = ByteStreams.readChunk(input, buffer, 0, buffer.size)
            if (read < 0) break
            if (totalBytes > maxBytes - read) throw IOException(BACKUP_TOO_LARGE_MESSAGE)
            totalBytes += read
            output.write(buffer, 0, read)
        }
        output.flush()
    }

    private fun UserPreferences.toDto(): BackupUserPreferencesDto = BackupUserPreferencesDto(
        whitelistPaths = whitelistPaths,
        audioOffloading = audioOffloading,
        artworkColorMode = artworkColorMode.name,
        themeMode = themeMode.name,
        gridDensity = gridDensity.name,
        trackSortField = trackSortField.name,
        trackSortDirection = trackSortDirection.name,
        albumSortField = albumSortField.name,
        albumSortDirection = albumSortDirection.name,
        artistSortField = artistSortField.name,
        artistSortDirection = artistSortDirection.name,
        playlistSortField = playlistSortField.name,
        playlistSortDirection = playlistSortDirection.name
    )

    private data class PlaylistMergeOutcome(val merged: Boolean, val relinkedCount: Int)

    private companion object {
        const val PLAY_EVENT_BATCH_SIZE = 500
        const val COPY_BUFFER_BYTES = 8 * 1024
        const val EXPORT_TEMP_PREFIX = "curetto-backup-export"
        const val IMPORT_TEMP_PREFIX = "curetto-backup-import"
        const val LOG_TAG = "BackupRepository"
        const val BACKUP_TOO_LARGE_MESSAGE =
            "Backup file exceeds the maximum supported size of 256 MB"
    }
}

internal fun ImportResult.withRestoredFolders(
    folders: List<String>,
    whitelistApplied: Boolean,
    foldersDiffer: Boolean
): ImportResult = copy(
    preferencesApplied = folders.isEmpty() || whitelistApplied,
    whitelistChanged = whitelistApplied && foldersDiffer
)
