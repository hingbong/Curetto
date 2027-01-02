package app.curetto.player.core.scanner

import android.content.Context
import android.content.UriPermission
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import app.curetto.player.core.model.LyricsDeleteResult
import app.curetto.player.core.model.LyricsDirectoryWriteAccess
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.LyricsSaveResult
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.SafTreeUriProvider
import app.curetto.player.core.model.WhitelistPathPolicy
import app.curetto.player.core.model.siblingLyricsFileName
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Manages read/write access to sibling external lyrics files through persisted SAF tree grants.
 * Audio files are never opened for writing.
 */
@Singleton
class SafLyricsFileManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val safTreeUriProvider: SafTreeUriProvider,
    private val preferencesRepository: PreferencesRepository
) {
    internal data class SafSaveOutcome(
        val result: LyricsSaveResult,
        val sizeBytes: Long = 0L,
        val dateModifiedSec: Long = 0L,
        val rollbackAction: (suspend () -> Boolean)? = null
    )

    internal data class SafDeleteOutcome(
        val result: LyricsDeleteResult,
        val rollbackAction: (suspend () -> Boolean)? = null
    )

    suspend fun getDirectoryWriteAccess(relativePath: String): LyricsDirectoryWriteAccess =
        withContext(Dispatchers.IO) {
            val safTrees = readSafTreeUrisSafely()
            val persisted = context.contentResolver.persistedUriPermissions
            resolveBestSafTreeWithAccess(relativePath, safTrees) { treeUri ->
                checkTreeWriteAccess(treeUri, persisted)
            }?.access ?: LyricsDirectoryWriteAccess.NO_SAF_GRANT
        }

    suspend fun getWhitelistWriteAccessMap(
        whitelistPaths: List<String>
    ): Map<String, LyricsDirectoryWriteAccess> = withContext(Dispatchers.IO) {
        if (whitelistPaths.isEmpty()) return@withContext emptyMap()
        val safTrees = readSafTreeUrisSafely()
        val persisted = context.contentResolver.persistedUriPermissions
        val result = LinkedHashMap<String, LyricsDirectoryWriteAccess>(whitelistPaths.size)
        for (path in whitelistPaths) {
            result[path] = resolveBestSafTreeWithAccess(path, safTrees) { treeUri ->
                checkTreeWriteAccess(treeUri, persisted)
            }?.access ?: LyricsDirectoryWriteAccess.NO_SAF_GRANT
        }
        result
    }

    internal suspend fun resolveMatchingWhitelistPath(relativePath: String): String? =
        withContext(Dispatchers.IO) {
            resolveBestSafTree(relativePath, readSafTreeUrisSafely())?.first?.let {
                return@withContext it
            }
            val target = WhitelistPathPolicy.normalize(relativePath) ?: return@withContext null
            val whitelistPaths = try {
                preferencesRepository.readPreferences().whitelistPaths
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            whitelistPaths
                .mapNotNull(WhitelistPathPolicy::normalize)
                .filter { prefix -> target.startsWith(prefix, ignoreCase = true) }
                .maxByOrNull { it.length }
        }

    internal suspend fun saveSiblingLyrics(
        relativePath: String,
        audioFileName: String,
        content: String,
        format: LyricsFileFormat,
        overwrite: Boolean
    ): SafSaveOutcome = withContext(Dispatchers.IO) {
        val dir = when (val resolved = resolveWritableDirectory(relativePath)) {
            is WritableDirectoryResult.Failed -> return@withContext resolved.outcome
            is WritableDirectoryResult.Ready -> resolved
        }
        val targetFileName = siblingLyricsFileName(audioFileName, format)
        val payloadBytes = content.toByteArray(Charsets.UTF_8)
        val existing = try {
            findChildFileIgnoreCase(dir.treeUri, dir.parentDocId, targetFileName)
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            return@withContext SafSaveOutcome(
                LyricsSaveResult.WritePermissionRequired(
                    access = LyricsDirectoryWriteAccess.READ_ONLY,
                    relativePath = relativePath
                )
            )
        } catch (e: Exception) {
            return@withContext SafSaveOutcome(
                LyricsSaveResult.Error(e.message ?: "Unable to inspect directory")
            )
        }
        if (existing != null) {
            if (!overwrite) {
                return@withContext SafSaveOutcome(
                    LyricsSaveResult.Conflict(
                        existingFileName = existing.displayName,
                        existingUri = existing.uri.toString()
                    )
                )
            }
            overwriteExistingDocument(existing, payloadBytes, relativePath)
        } else {
            createAndWriteDocument(
                treeUri = dir.treeUri,
                parentDocId = dir.parentDocId,
                targetFileName = targetFileName,
                format = format,
                payloadBytes = payloadBytes,
                relativePath = relativePath
            )
        }
    }

    internal suspend fun overwriteSiblingLyricsByName(
        relativePath: String,
        displayName: String,
        content: String
    ): SafSaveOutcome = withContext(Dispatchers.IO) {
        val dir = when (val resolved = resolveWritableDirectory(relativePath)) {
            is WritableDirectoryResult.Failed -> return@withContext resolved.outcome
            is WritableDirectoryResult.Ready -> resolved
        }
        val existing = try {
            findChildFileIgnoreCase(dir.treeUri, dir.parentDocId, displayName)
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            return@withContext SafSaveOutcome(
                LyricsSaveResult.WritePermissionRequired(
                    access = LyricsDirectoryWriteAccess.READ_ONLY,
                    relativePath = relativePath
                )
            )
        } catch (e: Exception) {
            return@withContext SafSaveOutcome(
                LyricsSaveResult.Error(e.message ?: "Unable to inspect directory")
            )
        } ?: return@withContext SafSaveOutcome(
            LyricsSaveResult.Error("Lyrics file not found: $displayName")
        )
        overwriteExistingDocument(existing, content.toByteArray(Charsets.UTF_8), relativePath)
    }

    private sealed interface WritableDirectoryResult {
        data class Ready(val treeUri: Uri, val parentDocId: String) : WritableDirectoryResult
        data class Failed(val outcome: SafSaveOutcome) : WritableDirectoryResult
    }

    private suspend fun resolveWritableDirectory(relativePath: String): WritableDirectoryResult {
        val safTrees = readSafTreeUrisSafely()
        val persisted = context.contentResolver.persistedUriPermissions
        val best = resolveBestSafTreeWithAccess(relativePath, safTrees) { treeUri ->
            checkTreeWriteAccess(treeUri, persisted)
        }
            ?: return WritableDirectoryResult.Failed(
                SafSaveOutcome(
                    LyricsSaveResult.WritePermissionRequired(
                        access = LyricsDirectoryWriteAccess.NO_SAF_GRANT,
                        relativePath = relativePath
                    )
                )
            )
        val rootPrefix = best.rootPrefix
        val treeUriString = best.treeUri
        val access = best.access
        if (access != LyricsDirectoryWriteAccess.WRITABLE) {
            return WritableDirectoryResult.Failed(
                SafSaveOutcome(
                    LyricsSaveResult.WritePermissionRequired(
                        access = access,
                        relativePath = relativePath
                    )
                )
            )
        }
        val segments = relativeSubdirectorySegments(rootPrefix, relativePath)
            ?: return WritableDirectoryResult.Failed(
                SafSaveOutcome(
                    LyricsSaveResult.Error("Target directory is outside the granted SAF tree")
                )
            )
        val treeUri = try {
            treeUriString.toUri()
        } catch (_: RuntimeException) {
            return WritableDirectoryResult.Failed(
                SafSaveOutcome(LyricsSaveResult.Error("Invalid SAF tree URI"))
            )
        }
        val parentDocId = try {
            navigateToDirectory(treeUri, segments)
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            return WritableDirectoryResult.Failed(
                SafSaveOutcome(
                    LyricsSaveResult.WritePermissionRequired(
                        access = LyricsDirectoryWriteAccess.READ_ONLY,
                        relativePath = relativePath
                    )
                )
            )
        } catch (e: Exception) {
            return WritableDirectoryResult.Failed(
                SafSaveOutcome(
                    LyricsSaveResult.Error(e.message ?: "Unable to access directory")
                )
            )
        } ?: return WritableDirectoryResult.Failed(
            SafSaveOutcome(
                LyricsSaveResult.Error("Folder not found in granted SAF tree: $relativePath")
            )
        )
        return WritableDirectoryResult.Ready(treeUri = treeUri, parentDocId = parentDocId)
    }

    suspend fun deleteSiblingLyrics(relativePath: String, displayName: String): LyricsDeleteResult =
        deleteSiblingLyricsWithRollback(relativePath, displayName).result

    internal suspend fun deleteSiblingLyricsWithRollback(
        relativePath: String,
        displayName: String
    ): SafDeleteOutcome = withContext(Dispatchers.IO) {
        val safTrees = readSafTreeUrisSafely()
        val persisted = context.contentResolver.persistedUriPermissions
        val best = resolveBestSafTreeWithAccess(relativePath, safTrees) { treeUri ->
            checkTreeWriteAccess(treeUri, persisted)
        }
            ?: return@withContext SafDeleteOutcome(
                LyricsDeleteResult.WritePermissionRequired(
                    access = LyricsDirectoryWriteAccess.NO_SAF_GRANT,
                    relativePath = relativePath
                )
            )
        val rootPrefix = best.rootPrefix
        val treeUriString = best.treeUri
        val access = best.access
        if (access != LyricsDirectoryWriteAccess.WRITABLE) {
            return@withContext SafDeleteOutcome(
                LyricsDeleteResult.WritePermissionRequired(
                    access = access,
                    relativePath = relativePath
                )
            )
        }
        val segments = relativeSubdirectorySegments(rootPrefix, relativePath)
            ?: return@withContext SafDeleteOutcome(
                LyricsDeleteResult.Error(
                    "Target directory is outside the granted SAF tree"
                )
            )
        try {
            val treeUri = treeUriString.toUri()
            val parentDocId = navigateToDirectory(treeUri, segments)
            if (parentDocId == null) {
                val message = "Folder not found in granted SAF tree: $relativePath"
                return@withContext SafDeleteOutcome(LyricsDeleteResult.Error(message))
            }
            val existing = findChildFileIgnoreCase(treeUri, parentDocId, displayName)
            if (existing == null) {
                val message = "Lyrics file not found: $displayName"
                return@withContext SafDeleteOutcome(LyricsDeleteResult.Error(message))
            }
            val format = LyricsFileFormat.fromExtension(
                existing.displayName.substringAfterLast('.', "")
            ) ?: LyricsFileFormat.LRC
            deleteDocumentWithBackup(
                displayName = existing.displayName,
                relativePath = relativePath,
                readBackup = { readBackupBytesIfSmall(existing.uri) },
                deleteDocument = {
                    DocumentsContract.deleteDocument(context.contentResolver, existing.uri)
                },
                buildRestoreAction = { bytes ->
                    buildRestoreDeletedDocumentAction(
                        treeUri = treeUri,
                        parentDocId = parentDocId,
                        originalUri = existing.uri.toString(),
                        displayName = existing.displayName,
                        format = format,
                        bytes = bytes,
                        relativePath = relativePath
                    )
                }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            SafDeleteOutcome(
                LyricsDeleteResult.WritePermissionRequired(
                    access = LyricsDirectoryWriteAccess.READ_ONLY,
                    relativePath = relativePath
                )
            )
        } catch (e: Exception) {
            SafDeleteOutcome(LyricsDeleteResult.Error(e.message ?: "Unable to delete lyrics file"))
        }
    }

    suspend fun exportToUri(outputUri: String, content: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val uri = outputUri.toUri()
                val output = context.contentResolver.openOutputStream(uri, "wt")
                    ?: throw IOException("Unable to open output stream: $outputUri")
                output.use { stream ->
                    stream.write(content.toByteArray(Charsets.UTF_8))
                    stream.flush()
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun overwriteExistingDocument(
        existing: ChildDocEntry,
        payloadBytes: ByteArray,
        relativePath: String
    ): SafSaveOutcome = overwriteDocumentWithBackup(
        displayName = existing.displayName,
        uriString = existing.uri.toString(),
        relativePath = relativePath,
        payloadSizeBytes = payloadBytes.size.toLong(),
        readBackup = { readBackupBytesIfSmall(existing.uri) },
        writePayload = { onOutputOpened ->
            val output = context.contentResolver.openOutputStream(existing.uri, "wt")
                ?: throw IOException("Unable to open output stream for ${existing.displayName}")
            onOutputOpened()
            output.use { stream ->
                stream.write(payloadBytes)
                stream.flush()
            }
        },
        restoreBackup = { bytes -> tryRestoreBytes(existing.uri, bytes) },
        queryMetadata = {
            queryDocumentMetadata(existing.uri)?.let { it.sizeBytes to it.dateModifiedSec }
        },
        nowSeconds = ::nowSeconds,
        buildRestoreAction = { bytes ->
            { withContext(Dispatchers.IO) { tryRestoreBytes(existing.uri, bytes) } }
        }
    )

    private fun createAndWriteDocument(
        treeUri: Uri,
        parentDocId: String,
        targetFileName: String,
        format: LyricsFileFormat,
        payloadBytes: ByteArray,
        relativePath: String
    ): SafSaveOutcome {
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val createdUri = try {
            DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                mimeTypeForLyricsCreate(format),
                targetFileName
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            return SafSaveOutcome(
                LyricsSaveResult.WritePermissionRequired(
                    access = LyricsDirectoryWriteAccess.READ_ONLY,
                    relativePath = relativePath
                )
            )
        } catch (e: Exception) {
            return SafSaveOutcome(
                LyricsSaveResult.Error(e.message ?: "Failed to create lyrics file")
            )
        } ?: return SafSaveOutcome(LyricsSaveResult.Error("Failed to create lyrics file"))

        var finalUri = createdUri
        var actualName = queryDisplayName(finalUri)
        if (actualName != null && actualName != targetFileName) {
            val renamedUri = try {
                DocumentsContract.renameDocument(
                    context.contentResolver,
                    finalUri,
                    targetFileName
                )
            } catch (_: Exception) {
                null
            }
            if (renamedUri != null) {
                finalUri = renamedUri
                actualName = queryDisplayName(finalUri) ?: targetFileName
            }
        }
        if (!isCreatedDocumentNameAcceptable(targetFileName, actualName)) {
            val deleted = bestEffortDelete(finalUri)
            val suffix = if (deleted) "" else " (failed to delete the renamed empty file)"
            return SafSaveOutcome(
                LyricsSaveResult.Error(
                    "Storage provider saved file as $actualName instead of $targetFileName$suffix"
                )
            )
        }
        val finalName = actualName ?: targetFileName
        return try {
            val output = context.contentResolver.openOutputStream(finalUri, "wt")
                ?: throw IOException("Unable to open output stream for $finalName")
            output.use { stream ->
                stream.write(payloadBytes)
                stream.flush()
            }
            val meta = queryDocumentMetadata(finalUri)
            SafSaveOutcome(
                result = LyricsSaveResult.Saved(
                    fileName = finalName,
                    uri = finalUri.toString()
                ),
                sizeBytes = meta?.sizeBytes ?: payloadBytes.size.toLong(),
                dateModifiedSec = meta?.dateModifiedSec ?: nowSeconds(),
                rollbackAction = { withContext(Dispatchers.IO) { bestEffortDelete(finalUri) } }
            )
        } catch (e: CancellationException) {
            bestEffortDelete(finalUri)
            throw e
        } catch (e: SecurityException) {
            val deleted = bestEffortDelete(finalUri)
            if (deleted) {
                SafSaveOutcome(
                    LyricsSaveResult.WritePermissionRequired(
                        access = LyricsDirectoryWriteAccess.READ_ONLY,
                        relativePath = relativePath
                    )
                )
            } else {
                val baseMsg = e.message ?: "Permission denied while writing lyrics file"
                SafSaveOutcome(
                    LyricsSaveResult.Error("$baseMsg (failed to delete the empty file)")
                )
            }
        } catch (e: Exception) {
            bestEffortDelete(finalUri)
            SafSaveOutcome(LyricsSaveResult.Error(e.message ?: "Failed to write lyrics file"))
        }
    }

    private fun navigateToDirectory(treeUri: Uri, segments: List<String>): String? {
        var currentDocId = DocumentsContract.getTreeDocumentId(treeUri)
        for (segment in segments) {
            val children = listChildren(treeUri, currentDocId)
            val dir = children.firstOrNull { it.isDirectory && it.displayName == segment }
                ?: children.firstOrNull {
                    it.isDirectory && it.displayName.equals(segment, ignoreCase = true)
                }
                ?: return null
            currentDocId = dir.docId
        }
        return currentDocId
    }

    private fun findChildFileIgnoreCase(
        treeUri: Uri,
        parentDocId: String,
        targetName: String
    ): ChildDocEntry? {
        val children = listChildren(treeUri, parentDocId)
        return children.firstOrNull { !it.isDirectory && it.displayName == targetName }
            ?: children.firstOrNull {
                !it.isDirectory && it.displayName.equals(targetName, ignoreCase = true)
            }
    }

    private fun listChildren(treeUri: Uri, parentDocId: String): List<ChildDocEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val result = ArrayList<ChildDocEntry>()
        val cursor = context.contentResolver.query(childrenUri, projection, null, null, null)
            ?: throw IOException("SAF directory query returned null cursor")
        cursor.use { activeCursor ->
            val idIndex = activeCursor.getColumnIndex(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID
            )
            val nameIndex = activeCursor.getColumnIndex(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )
            val mimeIndex = activeCursor.getColumnIndex(
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            while (activeCursor.moveToNext()) {
                val docId = if (idIndex >= 0 && !activeCursor.isNull(idIndex)) {
                    activeCursor.getString(idIndex)
                } else {
                    continue
                }
                val displayName = if (nameIndex >= 0 && !activeCursor.isNull(nameIndex)) {
                    activeCursor.getString(nameIndex)
                } else {
                    continue
                }
                val mime = if (mimeIndex >= 0 && !activeCursor.isNull(mimeIndex)) {
                    activeCursor.getString(mimeIndex)
                } else {
                    null
                }
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                result.add(
                    ChildDocEntry(
                        docId = docId,
                        displayName = displayName,
                        uri = docUri,
                        isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    )
                )
            }
        }
        return result
    }

    private fun queryDisplayName(uri: Uri): String? = try {
        context.contentResolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            val index = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                cursor.getString(index)
            } else {
                null
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun queryDocumentMetadata(uri: Uri): DocumentMetadata? = try {
        context.contentResolver.query(
            uri,
            arrayOf(
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            ),
            null,
            null,
            null
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val sizeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                cursor.getLong(sizeIndex)
            } else {
                null
            }
            val modMs = if (modIndex >= 0 && !cursor.isNull(modIndex)) {
                cursor.getLong(modIndex)
            } else {
                null
            }
            if (size == null && modMs == null) {
                null
            } else {
                DocumentMetadata(
                    sizeBytes = (size ?: 0L).coerceAtLeast(0L),
                    dateModifiedSec = (modMs ?: 0L).coerceAtLeast(0L) / 1000L
                )
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun buildRestoreDeletedDocumentAction(
        treeUri: Uri,
        parentDocId: String,
        originalUri: String,
        displayName: String,
        format: LyricsFileFormat,
        bytes: ByteArray,
        relativePath: String
    ): suspend () -> Boolean = {
        withContext(Dispatchers.IO) {
            val outcome = createAndWriteDocument(
                treeUri = treeUri,
                parentDocId = parentDocId,
                targetFileName = displayName,
                format = format,
                payloadBytes = bytes,
                relativePath = relativePath
            )
            isDeletedDocumentRestoreComplete(outcome.result, originalUri)
        }
    }

    private fun readBackupBytesIfSmall(uri: Uri): ByteArray? = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            ByteStreams.readUpTo(input, MAX_BACKUP_BYTES + 1)
                .takeIf { it.size <= MAX_BACKUP_BYTES }
        }
    } catch (_: Exception) {
        null
    }

    private fun tryRestoreBytes(uri: Uri, backupBytes: ByteArray): Boolean = try {
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: return false
        output.use { stream ->
            stream.write(backupBytes)
            stream.flush()
        }
        true
    } catch (_: Exception) {
        false
    }

    private fun bestEffortDelete(uri: Uri): Boolean = try {
        DocumentsContract.deleteDocument(context.contentResolver, uri)
    } catch (_: Exception) {
        false
    }

    private suspend fun readSafTreeUrisSafely(): Map<String, String> = try {
        safTreeUriProvider.getSafTreeUris()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyMap()
    }

    private fun checkTreeWriteAccess(
        treeUriString: String,
        persistedPermissions: List<UriPermission>
    ): LyricsDirectoryWriteAccess {
        val targetPrefix = safTreePrefix(treeUriString)
        var hasRead = false
        var hasWrite = false
        for (permission in persistedPermissions) {
            val permUri = permission.uri.toString()
            val matches = permUri == treeUriString ||
                (targetPrefix != null && safTreePrefix(permUri) == targetPrefix)
            if (!matches) continue
            if (permission.isReadPermission) hasRead = true
            if (permission.isWritePermission) hasWrite = true
            if (hasRead && hasWrite) return LyricsDirectoryWriteAccess.WRITABLE
        }
        return if (hasRead) {
            LyricsDirectoryWriteAccess.READ_ONLY
        } else {
            LyricsDirectoryWriteAccess.NO_SAF_GRANT
        }
    }

    private fun nowSeconds(): Long = System.currentTimeMillis() / 1000L

    private data class ChildDocEntry(
        val docId: String,
        val displayName: String,
        val uri: Uri,
        val isDirectory: Boolean
    )

    private data class DocumentMetadata(val sizeBytes: Long, val dateModifiedSec: Long)

    companion object {
        private const val MAX_BACKUP_BYTES = 2 * 1024 * 1024
    }
}

internal data class ResolvedSafTreeAccess(
    val rootPrefix: String,
    val treeUri: String,
    val access: LyricsDirectoryWriteAccess
)

internal fun resolveBestSafTreeWithAccess(
    relativePath: String,
    safTreeUris: Map<String, String>,
    accessForTree: (String) -> LyricsDirectoryWriteAccess
): ResolvedSafTreeAccess? {
    val target = WhitelistPathPolicy.normalize(relativePath) ?: return null
    var best: ResolvedSafTreeAccess? = null
    for ((rawRoot, rawTreeUri) in safTreeUris) {
        if (rawTreeUri.isBlank()) continue
        val rootPrefix = WhitelistPathPolicy.normalize(rawRoot) ?: continue
        if (!target.startsWith(rootPrefix, ignoreCase = true)) continue
        val access = accessForTree(rawTreeUri)
        val currentBest = best
        if (currentBest == null ||
            safAccessRank(access) > safAccessRank(currentBest.access) ||
            (
                safAccessRank(access) == safAccessRank(currentBest.access) &&
                    rootPrefix.length > currentBest.rootPrefix.length
                )
        ) {
            best = ResolvedSafTreeAccess(
                rootPrefix = rootPrefix,
                treeUri = rawTreeUri,
                access = access
            )
        }
    }
    return best
}

private fun safAccessRank(access: LyricsDirectoryWriteAccess): Int = when (access) {
    LyricsDirectoryWriteAccess.WRITABLE -> 2
    LyricsDirectoryWriteAccess.READ_ONLY -> 1
    LyricsDirectoryWriteAccess.NO_SAF_GRANT -> 0
}

internal fun resolveBestSafTree(
    relativePath: String,
    safTreeUris: Map<String, String>
): Pair<String, String>? {
    val target = WhitelistPathPolicy.normalize(relativePath) ?: return null
    var bestRoot: String? = null
    var bestUri: String? = null
    for ((rawRoot, rawTreeUri) in safTreeUris) {
        if (rawTreeUri.isBlank()) continue
        val rootPrefix = WhitelistPathPolicy.normalize(rawRoot) ?: continue
        if (!target.startsWith(rootPrefix, ignoreCase = true)) continue
        if (bestRoot == null || rootPrefix.length > bestRoot.length) {
            bestRoot = rootPrefix
            bestUri = rawTreeUri
        }
    }
    return if (bestRoot != null && bestUri != null) bestRoot to bestUri else null
}

internal fun relativeSubdirectorySegments(
    rootPrefix: String,
    targetRelativePath: String
): List<String>? {
    val normalizedRoot = WhitelistPathPolicy.normalize(rootPrefix) ?: return null
    val normalizedTarget = WhitelistPathPolicy.normalize(targetRelativePath) ?: return null
    if (!normalizedTarget.startsWith(normalizedRoot, ignoreCase = true)) return null
    val remainder = normalizedTarget.substring(normalizedRoot.length).trim('/')
    if (remainder.isEmpty()) return emptyList()
    return remainder.split('/').filter { it.isNotEmpty() }
}

internal fun overwriteDocumentWithBackup(
    displayName: String,
    uriString: String,
    relativePath: String,
    payloadSizeBytes: Long,
    readBackup: () -> ByteArray?,
    writePayload: (onOutputOpened: () -> Unit) -> Unit,
    restoreBackup: (ByteArray) -> Boolean,
    queryMetadata: () -> Pair<Long, Long>?,
    nowSeconds: () -> Long,
    buildRestoreAction: (ByteArray) -> (suspend () -> Boolean)
): SafLyricsFileManager.SafSaveOutcome {
    val backupBytes = readBackup()
    var outputOpened = false
    fun restoreIfNeeded(): Boolean {
        if (!outputOpened || backupBytes == null) return false
        return try {
            restoreBackup(backupBytes)
        } catch (_: Exception) {
            false
        }
    }
    return try {
        writePayload { outputOpened = true }
        val meta = queryMetadata()
        SafLyricsFileManager.SafSaveOutcome(
            result = LyricsSaveResult.Saved(
                fileName = displayName,
                uri = uriString
            ),
            sizeBytes = meta?.first ?: payloadSizeBytes,
            dateModifiedSec = meta?.second ?: nowSeconds(),
            rollbackAction = backupBytes?.let(buildRestoreAction)
        )
    } catch (e: CancellationException) {
        restoreIfNeeded()
        throw e
    } catch (e: SecurityException) {
        val restored = restoreIfNeeded()
        if (outputOpened && !restored) {
            val baseMessage = e.message ?: "Permission denied while writing lyrics file"
            SafLyricsFileManager.SafSaveOutcome(
                LyricsSaveResult.Error(
                    "$baseMessage (original file could not be restored; please verify or rescan)"
                )
            )
        } else {
            SafLyricsFileManager.SafSaveOutcome(
                LyricsSaveResult.WritePermissionRequired(
                    access = LyricsDirectoryWriteAccess.READ_ONLY,
                    relativePath = relativePath
                )
            )
        }
    } catch (e: Exception) {
        val restored = restoreIfNeeded()
        val baseMessage = e.message ?: "Failed to write lyrics file"
        val message = if (outputOpened && !restored) {
            "$baseMessage (original file could not be restored; please verify or rescan)"
        } else {
            baseMessage
        }
        SafLyricsFileManager.SafSaveOutcome(LyricsSaveResult.Error(message))
    }
}

internal fun deleteDocumentWithBackup(
    displayName: String,
    relativePath: String,
    readBackup: () -> ByteArray?,
    deleteDocument: () -> Boolean,
    buildRestoreAction: (ByteArray) -> (suspend () -> Boolean)
): SafLyricsFileManager.SafDeleteOutcome {
    val backupBytes = readBackup()
    return try {
        if (deleteDocument()) {
            SafLyricsFileManager.SafDeleteOutcome(
                result = LyricsDeleteResult.Deleted,
                rollbackAction = backupBytes?.let(buildRestoreAction)
            )
        } else {
            SafLyricsFileManager.SafDeleteOutcome(
                LyricsDeleteResult.Error("Unable to delete lyrics file: $displayName")
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: SecurityException) {
        SafLyricsFileManager.SafDeleteOutcome(
            LyricsDeleteResult.WritePermissionRequired(
                access = LyricsDirectoryWriteAccess.READ_ONLY,
                relativePath = relativePath
            )
        )
    } catch (e: Exception) {
        SafLyricsFileManager.SafDeleteOutcome(
            LyricsDeleteResult.Error(e.message ?: "Unable to delete lyrics file")
        )
    }
}

internal fun isDeletedDocumentRestoreComplete(
    restoreResult: LyricsSaveResult,
    originalUri: String
): Boolean = restoreResult is LyricsSaveResult.Saved && restoreResult.uri == originalUri

internal fun isCreatedDocumentNameAcceptable(targetFileName: String, actualName: String?): Boolean =
    actualName == null || actualName.equals(targetFileName, ignoreCase = true)

internal fun mimeTypeForLyricsCreate(format: LyricsFileFormat): String = when (format) {
    LyricsFileFormat.TXT -> "text/plain"
    LyricsFileFormat.LRC -> "application/octet-stream"
    LyricsFileFormat.TTML -> "application/octet-stream"
}
