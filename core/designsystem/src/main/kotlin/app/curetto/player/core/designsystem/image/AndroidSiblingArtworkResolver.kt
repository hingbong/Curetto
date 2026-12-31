package app.curetto.player.core.designsystem.image

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.BaseColumns
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.net.toUri
import app.curetto.player.core.model.SafTreeUriProvider
import app.curetto.player.core.model.SiblingArtworkResolver
import app.curetto.player.core.model.WhitelistPathPolicy
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Looks up a sibling cover image (such as `cover.jpg` or `folder.png`) in the same folder as an
 * audio MediaStore URI, falling back to persisted SAF directory trees when MediaStore does not
 * expose the image file.
 */
class AndroidSiblingArtworkResolver(
    context: Context,
    private val safTreeUriProvider: SafTreeUriProvider? = null
) : SiblingArtworkResolver {
    private val appContext: Context = context.applicationContext

    override suspend fun <T : Any> decodeSiblingArtwork(
        audioContentUri: String,
        decode: (String) -> T?
    ): T? = withContext(Dispatchers.IO) {
        findSiblingArtwork(appContext, audioContentUri, safTreeUriProvider, decode)
    }

    companion object {
        private val SIBLING_ART_NAMES = listOf(
            "cover.jpg",
            "cover.jpeg",
            "cover.png",
            "cover.webp",
            "folder.jpg",
            "folder.jpeg",
            "folder.png",
            "folder.webp",
            "front.jpg",
            "front.jpeg",
            "front.png",
            "album.jpg",
            "album.jpeg",
            "album.png"
        )

        private val SIBLING_ART_PRIORITY: Map<String, Int> =
            SIBLING_ART_NAMES.withIndex().associate { (index, name) -> name to index }

        private suspend fun <T : Any> findSiblingArtwork(
            context: Context,
            audioUriString: String,
            safTreeUriProvider: SafTreeUriProvider?,
            decode: (String) -> T?
        ): T? {
            val resolver = context.contentResolver
            val audioUri = audioUriString.toUri()
            if (audioUri.scheme != ContentResolver.SCHEME_CONTENT ||
                audioUri.authority != MediaStore.AUTHORITY
            ) {
                return null
            }

            var relativePath: String? = null
            var volumeName: String? = null
            try {
                resolver.query(
                    audioUri,
                    arrayOf(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        MediaStore.MediaColumns.VOLUME_NAME
                    ),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        relativePath = cursor.getString(0)
                        volumeName = cursor.getString(1)
                    }
                }
            } catch (_: RuntimeException) {
                return null
            }
            val folder = relativePath?.takeIf { it.isNotBlank() } ?: return null

            val volume = volumeName?.takeIf { it.isNotBlank() } ?: MediaStore.VOLUME_EXTERNAL
            val candidates = findSiblingArtworkInMediaStore(resolver, folder, volume)
            decodeCandidates(candidates, decode)?.let { return it }

            if (safTreeUriProvider == null) return null
            val normalizedFolder = WhitelistPathPolicy.normalize(folder) ?: return null
            return findSiblingArtworkViaSaf(resolver, normalizedFolder, safTreeUriProvider, decode)
        }

        private fun findSiblingArtworkInMediaStore(
            resolver: ContentResolver,
            folder: String,
            volumeName: String
        ): List<Pair<Int, String>> {
            val placeholders = SIBLING_ART_NAMES.joinToString(separator = ",") { "?" }
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND " +
                "${MediaStore.Files.FileColumns.MEDIA_TYPE} = ? AND " +
                "LOWER(${MediaStore.MediaColumns.DISPLAY_NAME}) IN ($placeholders)"
            val selectionArgs = arrayOf(
                folder,
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString()
            ) + SIBLING_ART_NAMES
            val collection = MediaStore.Files.getContentUri(volumeName)
            val matches = mutableListOf<Pair<Int, String>>()
            try {
                resolver.query(
                    collection,
                    arrayOf(BaseColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
                    selection,
                    selectionArgs,
                    null
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        val name = cursor.getString(1)?.lowercase(Locale.ROOT) ?: continue
                        val priority = SIBLING_ART_PRIORITY[name] ?: continue
                        val uri = ContentUris.withAppendedId(collection, id)
                        matches.add(priority to uri.toString())
                    }
                }
            } catch (_: RuntimeException) {
                return emptyList()
            }
            return matches
        }

        private suspend fun <T : Any> findSiblingArtworkViaSaf(
            resolver: ContentResolver,
            normalizedFolder: String,
            safTreeUriProvider: SafTreeUriProvider,
            decode: (String) -> T?
        ): T? {
            val safTrees = try {
                safTreeUriProvider.getSafTreeUris()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return null
            }
            if (safTrees.isEmpty()) return null

            val matchingTrees = safTrees.entries.mapNotNull { (rawRoot, rawTreeUri) ->
                val rootPrefix = WhitelistPathPolicy.normalize(rawRoot) ?: return@mapNotNull null
                if (!normalizedFolder.startsWith(rootPrefix, ignoreCase = true)) {
                    return@mapNotNull null
                }
                Triple(rootPrefix, rawTreeUri, rootPrefix.length)
            }.sortedByDescending { it.third }

            for ((rootPrefix, rawTreeUri, _) in matchingTrees) {
                currentCoroutineContext().ensureActive()
                val treeUri = try {
                    rawTreeUri.toUri()
                } catch (_: RuntimeException) {
                    continue
                }
                val rootDocId = try {
                    DocumentsContract.getTreeDocumentId(treeUri)
                } catch (_: RuntimeException) {
                    continue
                }
                val relativeSubPath = normalizedFolder.substring(rootPrefix.length).trim('/')
                val targetDocId = if (relativeSubPath.isEmpty()) {
                    rootDocId
                } else {
                    resolveSafSubdirectory(
                        resolver = resolver,
                        treeUri = treeUri,
                        rootDocId = rootDocId,
                        segments = relativeSubPath.split('/')
                    ) ?: continue
                }
                val candidates = findSiblingsInSafDirectory(resolver, treeUri, targetDocId)
                decodeCandidates(candidates, decode)?.let { return it }
            }
            return null
        }

        private suspend fun resolveSafSubdirectory(
            resolver: ContentResolver,
            treeUri: Uri,
            rootDocId: String,
            segments: List<String>
        ): String? {
            var currentDocId = rootDocId
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            for (segment in segments) {
                if (segment.isEmpty()) continue
                currentCoroutineContext().ensureActive()
                val childrenUri = try {
                    DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, currentDocId)
                } catch (_: RuntimeException) {
                    return null
                }
                var nextDocId: String? = null
                try {
                    resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                        val idIndex = cursor.getColumnIndex(
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID
                        )
                        val nameIndex = cursor.getColumnIndex(
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME
                        )
                        val mimeIndex = cursor.getColumnIndex(
                            DocumentsContract.Document.COLUMN_MIME_TYPE
                        )
                        while (cursor.moveToNext()) {
                            val mime = if (mimeIndex >= 0) cursor.getString(mimeIndex) else null
                            if (mime != DocumentsContract.Document.MIME_TYPE_DIR) continue
                            val name = if (nameIndex >= 0) cursor.getString(nameIndex) else null
                            if (name != null && name.equals(segment, ignoreCase = true)) {
                                nextDocId = if (idIndex >= 0) cursor.getString(idIndex) else null
                                break
                            }
                        }
                    }
                } catch (_: RuntimeException) {
                    return null
                }
                currentDocId = nextDocId ?: return null
            }
            return currentDocId
        }

        private fun findSiblingsInSafDirectory(
            resolver: ContentResolver,
            treeUri: Uri,
            dirDocId: String
        ): List<Pair<Int, String>> {
            val childrenUri = try {
                DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirDocId)
            } catch (_: RuntimeException) {
                return emptyList()
            }
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            val matches = mutableListOf<Pair<Int, String>>()
            try {
                resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idIndex = cursor.getColumnIndex(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID
                    )
                    val nameIndex = cursor.getColumnIndex(
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME
                    )
                    val mimeIndex = cursor.getColumnIndex(
                        DocumentsContract.Document.COLUMN_MIME_TYPE
                    )
                    while (cursor.moveToNext()) {
                        val docId = if (idIndex >= 0) cursor.getString(idIndex) else null
                        val name = if (nameIndex >= 0) cursor.getString(nameIndex) else null
                        if (docId.isNullOrBlank() || name.isNullOrBlank()) continue
                        val mime = if (mimeIndex >= 0) cursor.getString(mimeIndex) else null
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                        if (mime != null && !mime.startsWith("image/", ignoreCase = true) &&
                            !mime.equals("application/octet-stream", ignoreCase = true)
                        ) {
                            continue
                        }
                        val priority = SIBLING_ART_PRIORITY[name.lowercase(Locale.ROOT)] ?: continue
                        val uri = try {
                            DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        } catch (_: RuntimeException) {
                            continue
                        }
                        matches.add(priority to uri.toString())
                    }
                }
            } catch (_: RuntimeException) {
                return emptyList()
            }
            return matches
        }
    }
}

internal suspend fun <T : Any> decodeCandidates(
    candidates: List<Pair<Int, String>>,
    decode: (String) -> T?
): T? {
    for ((_, uri) in candidates.sortedBy { it.first }) {
        currentCoroutineContext().ensureActive()
        try {
            decode(uri)?.let { return it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Another image in this folder may still decode.
        }
    }
    return null
}
