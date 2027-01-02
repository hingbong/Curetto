package app.curetto.player.core.scanner

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.net.toUri
import app.curetto.player.core.datastore.LocalDeviceStateStore
import app.curetto.player.core.model.LyricsFileFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** One audio row read from MediaStore; optional columns are null on API 29. */
data class MediaStoreTrack(
    val fileId: Long,
    val displayName: String,
    val title: String?,
    val artist: String?,
    val album: String?,
    val albumArtist: String?,
    val genre: String?,
    val year: Int?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val durationMs: Long,
    val bitRate: Int?,
    val relativePath: String,
    val dateAddedSec: Long,
    val dateModifiedSec: Long,
    val sizeBytes: Long,
    val mimeType: String?,
    val contentUri: String
)

/**
 * Splits MediaStore's `track` encoding (`disc * 1000 + track`, e.g. `2001` -> disc 2,
 * track 1) while preferring an explicit `disc_number` column when present (API 30+).
 */
internal fun parseMediaStoreTrackAndDisc(rawTrack: Int?, rawDisc: Int?): Pair<Int?, Int?> {
    val positiveTrack = rawTrack?.takeIf { it > 0 }
    val explicitDisc = rawDisc?.takeIf { it > 0 }
    val discFromTrack = positiveTrack?.takeIf { it >= 1000 }?.div(1000)?.takeIf { it > 0 }
    val trackNumber = positiveTrack
        ?.let { if (it >= 1000) it % 1000 else it }
        ?.takeIf { it > 0 }
    return trackNumber to (explicitDisc ?: discFromTrack)
}

/**
 * Queries MediaStore for the whitelisted audio files.
 *
 * The mandatory projection only uses columns available on API 29 (`_id`, `_display_name`,
 * `title`, `artist`, `album`, `year`, `track`, `duration`, `relative_path`, `date_added`,
 * `date_modified`, `_size`, `mime_type`). `genre`, `album_artist`, `disc_number` and `bitrate`
 * are added only on API 30+ where they exist (and remain optional/tag-derived on API 29).
 */
