package app.curetto.player.core.scanner

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.room3.withWriteTransaction
import app.curetto.player.core.database.CurettoDatabase
import app.curetto.player.core.database.dao.FilterRuleDao
import app.curetto.player.core.database.dao.PlayEventDao
import app.curetto.player.core.database.dao.PlaylistDao
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.dao.TrackOverrideDao
import app.curetto.player.core.database.dao.TrackSortKeyDao
import app.curetto.player.core.database.entity.PlaylistEntity
import app.curetto.player.core.database.entity.PlaylistTrackEntity
import app.curetto.player.core.database.entity.TrackOverrideEntity
import app.curetto.player.core.database.entity.TrackSortKeyEntity
import app.curetto.player.core.database.toDomain
import app.curetto.player.core.database.toEntity
import app.curetto.player.core.database.toRecord
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.BackupRepository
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
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * SAF backup/restore of the global library state as `curetto-backup-v1.json`.
 *
 * Exported content: meta (format marker, schemaVersion 1, app version, export timestamp), every
 * play event, all playlists with their entries, filter rules, track overrides and user
 * preferences. Filter rules export includes every non-preset rule plus any preset rule whose
 * enabled state differs from the seeded default (presets themselves are recreated locally, so
 * unchanged presets are not duplicated in backups).
 *
 * Import is idempotent: play events use the `eventUuid` unique index with IGNORE, playlists are
 * merged by `playlistUuid` (appending only entries not already present), rules are skipped when
 * an equivalent rule exists and presets only get their enabled flag updated. Playlist entries
 * are relinked against the current library by fingerprint first, then by semanticKey with a
 * 2 second duration tolerance; entries resolved through the fallback have their fingerprint and
 * semanticKey rewritten to the local track and are counted in `relinkedTracksCount`.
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
    private val trackDao: TrackDao,
    private val preferencesRepository: PreferencesRepository,
    private val scanner: LibraryScanner
) : BackupRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun exportBackupToUri(outputUriString: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val backup = buildBackup()
                val uri = Uri.parse(outputUriString)
                val output = context.contentResolver.openOutputStream(uri, "wt")
                    ?: throw IOException("Unable to open output stream: $outputUriString")
                output.use { stream ->
                    writeBackupJson(
                        writer = stream.bufferedWriter(Charsets.UTF_8),
                        json = json,
                        meta = backup.meta,
                        playlists = backup.playlists,
                        filterRules = backup.filterRules,
                        trackOverrides = backup.trackOverrides,
                        trackSortKeys = backup.trackSortKeys,
                        userPreferences = backup.userPreferences,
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
                val uri = Uri.parse(inputUriString)
                val accumulator = PlayEventImportAccumulator(
                    batchSize = PLAY_EVENT_BATCH_SIZE,
                    entityFor = { dto -> dto.toRecord().toEntity() },
                    insertBatch = { events -> playEventDao.insertAll(events) }
                )
                // The input stream is opened exactly once, inside this transaction, so import
                // does not depend on a provider allowing the stream to be reopened. The meta
                // member is validated as soon as it is streamed; any failure (unsupported schema,
                // malformed JSON, a DAO error) rolls back play events already inserted by the
                // accumulator, including events streamed before a meta member that comes last.
                val (importResult, userPreferences) = database.withWriteTransaction {
                    val backup = context.contentResolver.openInputStream(uri)?.use { stream ->
                        readBackupDocument(
                            reader = stream.bufferedReader(Charsets.UTF_8),
                            json = json,
                            onPlayEvent = { dto -> accumulator.add(dto) },
                            validateMeta = { meta ->
                                require(meta.schemaVersion in 1..BACKUP_SCHEMA_VERSION) {
                                    "Unsupported backup schema version: ${meta.schemaVersion}"
                                }
                            }
                        )
                    } ?: throw IOException("Unable to open input stream: $inputUriString")
                    val (insertedEvents, skippedEvents) = accumulator.finish()
                    applyImportInTransaction(
                        backup = backup,
                        insertedEvents = insertedEvents,
                        skippedEvents = skippedEvents
                    ) to backup.userPreferences
                }
                // Only after the transaction has committed do we touch preferences or filters.
                userPreferences?.let { applyPreferences(it) }
                scanner.reapplyFilters()
                Result.success(importResult)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private suspend fun buildBackup(): BackupExportHeader {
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
        val preferences = preferencesRepository.observePreferences().first()
        return BackupExportHeader(
            meta = BackupMetaDto(
                format = BACKUP_FORMAT,
                schemaVersion = BACKUP_SCHEMA_VERSION,
                appVersion = readAppVersion(),
                exportedAtMs = System.currentTimeMillis()
            ),
            playlists = playlistDtos,
            filterRules = rules,
            trackOverrides = overrides,
            trackSortKeys = sortKeys,
            userPreferences = preferences.toDto()
        )
    }

    /**
     * Applies all imported database state. The caller must already hold a write transaction, so
     * this method must not open a nested one.
     */
    private suspend fun applyImportInTransaction(
        backup: BackupImportData,
        insertedEvents: Int,
        skippedEvents: Int
    ): ImportResult {
        var mergedPlaylists = 0
        var importedRules = 0
        var relinkedTracks = 0
        val index = TrackIndex(trackDao.getAllTrackProjections())
        for (playlistDto in backup.playlists) {
            mergedPlaylists++
            relinkedTracks += mergePlaylist(playlistDto, index)
        }
        importedRules = importRules(backup.filterRules)
        for (override in backup.trackOverrides) {
            trackOverrideDao.upsert(
                TrackOverrideEntity(
                    trackFingerprint = override.trackFingerprint,
                    isForceIncluded = override.isForceIncluded
                )
            )
            trackDao.setForceIncludedByFingerprint(
                override.trackFingerprint,
                override.isForceIncluded
            )
        }
        importTrackSortKeys(backup.trackSortKeys)
        return ImportResult(
            insertedPlayEvents = insertedEvents,
            skippedDuplicateEvents = skippedEvents,
            mergedPlaylists = mergedPlaylists,
            importedRules = importedRules,
            relinkedTracksCount = relinkedTracks
        )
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
        trackSortKeyDao.upsertAndSyncTracks(entries)
    }

    private suspend fun mergePlaylist(playlistDto: BackupPlaylistDto, index: TrackIndex): Int {
        val sortedEntries = playlistDto.entries.sortedBy { it.position }
        val existing = playlistDao.findByUuid(playlistDto.playlistUuid)
        if (existing == null) {
            val playlistId = playlistDao.insertPlaylist(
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
            var position = 0
            var relinked = 0
            val entities = ArrayList<PlaylistTrackEntity>()
            for (entry in sortedEntries) {
                val (relinkedEntry, wasRelinked) = relinkEntry(entry, index)
                if (wasRelinked) relinked++
                entities.add(
                    PlaylistTrackEntity(
                        playlistId = playlistId,
                        position = position++,
                        trackFingerprint = relinkedEntry.trackFingerprint,
                        semanticKey = relinkedEntry.semanticKey,
                        titleSnapshot = entry.titleSnapshot,
                        artistSnapshot = entry.artistSnapshot
                    )
                )
            }
            if (entities.isNotEmpty()) playlistDao.insertEntries(entities)
            return relinked
        }
        val existingEntries = playlistDao.getEntries(existing.id)
        val existingFingerprints = existingEntries.map { it.trackFingerprint }.toMutableSet()
        val existingSemanticKeys = existingEntries.map { it.semanticKey }.toMutableSet()
        var position = (existingEntries.maxOfOrNull { it.position } ?: -1) + 1
        var relinked = 0
        val toAdd = ArrayList<PlaylistTrackEntity>()
        for (entry in sortedEntries) {
            val (relinkedEntry, wasRelinked) = relinkEntry(entry, index)
            val duplicate = if (relinkedEntry.trackFingerprint.isNotBlank()) {
                relinkedEntry.trackFingerprint in existingFingerprints
            } else {
                relinkedEntry.semanticKey in existingSemanticKeys
            }
            if (duplicate) continue
            existingFingerprints.add(relinkedEntry.trackFingerprint)
            existingSemanticKeys.add(relinkedEntry.semanticKey)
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
        val mergedUpdatedAt = maxOf(existing.updatedAtMs, playlistDto.updatedAtMs)
        if (mergedUpdatedAt != existing.updatedAtMs) {
            playlistDao.updatePlaylist(existing.copy(updatedAtMs = mergedUpdatedAt))
        }
        return relinked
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
            if (rule.isPreset) {
                val preset = existing.firstOrNull { candidate ->
                    candidate.isPreset &&
                        candidate.name == rule.name &&
                        candidate.pattern == rule.pattern
                }
                if (preset != null) {
                    if (preset.isEnabled != rule.isEnabled) {
                        filterRuleDao.setEnabled(preset.id, rule.isEnabled)
                        val position = existing.indexOfFirst { it.id == preset.id }
                        if (position >= 0) {
                            existing[position] = preset.copy(isEnabled = rule.isEnabled)
                        }
                        imported++
                    }
                    continue
                }
            }
            val newRule = rule.copy(id = 0L)
            val newId = filterRuleDao.upsert(newRule.toEntity())
            existing.add(newRule.copy(id = newId))
            imported++
        }
        return imported
    }

    private suspend fun applyPreferences(preferences: BackupUserPreferencesDto) {
        preferencesRepository.setWhitelistPaths(preferences.whitelistPaths)
        preferencesRepository.setAudioOffloading(preferences.audioOffloading)
        preferencesRepository.setArtworkColorMode(
            parseEnum(preferences.artworkColorMode, ArtworkColorMode.VIBRANT_FIRST)
        )
        preferencesRepository.setGridDensity(
            parseEnum(preferences.gridDensity, GridDensity.STANDARD)
        )
        preferencesRepository.setPinyinFallbackForHan(preferences.pinyinFallbackForHan)
        val trackSortField = parseEnum(preferences.trackSortField, TrackSortField.TITLE)
        preferencesRepository.setTrackSort(
            trackSortField,
            parseEnum(preferences.trackSortDirection, trackSortField.defaultDirection)
        )
        val albumSortField = parseEnum(preferences.albumSortField, AlbumSortField.TITLE)
        preferencesRepository.setAlbumSort(
            albumSortField,
            parseEnum(preferences.albumSortDirection, albumSortField.defaultDirection)
        )
        val artistSortField = parseEnum(preferences.artistSortField, ArtistSortField.NAME)
        preferencesRepository.setArtistSort(
            artistSortField,
            parseEnum(preferences.artistSortDirection, artistSortField.defaultDirection)
        )
        val playlistSortField = parseEnum(preferences.playlistSortField, PlaylistSortField.NAME)
        preferencesRepository.setPlaylistSort(
            playlistSortField,
            parseEnum(preferences.playlistSortDirection, playlistSortField.defaultDirection)
        )
    }

    /**
     * Non-preset rules always export. A preset rule only exports when its enabled flag differs
     * from the seeded default; unknown presets are exported conservatively.
     */
    private fun shouldExportRule(rule: FilterRule): Boolean {
        if (!rule.isPreset) return true
        val defaultEnabled = defaultPresetEnabled(rule) ?: return true
        return rule.isEnabled != defaultEnabled
    }

    private fun defaultPresetEnabled(rule: FilterRule): Boolean? = when {
        rule.name == "Off Vocal" || rule.pattern == "off vocal|オフボーカル" -> true
        rule.name == "Instrumental" || rule.pattern == "instrumental|\\binst\\.|インスト" -> true
        rule.name == "Karaoke" || rule.pattern == "karaoke|カラオケ" -> true
        rule.name == "TV MIX / TV Size" || rule.pattern == "tv mix|tv size" -> true
        rule.name == "Voice Track / 广播剧" || rule.pattern == "voice track|ミニドラマ|ドラマ" -> false
        else -> null
    }

    private fun readAppVersion(): String = try {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0L)
            )
        } else {
            getLegacyPackageInfo(context.packageName)
        }
        info.versionName ?: "unknown"
    } catch (e: Exception) {
        "unknown"
    }

    @Suppress("DEPRECATION")
    private fun getLegacyPackageInfo(packageName: String) =
        context.packageManager.getPackageInfo(packageName, 0)

    private inline fun <reified T : Enum<T>> parseEnum(name: String, fallback: T): T =
        enumValues<T>().firstOrNull { it.name.equals(name, ignoreCase = true) } ?: fallback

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
        listenedMs = listenedMs,
        trackDurationMs = trackDurationMs,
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
        val parsedMatchType = enumValues<RuleMatchType>().firstOrNull { it.name == matchType }
            ?: return null
        val parsedTargetField = enumValues<RuleTargetField>().firstOrNull { it.name == targetField }
            ?: return null
        if (name.isBlank() && pattern.isBlank()) return null
        if (pattern.isBlank() && maxDurationSec == null) return null
        return FilterRule(
            id = 0L,
            name = name,
            pattern = pattern,
            matchType = parsedMatchType,
            targetField = parsedTargetField,
            maxDurationSec = maxDurationSec,
            isEnabled = isEnabled,
            isPreset = isPreset
        )
    }

    private fun UserPreferences.toDto(): BackupUserPreferencesDto = BackupUserPreferencesDto(
        whitelistPaths = whitelistPaths,
        audioOffloading = audioOffloading,
        artworkColorMode = artworkColorMode.name,
        gridDensity = gridDensity.name,
        pinyinFallbackForHan = pinyinFallbackForHan,
        trackSortField = trackSortField.name,
        trackSortDirection = trackSortDirection.name,
        albumSortField = albumSortField.name,
        albumSortDirection = albumSortDirection.name,
        artistSortField = artistSortField.name,
        artistSortDirection = artistSortDirection.name,
        playlistSortField = playlistSortField.name,
        playlistSortDirection = playlistSortDirection.name
    )

    private companion object {
        const val PLAY_EVENT_BATCH_SIZE = 500
    }
}
