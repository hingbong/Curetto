package app.curetto.player.core.scanner

import android.content.Context
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.room3.withWriteTransaction
import app.curetto.player.core.database.CurettoDatabase
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.dao.TrackExternalLyricsDao
import app.curetto.player.core.database.dao.TrackLyricsPreferenceDao
import app.curetto.player.core.database.entity.TrackExternalLyricsEntity
import app.curetto.player.core.database.entity.TrackLyricsPreferenceEntity
import app.curetto.player.core.database.toDomain
import app.curetto.player.core.database.toSummary
import app.curetto.player.core.model.EmbeddedLyricsCandidate
import app.curetto.player.core.model.ExternalLyricsFile
import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsDirectoryWriteAccess
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsRepository
import app.curetto.player.core.model.LyricsSaveResult
import app.curetto.player.core.model.LyricsSelectionMode
import app.curetto.player.core.model.LyricsTrackOverview
import app.curetto.player.core.model.TrackLyricsDetail
import app.curetto.player.core.model.TrackLyricsPreference
import app.curetto.player.core.model.embeddedLyricsFormatLabel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class LyricsRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: CurettoDatabase,
    private val trackDao: TrackDao,
    private val trackExternalLyricsDao: TrackExternalLyricsDao,
    private val trackLyricsPreferenceDao: TrackLyricsPreferenceDao,
    private val safLyricsFileManager: SafLyricsFileManager,
    private val mediaStoreScanner: MediaStoreScanner,
    private val scanner: LibraryScanner
) : LyricsRepository {
    private val safPermissionRevision = MutableStateFlow(0L)
    private val externalLyricsWriteCoordinator = ExternalLyricsWriteCoordinator(
        commitMutation = { fileId, writeBlock ->
            scanner.commitExternalLyricsMutation(fileId) {
                database.withWriteTransaction { writeBlock() }
            }
        },
        invalidateCache = mediaStoreScanner::invalidateLyricsCache,
        bumpScanRevision = scanner::bumpScanRevision
    )

    override fun observeLibraryLyricsOverview(): Flow<List<LyricsTrackOverview>> = combine(
        trackDao.observeLyricsOverviewRows(),
        trackExternalLyricsDao.observeAll(),
        trackLyricsPreferenceDao.observeAll()
    ) { rows, externalRows, preferences ->
        val preferenceIndex = LyricsPreferenceIndex(preferences)
        val externalByFileId = externalRows.groupBy { it.fileId }
        rows.map { row ->
            val pref = preferenceIndex.find(row.trackFingerprint, row.semanticKey)
            val externals = externalByFileId[row.fileId].orEmpty().map { it.toSummary() }
            LyricsTrackOverview(
                track = row.toSummary(),
                hasEmbeddedLyrics = row.hasEmbeddedLyrics,
                embeddedIsTimed = row.embeddedLyricsTimed,
                externalFiles = externals,
                selectionMode = pref?.selectionMode ?: LyricsSelectionMode.AUTO,
                selectedFileName = pref?.selectedFileName,
                offsetMs = pref?.offsetMs ?: 0L
            )
        }
    }.flowOn(Dispatchers.Default)

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeTrackLyricsDetail(fileId: Long): Flow<TrackLyricsDetail?> =
        trackDao.observeLyricsSource(fileId)
            .distinctUntilChanged()
            .flatMapLatest { source ->
                if (source == null) {
                    flowOf(null)
                } else {
                    val preferenceFlow = trackLyricsPreferenceDao.observeAll()
                        .map { preferences ->
                            resolveEffectiveLyricsPreference(
                                trackFingerprint = source.trackFingerprint,
                                semanticKey = source.semanticKey,
                                preferences = preferences
                            )
                        }
                        .distinctUntilChanged()
                    combine(
                        trackExternalLyricsDao.observeByFileId(fileId).distinctUntilChanged(),
                        preferenceFlow,
                        scanner.scanRevision,
                        safPermissionRevision
                    ) { externalEntities, preference, _, _ ->
                        val entity = trackDao.getEntity(fileId) ?: return@combine null
                        val locale = effectiveAppLocale()
                        val bytesByUri = HashMap<String, ByteArray?>(externalEntities.size)
                        var cachedTotalBytes = 0L
                        val externalFiles = externalEntities.map { ext ->
                            val format = parseLyricsFileFormat(ext.format)
                            val bytes = readBoundedExternalLyricsBytes(ext.uri)
                            if (bytes != null &&
                                cachedTotalBytes + bytes.size <= MAX_DETAIL_CACHE_BYTES
                            ) {
                                bytesByUri[ext.uri] = bytes
                                cachedTotalBytes += bytes.size
                            }
                            val summary = bytes?.let {
                                LyricsResolver.inspectBytes(
                                    bytes = it,
                                    fileFormatHint = format,
                                    preferredLocale = locale
                                )
                            }
                            ExternalLyricsFile(
                                uri = ext.uri,
                                displayName = ext.displayName,
                                format = format,
                                isTimed = summary?.isTimed ?: ext.isTimed,
                                hasTranslation = summary?.hasTranslation ?: false,
                                hasTransliteration = summary?.hasTransliteration ?: false,
                                isReadable = summary != null,
                                sizeBytes = ext.sizeBytes.takeIf { it > 0L }
                                    ?: (bytes?.size?.toLong() ?: 0L),
                                dateModifiedSec = ext.dateModifiedSec,
                                isSafBacked = isSafLyricsUri(ext.uri)
                            )
                        }
                        val embedded = entity.embeddedLyrics
                            ?.takeIf { it.isNotBlank() }
                            ?.let { raw ->
                                val summary = LyricsResolver.inspectText(raw, locale)
                                if (summary.lines.isEmpty()) {
                                    null
                                } else {
                                    EmbeddedLyricsCandidate(
                                        formatLabel = embeddedLyricsFormatLabel(entity.format),
                                        detectedFormat = summary.detectedFormat,
                                        isTimed = summary.isTimed,
                                        hasTranslation = summary.hasTranslation,
                                        hasTransliteration = summary.hasTransliteration,
                                        lineCount = summary.lines.size,
                                        rawText = raw
                                    )
                                }
                            }
                        val candidateInputs = externalEntities.map { ext ->
                            ExternalLyricsCandidateInput(
                                uri = ext.uri,
                                displayName = ext.displayName,
                                format = parseLyricsFileFormat(ext.format)
                            )
                        }
                        val resolved = LyricsResolver.resolveWithCandidates(
                            externalFiles = candidateInputs,
                            embeddedLyrics = entity.embeddedLyrics,
                            preference = preference,
                            readExternalBytes = { uri ->
                                if (bytesByUri.containsKey(uri)) {
                                    bytesByUri[uri]
                                } else {
                                    readBoundedExternalLyricsBytes(uri)
                                }
                            },
                            preferredLocale = locale
                        )
                        val writeAccess =
                            safLyricsFileManager.getDirectoryWriteAccess(entity.relativePath)
                        val matchingWhitelistPath =
                            safLyricsFileManager.resolveMatchingWhitelistPath(entity.relativePath)
                        TrackLyricsDetail(
                            track = entity.toSummary(),
                            activeInfo = resolved.info,
                            preference = preference ?: TrackLyricsPreference(
                                trackFingerprint = entity.trackFingerprint,
                                semanticKey = entity.semanticKey
                            ),
                            externalFiles = externalFiles,
                            embedded = embedded,
                            writeAccess = writeAccess,
                            matchingWhitelistPath = matchingWhitelistPath
                        )
                    }
                }
            }.flowOn(Dispatchers.IO)

    override suspend fun readExternalLyricsText(uri: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val maxBytes = maxLyricsBytes()
                val bytes = context.contentResolver.openInputStream(uri.toUri())?.use { input ->
                    ByteStreams.readUpTo(input, maxBytes + 1)
                } ?: throw IOException("Unable to open lyrics file")
                if (bytes.size > maxBytes) {
                    throw IOException("Lyrics file exceeds the maximum supported size of 2 MB")
                }
                if (LrcParser.hasBinaryNullBytes(bytes)) {
                    throw IOException("Binary file cannot be opened as lyrics text")
                }
                Result.success(SafeCharsetDecoder.decode(bytes))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    override suspend fun inspectExternalLyricsFile(uri: String): Result<ImportedLyricsPreview> =
        withContext(Dispatchers.IO) {
            try {
                val displayName = queryOpenableDisplayName(uri)
                    ?: uri.toUri().lastPathSegment.orEmpty()
                val rawText = readExternalLyricsText(uri).getOrThrow()
                val summary = LyricsResolver.inspectText(rawText, effectiveAppLocale())
                val suggestedFormat = if (summary.detectedFormat == LyricsFileFormat.TTML) {
                    LyricsFileFormat.TTML
                } else {
                    LyricsFileFormat.LRC
                }
                Result.success(
                    ImportedLyricsPreview(
                        sourceUri = uri,
                        originalFileName = displayName,
                        rawText = rawText,
                        suggestedFormat = suggestedFormat,
                        isTimed = summary.isTimed,
                        lineCount = summary.lines.size,
                        hasTranslation = summary.hasTranslation,
                        hasTransliteration = summary.hasTransliteration
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    override suspend fun setTrackLyricsSelection(
        fileId: Long,
        mode: LyricsSelectionMode,
        selectedFileName: String?
    ) {
        withContext(Dispatchers.IO) {
            externalLyricsWriteCoordinator.runWithFileLock(fileId) {
                val entity = trackDao.getEntity(fileId) ?: return@runWithFileLock
                val cleanedName = if (mode == LyricsSelectionMode.EXTERNAL_FILE) {
                    selectedFileName?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                val effectiveMode = if (
                    mode == LyricsSelectionMode.EXTERNAL_FILE && cleanedName == null
                ) {
                    LyricsSelectionMode.AUTO
                } else {
                    mode
                }
                val updated = scanner.runUnderExternalLyricsDbLock {
                    database.withWriteTransaction {
                        if (effectiveMode == LyricsSelectionMode.EXTERNAL_FILE) {
                            val exists = trackExternalLyricsDao.getByFileId(fileId).any {
                                it.displayName.equals(cleanedName, ignoreCase = true)
                            }
                            if (!exists) return@withWriteTransaction false
                        }
                        val existing = findEffectivePreferenceInDb(
                            entity.trackFingerprint,
                            entity.semanticKey
                        )
                        trackLyricsPreferenceDao.upsert(
                            TrackLyricsPreferenceEntity(
                                trackFingerprint = entity.trackFingerprint,
                                semanticKey = entity.semanticKey,
                                selectionMode = effectiveMode.name,
                                selectedFileName = cleanedName,
                                offsetMs = existing?.offsetMs ?: 0L,
                                updatedAtMs = System.currentTimeMillis()
                            )
                        )
                        true
                    }
                }
                if (updated) {
                    scanner.bumpScanRevision()
                }
            }
        }
    }

    override suspend fun setTrackLyricsOffset(fileId: Long, offsetMs: Long) {
        withContext(Dispatchers.IO) {
            externalLyricsWriteCoordinator.runWithFileLock(fileId) {
                val entity = trackDao.getEntity(fileId) ?: return@runWithFileLock
                val clampedOffset = offsetMs.coerceIn(
                    -LrcParser.MAX_OFFSET_MS,
                    LrcParser.MAX_OFFSET_MS
                )
                database.withWriteTransaction {
                    val existing = findEffectivePreferenceInDb(
                        entity.trackFingerprint,
                        entity.semanticKey
                    )
                    trackLyricsPreferenceDao.upsert(
                        TrackLyricsPreferenceEntity(
                            trackFingerprint = entity.trackFingerprint,
                            semanticKey = entity.semanticKey,
                            selectionMode = existing?.selectionMode
                                ?: LyricsSelectionMode.AUTO.name,
                            selectedFileName = existing?.selectedFileName,
                            offsetMs = clampedOffset,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    )
                }
                scanner.bumpScanRevision()
            }
        }
    }

    override suspend fun adjustTrackLyricsOffset(fileId: Long, deltaMs: Long): Long =
        withContext(Dispatchers.IO) {
            externalLyricsWriteCoordinator.runWithFileLock(fileId) {
                val entity = trackDao.getEntity(fileId) ?: return@runWithFileLock 0L
                val clamped = database.withWriteTransaction {
                    val existing = findEffectivePreferenceInDb(
                        entity.trackFingerprint,
                        entity.semanticKey
                    )
                    val nextOffset = ((existing?.offsetMs ?: 0L) + deltaMs).coerceIn(
                        -LrcParser.MAX_OFFSET_MS,
                        LrcParser.MAX_OFFSET_MS
                    )
                    trackLyricsPreferenceDao.upsert(
                        TrackLyricsPreferenceEntity(
                            trackFingerprint = entity.trackFingerprint,
                            semanticKey = entity.semanticKey,
                            selectionMode = existing?.selectionMode
                                ?: LyricsSelectionMode.AUTO.name,
                            selectedFileName = existing?.selectedFileName,
                            offsetMs = nextOffset,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    )
                    nextOffset
                }
                scanner.bumpScanRevision()
                clamped
            }
        }

    override suspend fun saveExternalLyrics(
        fileId: Long,
        content: String,
        format: LyricsFileFormat,
        overwrite: Boolean,
        selectAfterSave: Boolean
    ): LyricsSaveResult = saveExternalLyricsInternal(
        fileId = fileId,
        content = content,
        format = format,
        overwrite = overwrite,
        selectAfterSave = selectAfterSave,
        resetOffset = false
    )

    private suspend fun saveExternalLyricsInternal(
        fileId: Long,
        content: String,
        format: LyricsFileFormat,
        overwrite: Boolean,
        selectAfterSave: Boolean,
        resetOffset: Boolean
    ): LyricsSaveResult = withContext(Dispatchers.IO) {
        val byteSize = content.toByteArray(Charsets.UTF_8).size
        if (byteSize > LrcParser.MAX_LRC_BYTES) {
            return@withContext LyricsSaveResult.Error(
                "Lyrics content exceeds the maximum supported size of 2 MB"
            )
        }
        val summary = LyricsResolver.inspectText(
            rawText = content,
            preferredLocale = effectiveAppLocale(),
            fileFormatHint = format
        )
        val isTimed = summary.isTimed
        val priority = LyricsResolver.autoLyricsTier(
            isTimed = isTimed,
            format = format,
            isEmbedded = false
        ) * 2 + 1
        externalLyricsWriteCoordinator.runWithFileLock(fileId) {
            val entity = trackDao.getEntity(fileId)
                ?: return@runWithFileLock LyricsSaveResult.Error("Track not found")
            externalLyricsWriteCoordinator.saveAlreadyLocked(
                fileId = fileId,
                saveFile = {
                    safLyricsFileManager.saveSiblingLyrics(
                        relativePath = entity.relativePath,
                        audioFileName = entity.fileName,
                        content = content,
                        format = format,
                        overwrite = overwrite
                    )
                },
                upsertInDb = { saved, outcome ->
                    val liveEntity = trackDao.getEntity(fileId)
                        ?: throw IllegalStateException("Track was removed from library")
                    trackExternalLyricsDao.upsert(
                        TrackExternalLyricsEntity(
                            fileId = fileId,
                            displayNameLower = saved.fileName.lowercase(Locale.ROOT),
                            displayName = saved.fileName,
                            uri = saved.uri,
                            format = format.name,
                            isTimed = isTimed,
                            sizeBytes = outcome.sizeBytes,
                            dateModifiedSec = outcome.dateModifiedSec,
                            priority = priority
                        )
                    )
                    val topUri = trackExternalLyricsDao.getByFileId(fileId).firstOrNull()?.uri
                    trackDao.setExternalLrcUri(fileId, topUri)
                    if (selectAfterSave || resetOffset) {
                        val existing = findEffectivePreferenceInDb(
                            liveEntity.trackFingerprint,
                            liveEntity.semanticKey
                        )
                        trackLyricsPreferenceDao.upsert(
                            TrackLyricsPreferenceEntity(
                                trackFingerprint = liveEntity.trackFingerprint,
                                semanticKey = liveEntity.semanticKey,
                                selectionMode = if (selectAfterSave) {
                                    LyricsSelectionMode.EXTERNAL_FILE.name
                                } else {
                                    existing?.selectionMode ?: LyricsSelectionMode.AUTO.name
                                },
                                selectedFileName = if (selectAfterSave) {
                                    saved.fileName
                                } else {
                                    existing?.selectedFileName
                                },
                                offsetMs = if (resetOffset) 0L else (existing?.offsetMs ?: 0L),
                                updatedAtMs = System.currentTimeMillis()
                            )
                        )
                    }
                }
            )
        }
    }

    override suspend fun deleteExternalLyrics(
        fileId: Long,
        displayName: String
    ): LyricsDeleteResult = withContext(Dispatchers.IO) {
        externalLyricsWriteCoordinator.runWithFileLock(fileId) {
            val entity = trackDao.getEntity(fileId)
                ?: return@runWithFileLock LyricsDeleteResult.Error("Track not found")
            val existingRow = trackExternalLyricsDao.getByFileId(fileId).firstOrNull {
                it.displayName.equals(displayName, ignoreCase = true)
            }
            val targetDisplayName = existingRow?.displayName ?: displayName
            val deletedUri = existingRow?.uri
            externalLyricsWriteCoordinator.deleteAlreadyLocked(
                fileId = fileId,
                deletedUri = deletedUri,
                deleteFile = {
                    safLyricsFileManager.deleteSiblingLyricsWithRollback(
                        relativePath = entity.relativePath,
                        displayName = targetDisplayName
                    )
                },
                deleteInDb = {
                    trackExternalLyricsDao.deleteByFileIdAndName(
                        fileId = fileId,
                        displayNameLower = targetDisplayName.lowercase(Locale.ROOT)
                    )
                    val liveEntity = trackDao.getEntity(fileId)
                    if (liveEntity != null) {
                        val remainingTopUri =
                            trackExternalLyricsDao.getByFileId(fileId).firstOrNull()?.uri
                        trackDao.setExternalLrcUri(fileId, remainingTopUri)
                        val existingPref = findEffectivePreferenceInDb(
                            liveEntity.trackFingerprint,
                            liveEntity.semanticKey
                        )
                        if (existingPref != null &&
                            existingPref.selectionMode == LyricsSelectionMode.EXTERNAL_FILE.name &&
                            existingPref.selectedFileName?.equals(
                                targetDisplayName,
                                ignoreCase = true
                            ) == true
                        ) {
                            trackLyricsPreferenceDao.upsert(
                                TrackLyricsPreferenceEntity(
                                    trackFingerprint = liveEntity.trackFingerprint,
                                    semanticKey = liveEntity.semanticKey,
                                    selectionMode = LyricsSelectionMode.AUTO.name,
                                    selectedFileName = null,
                                    offsetMs = existingPref.offsetMs,
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            )
                        }
                    }
                }
            )
        }
    }

    override suspend fun writeOffsetToExternalLrc(
        fileId: Long,
        displayName: String,
        offsetMs: Long
    ): LyricsSaveResult = withContext(Dispatchers.IO) {
        externalLyricsWriteCoordinator.runWithFileLock(fileId) {
            val entity = trackDao.getEntity(fileId)
                ?: return@runWithFileLock LyricsSaveResult.Error("Track not found")
            val row = trackExternalLyricsDao.getByFileId(fileId).firstOrNull {
                it.displayName.equals(displayName, ignoreCase = true)
            } ?: return@runWithFileLock LyricsSaveResult.Error(
                "Lyrics file not found: $displayName"
            )
            if (parseLyricsFileFormat(row.format) != LyricsFileFormat.LRC) {
                return@runWithFileLock LyricsSaveResult.Error(
                    "Only .lrc files support writing an [offset:N] tag"
                )
            }
            val raw = readExternalLyricsText(row.uri).getOrElse { error ->
                return@runWithFileLock LyricsSaveResult.Error(
                    error.message ?: "Unable to read lyrics file"
                )
            }
            val updated = LrcParser.updateOrInsertOffsetTag(raw, offsetMs)
            if (updated.toByteArray(Charsets.UTF_8).size > LrcParser.MAX_LRC_BYTES) {
                return@runWithFileLock LyricsSaveResult.Error(
                    "Lyrics content exceeds the maximum supported size of 2 MB"
                )
            }
            val summary = LyricsResolver.inspectText(updated, effectiveAppLocale())
            val isTimed = summary.isTimed
            val priority = LyricsResolver.autoLyricsTier(
                isTimed = isTimed,
                format = LyricsFileFormat.LRC,
                isEmbedded = false
            ) * 2 + 1
            externalLyricsWriteCoordinator.saveAlreadyLocked(
                fileId = fileId,
                saveFile = {
                    safLyricsFileManager.overwriteSiblingLyricsByName(
                        relativePath = entity.relativePath,
                        displayName = row.displayName,
                        content = updated
                    )
                },
                upsertInDb = { saved, outcome ->
                    val liveEntity = trackDao.getEntity(fileId)
                        ?: throw IllegalStateException("Track was removed from library")
                    trackExternalLyricsDao.upsert(
                        TrackExternalLyricsEntity(
                            fileId = fileId,
                            displayNameLower = saved.fileName.lowercase(Locale.ROOT),
                            displayName = saved.fileName,
                            uri = saved.uri,
                            format = LyricsFileFormat.LRC.name,
                            isTimed = isTimed,
                            sizeBytes = outcome.sizeBytes,
                            dateModifiedSec = outcome.dateModifiedSec,
                            priority = priority
                        )
                    )
                    val topUri = trackExternalLyricsDao.getByFileId(fileId).firstOrNull()?.uri
                    trackDao.setExternalLrcUri(fileId, topUri)
                    val existing = findEffectivePreferenceInDb(
                        liveEntity.trackFingerprint,
                        liveEntity.semanticKey
                    )
                    trackLyricsPreferenceDao.upsert(
                        TrackLyricsPreferenceEntity(
                            trackFingerprint = liveEntity.trackFingerprint,
                            semanticKey = liveEntity.semanticKey,
                            selectionMode = existing?.selectionMode
                                ?: LyricsSelectionMode.AUTO.name,
                            selectedFileName = existing?.selectedFileName,
                            offsetMs = 0L,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    )
                }
            )
        }
    }

    override suspend fun exportLyricsToUri(outputUri: String, content: String): Result<Unit> =
        safLyricsFileManager.exportToUri(outputUri, content)

    override suspend fun getDirectoryWriteAccess(relativePath: String): LyricsDirectoryWriteAccess =
        safLyricsFileManager.getDirectoryWriteAccess(relativePath)

    override suspend fun getWhitelistWriteAccessMap(
        whitelistPaths: List<String>
    ): Map<String, LyricsDirectoryWriteAccess> =
        safLyricsFileManager.getWhitelistWriteAccessMap(whitelistPaths)

    override fun notifySafPermissionsChanged() {
        safPermissionRevision.value += 1L
    }

    private suspend fun findEffectivePreferenceInDb(
        trackFingerprint: String,
        semanticKey: String
    ): TrackLyricsPreferenceEntity? = trackLyricsPreferenceDao.findByFingerprint(trackFingerprint)
        ?: semanticKey.trim().takeIf { it.isNotEmpty() }?.let {
            trackLyricsPreferenceDao.findBySemanticKey(it)
        }

    private fun readBoundedExternalLyricsBytes(uriString: String): ByteArray? = try {
        val maxBytes = maxLyricsBytes()
        context.contentResolver.openInputStream(uriString.toUri())?.use { input ->
            ByteStreams.readUpTo(input, maxBytes + 1).takeIf { it.size <= maxBytes }
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun queryOpenableDisplayName(uriString: String): String? = try {
        context.contentResolver.query(
            uriString.toUri(),
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                cursor.getString(index)
            } else {
                null
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun effectiveAppLocale(): Locale {
        val locales = ContextCompat.getContextForLanguage(context).resources.configuration.locales
        return if (!locales.isEmpty && locales[0] != null) locales[0] else Locale.getDefault()
    }

    private fun maxLyricsBytes(): Int = maxOf(LrcParser.MAX_LRC_BYTES, TtmlParser.MAX_TTML_BYTES)

    companion object {
        private const val MAX_DETAIL_CACHE_BYTES = 4 * 1024 * 1024
    }
}

/**
 * Coordinates SAF file writes/deletes with their Room index transaction under [NonCancellable]
 * so cancellation cannot leave the filesystem and database diverged, and runs best-effort
 * file rollback whenever the DB commit fails.
 */
internal class ExternalLyricsWriteCoordinator(
    private val commitMutation: suspend (fileId: Long, writeBlock: suspend () -> Unit) -> Unit,
    private val invalidateCache: (String) -> Unit,
    private val bumpScanRevision: () -> Unit
) {
    private val fileLocksGuard = Any()
    private val fileLocks = HashMap<Long, FileLockEntry>()

    private class FileLockEntry(val mutex: Mutex = Mutex(), var waiters: Int = 0)

    suspend fun <T> runWithFileLock(fileId: Long, block: suspend () -> T): T =
        withFileLock(fileId, block)

    suspend fun save(
        fileId: Long,
        saveFile: suspend () -> SafLyricsFileManager.SafSaveOutcome,
        upsertInDb: suspend (
            saved: LyricsSaveResult.Saved,
            outcome: SafLyricsFileManager.SafSaveOutcome
        ) -> Unit
    ): LyricsSaveResult = withFileLock(fileId) {
        saveAlreadyLocked(
            fileId = fileId,
            saveFile = saveFile,
            upsertInDb = upsertInDb
        )
    }

    suspend fun saveAlreadyLocked(
        fileId: Long,
        saveFile: suspend () -> SafLyricsFileManager.SafSaveOutcome,
        upsertInDb: suspend (
            saved: LyricsSaveResult.Saved,
            outcome: SafLyricsFileManager.SafSaveOutcome
        ) -> Unit
    ): LyricsSaveResult = withContext(NonCancellable) {
        val outcome = saveFile()
        val result = outcome.result
        if (result !is LyricsSaveResult.Saved) {
            return@withContext result
        }
        var finalResult: LyricsSaveResult = result
        try {
            commitMutation(fileId) {
                upsertInDb(result, outcome)
            }
        } catch (e: CancellationException) {
            runBestEffortRollback(outcome.rollbackAction)
            throw e
        } catch (e: Exception) {
            val rolledBack = runBestEffortRollback(outcome.rollbackAction)
            val baseMsg = e.message ?: "Failed to update lyrics index"
            val message = if (!rolledBack) {
                "$baseMsg (disk change could not be reverted; please rescan library)"
            } else {
                baseMsg
            }
            finalResult = LyricsSaveResult.Error(message)
        } finally {
            invalidateCache(result.uri)
            bumpScanRevision()
        }
        finalResult
    }

    suspend fun delete(
        fileId: Long,
        deletedUri: String?,
        deleteFile: suspend () -> SafLyricsFileManager.SafDeleteOutcome,
        deleteInDb: suspend () -> Unit
    ): LyricsDeleteResult = withFileLock(fileId) {
        deleteAlreadyLocked(
            fileId = fileId,
            deletedUri = deletedUri,
            deleteFile = deleteFile,
            deleteInDb = deleteInDb
        )
    }

    suspend fun deleteAlreadyLocked(
        fileId: Long,
        deletedUri: String?,
        deleteFile: suspend () -> SafLyricsFileManager.SafDeleteOutcome,
        deleteInDb: suspend () -> Unit
    ): LyricsDeleteResult = withContext(NonCancellable) {
        val outcome = deleteFile()
        val result = outcome.result
        if (result !is LyricsDeleteResult.Deleted) {
            return@withContext result
        }
        var finalResult: LyricsDeleteResult = result
        try {
            commitMutation(fileId) {
                deleteInDb()
            }
        } catch (e: CancellationException) {
            runBestEffortRollback(outcome.rollbackAction)
            throw e
        } catch (e: Exception) {
            val rolledBack = runBestEffortRollback(outcome.rollbackAction)
            val baseMsg = e.message ?: "Failed to update lyrics index"
            val message = if (!rolledBack) {
                "$baseMsg (disk change could not be reverted; please rescan library)"
            } else {
                baseMsg
            }
            finalResult = LyricsDeleteResult.Error(message)
        } finally {
            if (deletedUri != null) {
                invalidateCache(deletedUri)
            }
            bumpScanRevision()
        }
        finalResult
    }

    private suspend fun <T> withFileLock(fileId: Long, block: suspend () -> T): T {
        val entry = synchronized(fileLocksGuard) {
            fileLocks.getOrPut(fileId) { FileLockEntry() }.also { it.waiters++ }
        }
        try {
            return entry.mutex.withLock { block() }
        } finally {
            synchronized(fileLocksGuard) {
                entry.waiters--
                if (entry.waiters == 0 && fileLocks[fileId] === entry) {
                    fileLocks.remove(fileId)
                }
            }
        }
    }

    private suspend fun runBestEffortRollback(rollbackAction: (suspend () -> Boolean)?): Boolean {
        if (rollbackAction == null) return false
        return try {
            rollbackAction()
        } catch (_: Exception) {
            false
        }
    }
}

internal fun parseLyricsFileFormat(raw: String): LyricsFileFormat =
    LyricsFileFormat.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        ?: LyricsFileFormat.LRC

internal fun resolveEffectiveLyricsPreference(
    trackFingerprint: String,
    semanticKey: String,
    preferences: List<TrackLyricsPreferenceEntity>
): TrackLyricsPreference? {
    if (preferences.isEmpty()) return null
    val byFingerprint = preferences.firstOrNull { it.trackFingerprint == trackFingerprint }
    if (byFingerprint != null) return byFingerprint.toDomain()
    val normalizedSemantic = semanticKey.trim()
    if (normalizedSemantic.isEmpty()) return null
    return preferences
        .filter { it.semanticKey.trim() == normalizedSemantic }
        .maxWithOrNull(
            compareBy<TrackLyricsPreferenceEntity> { it.updatedAtMs }
                .thenBy { it.trackFingerprint }
        )
        ?.toDomain()
}

private class LyricsPreferenceIndex(entries: List<TrackLyricsPreferenceEntity>) {
    private val byFingerprint = entries.associateBy { it.trackFingerprint }
    private val bySemanticKey: Map<String, TrackLyricsPreferenceEntity> = buildMap {
        for (entry in entries) {
            val semantic = entry.semanticKey.trim()
            if (semantic.isEmpty()) continue
            val current = this[semantic]
            if (current == null || isNewer(entry, current)) {
                this[semantic] = entry
            }
        }
    }

    fun find(trackFingerprint: String, semanticKey: String): TrackLyricsPreference? {
        val exact = byFingerprint[trackFingerprint]
        if (exact != null) return exact.toDomain()
        val normalizedSemantic = semanticKey.trim()
        return normalizedSemantic.takeIf { it.isNotEmpty() }
            ?.let { bySemanticKey[it]?.toDomain() }
    }

    private fun isNewer(
        candidate: TrackLyricsPreferenceEntity,
        current: TrackLyricsPreferenceEntity
    ): Boolean = candidate.updatedAtMs > current.updatedAtMs ||
        (
            candidate.updatedAtMs == current.updatedAtMs &&
                candidate.trackFingerprint > current.trackFingerprint
            )
}