@Singleton
class MediaStoreScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val localDeviceStateStore: LocalDeviceStateStore
) {
    fun hasAudioPermission(): Boolean = context.checkSelfPermission(
        Manifest.permission.READ_MEDIA_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    fun queryTracks(whitelistPaths: List<String>): List<MediaStoreTrack> {
        if (!hasAudioPermission()) {
            throw SecurityException("Missing READ_MEDIA_AUDIO permission")
        }
        val prefixes = whitelistPaths
            .mapNotNull { LibraryPathMatcher.normalizeDirectoryPrefix(it) }
            .distinct()
        if (prefixes.isEmpty()) return emptyList()
        val projection = buildProjection()
        val selection = buildSelection(prefixes)
        val rows = ArrayList<MediaStoreTrack>()
        val cursor = context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection.first,
            selection.second,
            null
        ) ?: throw IOException("MediaStore query returned null cursor")
        cursor.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow("_id")
            val displayIndex = cursor.getColumnIndexOrThrow("_display_name")
            val titleIndex = cursor.getColumnIndexOrThrow("title")
            val artistIndex = cursor.getColumnIndexOrThrow("artist")
            val albumIndex = cursor.getColumnIndexOrThrow("album")
            val yearIndex = cursor.getColumnIndexOrThrow("year")
            val trackIndex = cursor.getColumnIndexOrThrow("track")
            val durationIndex = cursor.getColumnIndexOrThrow("duration")
            val relativeIndex = cursor.getColumnIndexOrThrow("relative_path")
            val dateAddedIndex = cursor.getColumnIndexOrThrow("date_added")
            val dateModifiedIndex = cursor.getColumnIndexOrThrow("date_modified")
            val sizeIndex = cursor.getColumnIndexOrThrow("_size")
            val mimeIndex = cursor.getColumnIndexOrThrow("mime_type")
            val genreIndex = cursor.getColumnIndex("genre")
            val albumArtistIndex = cursor.getColumnIndex("album_artist")
            val discIndex = cursor.getColumnIndex("disc_number")
            val bitrateIndex = cursor.getColumnIndex("bitrate")
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIndex)
                val displayName = cursor.getStringOrNull(displayIndex) ?: "track_$id"
                val (trackNumber, discNumber) = parseMediaStoreTrackAndDisc(
                    rawTrack = cursor.getIntOrNull(trackIndex),
                    rawDisc = cursor.getIntOrNull(discIndex)
                )
                rows.add(
                    MediaStoreTrack(
                        fileId = id,
                        displayName = displayName,
                        title = cursor.getStringOrNull(titleIndex),
                        artist = cursor.getStringOrNull(artistIndex),
                        album = cursor.getStringOrNull(albumIndex),
                        albumArtist = cursor.getStringOrNull(albumArtistIndex),
                        genre = cursor.getStringOrNull(genreIndex),
                        year = cursor.getIntOrNull(yearIndex)?.takeIf { it > 0 },
                        trackNumber = trackNumber,
                        discNumber = discNumber,
                        durationMs = cursor.getLongOrNull(durationIndex) ?: 0L,
                        bitRate = cursor.getIntOrNull(bitrateIndex)?.takeIf { it > 0 },
                        relativePath = cursor.getStringOrNull(relativeIndex) ?: "",
                        dateAddedSec = cursor.getLongOrNull(dateAddedIndex) ?: 0L,
                        dateModifiedSec = cursor.getLongOrNull(dateModifiedIndex) ?: 0L,
                        sizeBytes = cursor.getLongOrNull(sizeIndex) ?: 0L,
                        mimeType = cursor.getStringOrNull(mimeIndex),
                        contentUri = ContentUris.withAppendedId(
                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            id
                        ).toString()
                    )
                )
            }
        }
        return rows
    }

    /**
     * Finds all readable sibling `.lrc`, `.ttml`, and `.txt` files matching [audioKeys] under
     * [whitelistPaths] across `MediaStore.Files` and persisted SAF tree grants.
     */
    internal suspend fun queryAllExternalLyrics(
        whitelistPaths: List<String>,
        audioKeys: Set<String>,
        bypassValidationCache: Boolean = false
    ): ExternalLyricsMultiScanResult {
        val prefixes = whitelistPaths
            .mapNotNull { LibraryPathMatcher.normalizeDirectoryPrefix(it) }
            .distinct()
        if (prefixes.isEmpty() || audioKeys.isEmpty()) {
            return ExternalLyricsMultiScanResult(
                byTrackKey = emptyMap(),
                mediaStoreComplete = true,
                safAllIncomplete = false,
                incompleteSafTreePrefixes = emptySet()
            )
        }
        val rawCandidates = ArrayList<RawExternalLyricsCandidate>()
        val stamps = HashMap<String, LyricsFileStamp>()
        val mediaStoreFailed = queryMediaStoreMultiLyricsFiles(
            prefixes = prefixes,
            audioKeys = audioKeys,
            rawCandidates = rawCandidates,
            stamps = stamps
        )
        val safStatus = querySafMultiLyricsFiles(
            prefixes = prefixes,
            audioKeys = audioKeys,
            rawCandidates = rawCandidates,
            stamps = stamps
        )
        val byTrackKey = assembleExternalLyricsByTrackKey(
            rawCandidates = rawCandidates,
            stamps = stamps,
            bypassValidationCache = bypassValidationCache,
            getCached = { uri, stamp, format -> lyricsInspectionCache.get(uri, stamp, format) },
            putCached = { uri, stamp, format, readable, isTimed ->
                lyricsInspectionCache.put(uri, stamp, format, readable, isTimed)
            },
            readBytes = ::readBoundedExternalLyricsBytes
        )
        return ExternalLyricsMultiScanResult(
            byTrackKey = byTrackKey,
            mediaStoreComplete = !mediaStoreFailed,
            safAllIncomplete = safStatus.allIncomplete,
            incompleteSafTreePrefixes = safStatus.incompleteTreePrefixes
        )
    }

    fun invalidateLyricsCache(uri: String) {
        lyricsInspectionCache.invalidate(uri)
    }

    private suspend fun queryMediaStoreMultiLyricsFiles(
        prefixes: List<String>,
        audioKeys: Set<String>,
        rawCandidates: MutableList<RawExternalLyricsCandidate>,
        stamps: MutableMap<String, LyricsFileStamp>
    ): Boolean = try {
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(
            "_id",
            "_display_name",
            "relative_path",
            MediaStore.MediaColumns.IS_PENDING,
            MediaStore.MediaColumns.DATE_EXPIRES,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.SIZE
        )
        val allMatch = prefixes.any { it.isEmpty() }
        val pathClause: String
        val args: Array<String>
        if (allMatch) {
            pathClause = "1=1"
            args = emptyArray()
        } else {
            pathClause = prefixes.joinToString(" OR ") {
                "relative_path LIKE ? ESCAPE '\\'"
            }
            args = prefixes.map { LibraryPathMatcher.likePattern(it) }.toTypedArray()
        }
        val extensionClause =
            "(LOWER(_display_name) LIKE '%.lrc' OR " +
                "LOWER(_display_name) LIKE '%.ttml' OR " +
                "LOWER(_display_name) LIKE '%.txt')"
        val selection = "$extensionClause AND ($pathClause)"
        val cursor = queryLrcCursor(collection, projection, selection, args) ?: return true
        cursor.use { activeCursor ->
            val idIndex = activeCursor.getColumnIndexOrThrow("_id")
            val nameIndex = activeCursor.getColumnIndexOrThrow("_display_name")
            val pathIndex = activeCursor.getColumnIndexOrThrow("relative_path")
            val pendingIndex = activeCursor.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
            val expiresIndex = activeCursor.getColumnIndex(MediaStore.MediaColumns.DATE_EXPIRES)
            val modifiedIndex = activeCursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
            val sizeIndex = activeCursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
            while (activeCursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val id = activeCursor.getLong(idIndex)
                val name = activeCursor.getStringOrNull(nameIndex) ?: continue
                val path = activeCursor.getStringOrNull(pathIndex) ?: continue
                val isPending = (activeCursor.getIntOrNull(pendingIndex) ?: 0) != 0
                val expiresSec = activeCursor.getLongOrNull(expiresIndex)
                if (shouldSkipPendingLrc(isPending, expiresSec)) {
                    continue
                }
                val format = LyricsFileFormat.fromExtension(name.substringAfterLast('.', ""))
                    ?: continue
                val trackKey = lrcKey(path, name)
                if (trackKey !in audioKeys) continue
                val uri = ContentUris.withAppendedId(collection, id).toString()
                val modified = activeCursor.getLongOrNull(modifiedIndex)
                val size = activeCursor.getLongOrNull(sizeIndex)
                if (modified != null && size != null && modified >= 0L && size >= 0L) {
                    stamps[uri] = LyricsFileStamp(modified = modified, size = size)
                }
                rawCandidates.add(
                    RawExternalLyricsCandidate(
                        trackKey = trackKey,
                        displayName = name,
                        displayNameLower = name.lowercase(Locale.ROOT),
                        uri = uri,
                        format = format,
                        sizeBytes = (size ?: 0L).coerceAtLeast(0L),
                        dateModifiedSec = (modified ?: 0L).coerceAtLeast(0L),
                        isSaf = false,
                        isPending = isPending
                    )
                )
            }
        }
        false
    } catch (e: CancellationException) {
        throw e
    } catch (_: RuntimeException) {
        true
    }

    private suspend fun querySafMultiLyricsFiles(
        prefixes: List<String>,
        audioKeys: Set<String>,
        rawCandidates: MutableList<RawExternalLyricsCandidate>,
        stamps: MutableMap<String, LyricsFileStamp>
    ): SafLyricsScanStatus {
        val safTrees = try {
            localDeviceStateStore.getSafTreeUris()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return SafLyricsScanStatus(
                allIncomplete = true,
                incompleteTreePrefixes = emptySet()
            )
        }
        if (safTrees.isEmpty()) {
            return SafLyricsScanStatus(
                allIncomplete = false,
                incompleteTreePrefixes = emptySet()
            )
        }
        val normalizedTrees = safTrees.entries
            .mapNotNull { (rawRoot, rawTreeUri) ->
                val rootPrefix = LibraryPathMatcher.normalizeDirectoryPrefix(rawRoot)
                    ?: return@mapNotNull null
                val overlapsWhitelist = prefixes.any { prefix ->
                    prefix.isEmpty() ||
                        rootPrefix.startsWith(prefix, ignoreCase = true) ||
                        prefix.startsWith(rootPrefix, ignoreCase = true)
                }
                if (!overlapsWhitelist) null else rootPrefix to rawTreeUri
            }
            .sortedBy { it.first.length }
        val visitedDocs = HashSet<String>()
        val budget = SafTraversalBudget()
        val incompleteTreePrefixes = HashSet<String>()
        val completedRoots = ArrayList<String>()
        for ((rootPrefix, rawTreeUri) in normalizedTrees) {
            currentCoroutineContext().ensureActive()
            if (completedRoots.any { parent ->
                    rootPrefix.startsWith(parent, ignoreCase = true) &&
                        parent.length < rootPrefix.length
                }
            ) {
                continue
            }
            val treePrefix = safTreePrefix(rawTreeUri)
            if (budget.remainingVisited <= 0 || budget.remainingLyrics <= 0) {
                if (treePrefix != null) {
                    incompleteTreePrefixes.add(treePrefix)
                }
                continue
            }
            val treeUri = try {
                rawTreeUri.toUri()
            } catch (_: RuntimeException) {
                if (treePrefix != null) {
                    incompleteTreePrefixes.add(treePrefix)
                }
                continue
            }
            val rootDocId = try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (_: RuntimeException) {
                if (treePrefix != null) {
                    incompleteTreePrefixes.add(treePrefix)
                }
                continue
            }
            val treeState = SafTreeState()
            traverseSafMultiTree(
                treeUri = treeUri,
                parentDocId = rootDocId,
                relativeDir = rootPrefix,
                depth = 0,
                prefixes = prefixes,
                audioKeys = audioKeys,
                visitedDocs = visitedDocs,
                budget = budget,
                treeState = treeState,
                rawCandidates = rawCandidates,
                stamps = stamps
            )
            if (treeState.incomplete) {
                val effectivePrefix = treePrefix ?: safTreePrefix(treeUri.toString())
                if (effectivePrefix != null) {
                    incompleteTreePrefixes.add(effectivePrefix)
                }
            } else {
                completedRoots.add(rootPrefix)
            }
        }
        return SafLyricsScanStatus(
            allIncomplete = false,
            incompleteTreePrefixes = incompleteTreePrefixes
        )
    }

    private suspend fun traverseSafMultiTree(
        treeUri: Uri,
        parentDocId: String,
        relativeDir: String,
        depth: Int,
        prefixes: List<String>,
        audioKeys: Set<String>,
        visitedDocs: MutableSet<String>,
        budget: SafTraversalBudget,
        treeState: SafTreeState,
        rawCandidates: MutableList<RawExternalLyricsCandidate>,
        stamps: MutableMap<String, LyricsFileStamp>
    ) {
        if (depth > MAX_SAF_DEPTH) {
            treeState.incomplete = true
            return
        }
        if (budget.remainingVisited <= 0 || budget.remainingLyrics <= 0) {
            treeState.incomplete = true
            return
        }
        if (!visitedDocs.add("$treeUri|$parentDocId")) return
        val childrenUri = try {
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        } catch (_: RuntimeException) {
            treeState.incomplete = true
            return
        }
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE
        )
        val sortOrder = "${DocumentsContract.Document.COLUMN_DISPLAY_NAME} ASC"
        val subDirs = ArrayList<Pair<String, String>>()
        try {
            val cursor = try {
                context.contentResolver.query(childrenUri, projection, null, null, sortOrder)
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                null
            } ?: context.contentResolver.query(childrenUri, projection, null, null, null)
            if (cursor == null) {
                treeState.incomplete = true
                return
            }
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
                val modifiedIndex = activeCursor.getColumnIndex(
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED
                )
                val sizeIndex = activeCursor.getColumnIndex(
                    DocumentsContract.Document.COLUMN_SIZE
                )
                while (activeCursor.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    if (budget.remainingVisited <= 0) {
                        treeState.incomplete = true
                        return
                    }
                    budget.remainingVisited--
                    val docId = activeCursor.getStringOrNull(idIndex) ?: continue
                    val name = activeCursor.getStringOrNull(nameIndex) ?: continue
                    if (name.isBlank() || name == "." || name == ".." ||
                        name.contains('/') || name.contains('\\')
                    ) {
                        continue
                    }
                    val mime = activeCursor.getStringOrNull(mimeIndex)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (depth >= MAX_SAF_DEPTH) {
                            treeState.incomplete = true
                        } else {
                            subDirs.add(docId to "$relativeDir$name/")
                        }
                        continue
                    }
                    val format = LyricsFileFormat.fromExtension(name.substringAfterLast('.', ""))
                        ?: continue
                    val inWhitelist = prefixes.any { prefix ->
                        prefix.isEmpty() || relativeDir.startsWith(prefix, ignoreCase = true)
                    }
                    if (!inWhitelist) continue
                    val trackKey = lrcKey(relativeDir, name)
                    if (trackKey !in audioKeys) continue
                    if (budget.remainingLyrics <= 0) {
                        treeState.incomplete = true
                        return
                    }
                    budget.remainingLyrics--
                    val docUri = try {
                        DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString()
                    } catch (_: RuntimeException) {
                        treeState.incomplete = true
                        continue
                    }
                    val modifiedMs = activeCursor.getLongOrNull(modifiedIndex)
                    val size = activeCursor.getLongOrNull(sizeIndex)
                    if (modifiedMs != null && size != null && modifiedMs >= 0L && size >= 0L) {
                        stamps[docUri] = LyricsFileStamp(modified = modifiedMs, size = size)
                    }
                    rawCandidates.add(
                        RawExternalLyricsCandidate(
                            trackKey = trackKey,
                            displayName = name,
                            displayNameLower = name.lowercase(Locale.ROOT),
                            uri = docUri,
                            format = format,
                            sizeBytes = (size ?: 0L).coerceAtLeast(0L),
                            dateModifiedSec = if (modifiedMs != null && modifiedMs >= 0L) {
                                modifiedMs / 1000L
                            } else {
                                0L
                            },
                            isSaf = true,
                            isPending = false
                        )
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            treeState.incomplete = true
            return
        }
        subDirs.sortBy { it.second }
        for ((docId, childDir) in subDirs) {
            if (budget.remainingVisited <= 0 || budget.remainingLyrics <= 0) {
                treeState.incomplete = true
                return
            }
            traverseSafMultiTree(
                treeUri = treeUri,
                parentDocId = docId,
                relativeDir = childDir,
                depth = depth + 1,
                prefixes = prefixes,
                audioKeys = audioKeys,
                visitedDocs = visitedDocs,
                budget = budget,
                treeState = treeState,
                rawCandidates = rawCandidates,
                stamps = stamps
            )
        }
    }

    private fun readBoundedExternalLyricsBytes(uri: String): ByteArray? = try {
        context.contentResolver.openInputStream(uri.toUri())?.use { input ->
            ByteStreams.readUpTo(input, MAX_EXTERNAL_LYRICS_VALIDATION_BYTES + 1)
                .takeIf { it.size <= MAX_EXTERNAL_LYRICS_VALIDATION_BYTES }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun queryLrcCursor(
        collection: Uri,
        projection: Array<String>,
        selection: String,
        args: Array<String>
    ): Cursor? {
        currentCoroutineContext().ensureActive()
        val cancellationSignal = CancellationSignal()
        var cursor: Cursor? = null
        return try {
            coroutineScope {
                val finished = AtomicBoolean(false)
                val cancelWatcher = launch(Dispatchers.Unconfined) {
                    try {
                        awaitCancellation()
                    } finally {
                        if (!finished.get()) {
                            cancellationSignal.cancel()
                        }
                    }
                }
                try {
                    ensureActive()
                    val queryArgs = Bundle().apply {
                        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                        if (args.isNotEmpty()) {
                            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                        }
                        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                    }
                    cursor = context.contentResolver.query(
                        collection,
                        projection,
                        queryArgs,
                        cancellationSignal
                    )
                } catch (e: OperationCanceledException) {
                    ensureActive()
                    throw e
                } finally {
                    finished.set(true)
                    cancelWatcher.cancel()
                }
            }
            cursor
        } catch (e: Throwable) {
            cursor?.close()
            throw e
        }
    }

    fun lrcKey(relativePath: String, displayName: String): String {
        val directory = LibraryPathMatcher.normalizeRelativePath(relativePath)
            .lowercase(Locale.ROOT)
        val baseName = displayName.substringBeforeLast('.').lowercase(Locale.ROOT)
        return "$directory|$baseName"
    }

    private fun buildProjection(): Array<String> {
        val columns = mutableListOf(
            "_id",
            "_display_name",
            "title",
            "artist",
            "album",
            "year",
            "track",
            "duration",
            "relative_path",
            "date_added",
            "date_modified",
            "_size",
            "mime_type"
        )
        columns.add("genre")
        columns.add("album_artist")
        columns.add("disc_number")
        columns.add("bitrate")
        return columns.toTypedArray()
    }

    private fun buildSelection(prefixes: List<String>): Pair<String, Array<String>> {
        val musicClause = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        if (prefixes.any { it.isEmpty() }) {
            return musicClause to emptyArray()
        }
        val pathClause = prefixes.joinToString(" OR ") {
            "relative_path LIKE ? ESCAPE '\\'"
        }
        val selection = "$musicClause AND relative_path IS NOT NULL AND ($pathClause)"
        val args = prefixes.map { LibraryPathMatcher.likePattern(it) }.toTypedArray()
        return selection to args
    }

    private fun Cursor.getStringOrNull(index: Int): String? =
        if (index < 0 || isNull(index)) null else getString(index)

    private fun Cursor.getLongOrNull(index: Int): Long? =
        if (index < 0 || isNull(index)) null else getLong(index)

    private fun Cursor.getIntOrNull(index: Int): Int? =
        if (index < 0 || isNull(index)) null else getInt(index)

    private val lyricsInspectionCache = LyricsInspectionCache(
        maxEntries = MAX_LYRICS_VALIDATION_CACHE_SIZE,
        positiveTtlMs = POSITIVE_LYRICS_CACHE_TTL_MS,
        negativeTtlMs = NEGATIVE_LYRICS_CACHE_TTL_MS
    )

    private data class SafLyricsScanStatus(
        val allIncomplete: Boolean,
        val incompleteTreePrefixes: Set<String>
    )

    private class SafTraversalBudget(
        var remainingVisited: Int = MAX_SAF_VISITED_DOCUMENTS,
        var remainingLyrics: Int = MAX_SAF_LYRICS_FILES
    )

    private class SafTreeState(var incomplete: Boolean = false)

    companion object {
        private const val MAX_SAF_DEPTH = 8
        private const val MAX_SAF_VISITED_DOCUMENTS = 100_000
        private const val MAX_SAF_LYRICS_FILES = 25_000
        private const val MAX_EXTERNAL_LYRICS_VALIDATION_BYTES = 2 * 1024 * 1024
        private const val MAX_LYRICS_VALIDATION_CACHE_SIZE = 8_192
        private const val POSITIVE_LYRICS_CACHE_TTL_MS = 5L * 60_000L
        private const val NEGATIVE_LYRICS_CACHE_TTL_MS = 15_000L
    }
}

internal data class LyricsFileStamp(val modified: Long, val size: Long)

internal data class CachedLyricsInspection(
    val stamp: LyricsFileStamp,
    val format: LyricsFileFormat,
    val readable: Boolean,
    val isTimed: Boolean,
    val cachedAtMs: Long = 0L
)

internal class LyricsInspectionCache(
    private val maxEntries: Int = 8_192,
    private val positiveTtlMs: Long = 5L * 60_000L,
    private val negativeTtlMs: Long = 15_000L
) {
    private val lock = Any()
    private val entries =
        object : LinkedHashMap<String, CachedLyricsInspection>(64, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, CachedLyricsInspection>?
            ): Boolean = size > maxEntries
        }

    fun get(
        uri: String,
        currentStamp: LyricsFileStamp?,
        format: LyricsFileFormat,
        nowMs: Long = System.currentTimeMillis()
    ): CachedLyricsInspection? {
        if (currentStamp == null) return null
        val cached = synchronized(lock) {
            val entry = entries[uri] ?: return null
            val ttlMs = if (entry.readable) positiveTtlMs else negativeTtlMs
            if ((nowMs - entry.cachedAtMs) !in 0L..ttlMs) {
                entries.remove(uri)
                return null
            }
            entry
        }
        return if (cached.stamp == currentStamp && cached.format == format) cached else null
    }

    fun put(
        uri: String,
        stamp: LyricsFileStamp,
        format: LyricsFileFormat,
        readable: Boolean,
        isTimed: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ) {
        synchronized(lock) {
            entries[uri] = CachedLyricsInspection(
                stamp = stamp,
                format = format,
                readable = readable,
                isTimed = isTimed,
                cachedAtMs = nowMs
            )
        }
    }

    fun invalidate(uri: String) {
        synchronized(lock) {
            entries.remove(uri)
        }
    }
}

internal suspend fun assembleExternalLyricsByTrackKey(
    rawCandidates: List<RawExternalLyricsCandidate>,
    stamps: Map<String, LyricsFileStamp>,
    bypassValidationCache: Boolean,
    getCached: (
        uri: String,
        currentStamp: LyricsFileStamp?,
        format: LyricsFileFormat
    ) -> CachedLyricsInspection?,
    putCached: (
        uri: String,
        stamp: LyricsFileStamp,
        format: LyricsFileFormat,
        readable: Boolean,
        isTimed: Boolean
    ) -> Unit,
    readBytes: (uri: String) -> ByteArray?
): Map<String, List<DiscoveredExternalLyrics>> {
    val deduped = deduplicateMultiLyricsCandidates(rawCandidates)
    val byTrackKey = HashMap<String, List<DiscoveredExternalLyrics>>(deduped.size)
    for ((trackKey, candidates) in deduped) {
        currentCoroutineContext().ensureActive()
        val discovered = ArrayList<DiscoveredExternalLyrics>(candidates.size)
        for (candidate in candidates) {
            currentCoroutineContext().ensureActive()
            val stamp = stamps[candidate.uri]
            val cached = if (bypassValidationCache) {
                null
            } else {
                getCached(candidate.uri, stamp, candidate.format)
            }
            val isTimed: Boolean
            val sizeBytes: Long
            if (cached != null) {
                if (!cached.readable) continue
                isTimed = cached.isTimed
                sizeBytes = candidate.sizeBytes
            } else {
                val bytes = readBytes(candidate.uri) ?: continue
                val summary = LyricsResolver.inspectBytes(
                    bytes = bytes,
                    fileFormatHint = candidate.format
                )
                val readable = summary != null
                isTimed = summary?.isTimed ?: false
                if (stamp != null) {
                    putCached(
                        candidate.uri,
                        stamp,
                        candidate.format,
                        readable,
                        isTimed
                    )
                }
                if (!readable) continue
                sizeBytes = candidate.sizeBytes.takeIf { it > 0L } ?: bytes.size.toLong()
            }
            val priority = LyricsResolver.autoLyricsTier(
                isTimed = isTimed,
                format = candidate.format,
                isEmbedded = false
            ) * 2 + if (candidate.isPending) 0 else 1
            discovered.add(
                DiscoveredExternalLyrics(
                    displayName = candidate.displayName,
                    displayNameLower = candidate.displayNameLower,
                    uri = candidate.uri,
                    format = candidate.format,
                    isTimed = isTimed,
                    sizeBytes = sizeBytes,
                    dateModifiedSec = candidate.dateModifiedSec,
                    priority = priority,
                    isSaf = candidate.isSaf,
                    isPending = candidate.isPending
                )
            )
        }
        if (discovered.isNotEmpty()) {
            discovered.sortWith(
                compareByDescending<DiscoveredExternalLyrics> { it.priority }
                    .thenBy { it.displayNameLower }
            )
            byTrackKey[trackKey] = discovered
        }
    }
    return byTrackKey
}

internal data class DiscoveredExternalLyrics(
    val displayName: String,
    val displayNameLower: String,
    val uri: String,
    val format: LyricsFileFormat,
    val isTimed: Boolean,
    val sizeBytes: Long,
    val dateModifiedSec: Long,
    val priority: Int,
    val isSaf: Boolean,
    val isPending: Boolean
)

internal data class ExternalLyricsMultiScanResult(
    val byTrackKey: Map<String, List<DiscoveredExternalLyrics>>,
    val mediaStoreComplete: Boolean,
    val safAllIncomplete: Boolean = false,
    val incompleteSafTreePrefixes: Set<String> = emptySet()
)

internal data class RawExternalLyricsCandidate(
    val trackKey: String,
    val displayName: String,
    val displayNameLower: String,
    val uri: String,
    val format: LyricsFileFormat,
    val sizeBytes: Long,
    val dateModifiedSec: Long,
    val isSaf: Boolean,
    val isPending: Boolean
)

/**
 * Deduplicates raw external lyrics candidates per `(trackKey, displayNameLower)`, preferring
 * published rows over pending ones, then SAF-backed URIs over MediaStore URIs, otherwise keeping
 * the first candidate seen.
 */
internal fun deduplicateMultiLyricsCandidates(
    rawCandidates: List<RawExternalLyricsCandidate>
): Map<String, List<RawExternalLyricsCandidate>> {
    val winners = LinkedHashMap<Pair<String, String>, RawExternalLyricsCandidate>()
    for (candidate in rawCandidates) {
        val key = candidate.trackKey to candidate.displayNameLower
        val existing = winners[key]
        if (existing == null || isBetterRawLyricsCandidate(candidate, existing)) {
            winners[key] = candidate
        }
    }
    val grouped = HashMap<String, MutableList<RawExternalLyricsCandidate>>()
    for (winner in winners.values) {
        grouped.getOrPut(winner.trackKey) { ArrayList(2) }.add(winner)
    }
    return grouped
}

private fun isBetterRawLyricsCandidate(
    candidate: RawExternalLyricsCandidate,
    existing: RawExternalLyricsCandidate
): Boolean {
    if (candidate.isPending != existing.isPending) return !candidate.isPending
    if (candidate.isSaf != existing.isSaf) return candidate.isSaf
    return false
}

internal fun safTreePrefix(uri: String): String? {
    val lower = uri.lowercase(Locale.ROOT)
    if (!lower.startsWith("content://")) return null
    val schemeEnd = "content://".length
    val pathStart = lower.indexOf('/', startIndex = schemeEnd)
    if (pathStart <= schemeEnd) return null
    val authority = lower.substring(schemeEnd, pathStart)
    if (authority.contains('?') || authority.contains('#')) return null
    val treeMarker = "/tree/"
    if (!lower.startsWith(treeMarker, startIndex = pathStart)) return null
    val docIdStart = pathStart + treeMarker.length
    var docIdEnd = docIdStart
    while (docIdEnd < lower.length) {
        val ch = lower[docIdEnd]
        if (ch == '/' || ch == '?' || ch == '#') break
        docIdEnd++
    }
    if (docIdEnd <= docIdStart) return null
    return lower.substring(0, docIdEnd)
}

internal fun isSafLyricsUri(uri: String): Boolean = safTreePrefix(uri) != null

/**
 * MediaProvider sets `DATE_EXPIRES` on pending rows created through the MediaStore API, while
 * FUSE-created pending rows (files written directly on disk) keep it null.
 */
internal fun shouldSkipPendingLrc(isPending: Boolean, dateExpiresSec: Long?): Boolean =
    isPending && dateExpiresSec != null
