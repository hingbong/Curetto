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
import kotlinx.coroutines.withTimeoutOrNull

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
     * Finds `.lrc` and `.ttml` files under the whitelist folders via `MediaStore.Files` and any
     * persisted SAF `treeUri` grants. Returns an [ExternalLyricsScanResult] whose map holds
     * `directory|basename` (lowercase directory and basename without extension) to content URI,
     * along with completeness flags for MediaStore and SAF discovery so callers keep old bindings
     * only for the source that did not finish cleanly. When a song has both formats, the highest
     * priority entry wins: published `.ttml`, published `.lrc`, pending `.ttml`, then pending
     * `.lrc`.
     */
    internal suspend fun queryLrcFiles(
        whitelistPaths: List<String>,
        trustedExistingUris: Set<String> = emptySet(),
        bypassValidationCache: Boolean = false
    ): ExternalLyricsScanResult {
        val prefixes = whitelistPaths
            .mapNotNull { LibraryPathMatcher.normalizeDirectoryPrefix(it) }
            .distinct()
        if (prefixes.isEmpty()) {
            return ExternalLyricsScanResult(
                files = emptyMap(),
                mediaStoreComplete = true,
                safAllIncomplete = false,
                incompleteSafTreePrefixes = emptySet()
            )
        }
        val candidates = HashMap<String, MutableList<Pair<String, Int>>>()
        val stamps = HashMap<String, LyricsFileStamp>()
        val mediaStoreFailed = queryMediaStoreLrcFiles(prefixes, candidates, stamps)
        val safStatus = querySafLrcFiles(prefixes, candidates, stamps)
        val result = HashMap<String, String>(candidates.size)
        val priorities = HashMap<String, Int>(candidates.size)
        for ((key, list) in candidates) {
            currentCoroutineContext().ensureActive()
            val selected = selectReadableLyricsCandidate(
                candidates = list,
                read = ::readBoundedExternalLyricsBytes,
                canSkipSingleValidation = { uri ->
                    !bypassValidationCache &&
                        uri in trustedExistingUris &&
                        !hasLyricsStampChanged(uri, stamps[uri])
                },
                cachedReadability = { uri, isTtml ->
                    if (bypassValidationCache) {
                        null
                    } else {
                        getCachedLyricsReadability(uri, stamps[uri], isTtml)
                    }
                },
                onValidated = { uri, isTtml, readable ->
                    stamps[uri]?.let { stamp ->
                        putCachedLyricsReadability(uri, stamp, isTtml, readable)
                    }
                }
            ) ?: continue
            result[key] = selected.first
            priorities[key] = selected.second
        }
        return ExternalLyricsScanResult(
            files = result,
            mediaStoreComplete = !mediaStoreFailed,
            safAllIncomplete = safStatus.allIncomplete,
            incompleteSafTreePrefixes = safStatus.incompleteTreePrefixes,
            priorities = priorities
        )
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
                    getCachedLyricsInspection(candidate.uri, stamp, candidate.format)
                }
                val isTimed: Boolean
                val sizeBytes: Long
                if (cached != null) {
                    if (!cached.readable) continue
                    isTimed = cached.isTimed
                    sizeBytes = candidate.sizeBytes
                } else {
                    val bytes = readBoundedExternalLyricsBytes(candidate.uri) ?: continue
                    val summary = LyricsResolver.inspectBytes(
                        bytes = bytes,
                        fileFormatHint = candidate.format
                    )
                    val readable = summary != null
                    isTimed = summary?.isTimed ?: false
                    if (stamp != null) {
                        putCachedLyricsInspection(
                            uri = candidate.uri,
                            stamp = stamp,
                            format = candidate.format,
                            readable = readable,
                            isTimed = isTimed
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
        return ExternalLyricsMultiScanResult(
            byTrackKey = byTrackKey,
            mediaStoreComplete = !mediaStoreFailed,
            safAllIncomplete = safStatus.allIncomplete,
            incompleteSafTreePrefixes = safStatus.incompleteTreePrefixes
        )
    }

    fun invalidateLyricsCache(uri: String) {
        synchronized(lyricsReadabilityLock) {
            lyricsReadabilityCache.remove(uri)
            lyricsInspectionCache.remove(uri)
        }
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
        val visitedDocs = HashSet<String>()
        val budget = SafTraversalBudget()
        val incompleteTreePrefixes = HashSet<String>()
        for ((rawRoot, rawTreeUri) in safTrees) {
            currentCoroutineContext().ensureActive()
            val rootPrefix = LibraryPathMatcher.normalizeDirectoryPrefix(rawRoot) ?: continue
            val overlapsWhitelist = prefixes.any { prefix ->
                prefix.isEmpty() ||
                    rootPrefix.startsWith(prefix, ignoreCase = true) ||
                    prefix.startsWith(rootPrefix, ignoreCase = true)
            }
            if (!overlapsWhitelist) continue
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

    private suspend fun queryMediaStoreLrcFiles(
        prefixes: List<String>,
        candidates: MutableMap<String, MutableList<Pair<String, Int>>>,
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
            "(LOWER(_display_name) LIKE '%.lrc' OR LOWER(_display_name) LIKE '%.ttml')"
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
                // Skip in-progress MediaStore-API pending rows (which carry DATE_EXPIRES)
                // while keeping FUSE-created pending rows (whose DATE_EXPIRES is null).
                if (shouldSkipPendingLrc(isPending, expiresSec)) {
                    continue
                }
                val isTtml = name.lowercase(Locale.ROOT).endsWith(".ttml")
                val priority = externalLyricsPriority(isTtml = isTtml, isPending = isPending)
                val key = lrcKey(path, name)
                val uri = ContentUris.withAppendedId(collection, id).toString()
                val modified = activeCursor.getLongOrNull(modifiedIndex)
                val size = activeCursor.getLongOrNull(sizeIndex)
                if (modified != null && size != null && modified >= 0L && size >= 0L) {
                    stamps[uri] = LyricsFileStamp(modified = modified, size = size)
                }
                recordExternalLyrics(candidates, key, uri, priority)
            }
        }
        false
    } catch (e: CancellationException) {
        throw e
    } catch (_: RuntimeException) {
        true
    }

    private suspend fun querySafLrcFiles(
        prefixes: List<String>,
        candidates: MutableMap<String, MutableList<Pair<String, Int>>>,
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
        val visitedDocs = HashSet<String>()
        val budget = SafTraversalBudget()
        val incompleteTreePrefixes = HashSet<String>()
        for ((rawRoot, rawTreeUri) in safTrees) {
            currentCoroutineContext().ensureActive()
            val rootPrefix = LibraryPathMatcher.normalizeDirectoryPrefix(rawRoot) ?: continue
            val overlapsWhitelist = prefixes.any { prefix ->
                prefix.isEmpty() ||
                    rootPrefix.startsWith(prefix, ignoreCase = true) ||
                    prefix.startsWith(rootPrefix, ignoreCase = true)
            }
            if (!overlapsWhitelist) continue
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
            traverseSafTree(
                treeUri = treeUri,
                parentDocId = rootDocId,
                relativeDir = rootPrefix,
                depth = 0,
                prefixes = prefixes,
                visitedDocs = visitedDocs,
                budget = budget,
                treeState = treeState,
                candidates = candidates,
                stamps = stamps
            )
            if (treeState.incomplete) {
                val effectivePrefix = treePrefix ?: safTreePrefix(treeUri.toString())
                if (effectivePrefix != null) {
                    incompleteTreePrefixes.add(effectivePrefix)
                }
            }
        }
        return SafLyricsScanStatus(
            allIncomplete = false,
            incompleteTreePrefixes = incompleteTreePrefixes
        )
    }

    private suspend fun traverseSafTree(
        treeUri: Uri,
        parentDocId: String,
        relativeDir: String,
        depth: Int,
        prefixes: List<String>,
        visitedDocs: MutableSet<String>,
        budget: SafTraversalBudget,
        treeState: SafTreeState,
        candidates: MutableMap<String, MutableList<Pair<String, Int>>>,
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
                    val lower = name.lowercase(Locale.ROOT)
                    val isTtml = lower.endsWith(".ttml")
                    val isLrc = lower.endsWith(".lrc")
                    if (!isTtml && !isLrc) continue
                    val inWhitelist = prefixes.any { prefix ->
                        prefix.isEmpty() || relativeDir.startsWith(prefix, ignoreCase = true)
                    }
                    if (!inWhitelist) continue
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
                    val modified = activeCursor.getLongOrNull(modifiedIndex)
                    val size = activeCursor.getLongOrNull(sizeIndex)
                    if (modified != null && size != null && modified >= 0L && size >= 0L) {
                        stamps[docUri] = LyricsFileStamp(modified = modified, size = size)
                    }
                    val priority = externalLyricsPriority(isTtml = isTtml, isPending = false)
                    recordExternalLyrics(
                        candidates = candidates,
                        key = lrcKey(relativeDir, name),
                        uri = docUri,
                        priority = priority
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
            traverseSafTree(
                treeUri = treeUri,
                parentDocId = docId,
                relativeDir = childDir,
                depth = depth + 1,
                prefixes = prefixes,
                visitedDocs = visitedDocs,
                budget = budget,
                treeState = treeState,
                candidates = candidates,
                stamps = stamps
            )
        }
    }

    private fun recordExternalLyrics(
        candidates: MutableMap<String, MutableList<Pair<String, Int>>>,
        key: String,
        uri: String,
        priority: Int
    ) {
        val list = candidates.getOrPut(key) { ArrayList(2) }
        val existingIndex = list.indexOfFirst { it.first == uri }
        if (existingIndex >= 0) {
            if (priority > list[existingIndex].second) {
                list[existingIndex] = uri to priority
            }
        } else {
            list.add(uri to priority)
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

    internal suspend fun lookupMediaStoreLyricsPriorities(
        fileIds: Collection<Long>
    ): MediaStoreLyricsPriorityLookup = lookupMediaStoreLyricsPrioritiesBatched(fileIds) { chunk ->
        queryMediaStoreLyricsPriorityBatch(chunk)
    }

    private suspend fun queryMediaStoreLyricsPriorityBatch(fileIds: List<Long>): Map<Long, Int>? {
        if (fileIds.isEmpty()) return emptyMap()
        return try {
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
            val projection = arrayOf(
                "_id",
                "_display_name",
                MediaStore.MediaColumns.IS_PENDING,
                MediaStore.MediaColumns.DATE_EXPIRES
            )
            val placeholders = List(fileIds.size) { "?" }.joinToString(",")
            val cursor = queryLrcCursor(
                collection = collection,
                projection = projection,
                selection = "_id IN ($placeholders)",
                args = fileIds.map { it.toString() }.toTypedArray()
            ) ?: return null
            val batchPriorities = HashMap<Long, Int>()
            cursor.use { activeCursor ->
                val idIndex = activeCursor.getColumnIndex("_id")
                val nameIndex = activeCursor.getColumnIndex("_display_name")
                val pendingIndex = activeCursor.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                val expiresIndex = activeCursor.getColumnIndex(MediaStore.MediaColumns.DATE_EXPIRES)
                while (activeCursor.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val id = activeCursor.getLongOrNull(idIndex) ?: continue
                    val name = activeCursor.getStringOrNull(nameIndex) ?: continue
                    val isPending = (activeCursor.getIntOrNull(pendingIndex) ?: 0) != 0
                    val expiresSec = activeCursor.getLongOrNull(expiresIndex)
                    if (shouldSkipPendingLrc(isPending, expiresSec)) continue
                    val lower = name.lowercase(Locale.ROOT)
                    val priority = when {
                        lower.endsWith(".ttml") -> externalLyricsPriority(
                            isTtml = true,
                            isPending = isPending
                        )
                        lower.endsWith(".lrc") -> externalLyricsPriority(
                            isTtml = false,
                            isPending = isPending
                        )
                        else -> continue
                    }
                    batchPriorities[id] = priority
                }
            }
            batchPriorities
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            null
        }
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

    private val lyricsReadabilityLock = Any()
    private val lyricsReadabilityCache =
        object : LinkedHashMap<String, CachedLyricsReadability>(64, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, CachedLyricsReadability>?
            ): Boolean = size > MAX_LYRICS_VALIDATION_CACHE_SIZE
        }
    private val lyricsInspectionCache =
        object : LinkedHashMap<String, CachedLyricsInspection>(64, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, CachedLyricsInspection>?
            ): Boolean = size > MAX_LYRICS_VALIDATION_CACHE_SIZE
        }

    private fun getCachedLyricsInspection(
        uri: String,
        currentStamp: LyricsFileStamp?,
        format: LyricsFileFormat
    ): CachedLyricsInspection? {
        if (currentStamp == null) return null
        val cached = synchronized(lyricsReadabilityLock) { lyricsInspectionCache[uri] }
            ?: return null
        return if (cached.stamp == currentStamp && cached.format == format) cached else null
    }

    private fun putCachedLyricsInspection(
        uri: String,
        stamp: LyricsFileStamp,
        format: LyricsFileFormat,
        readable: Boolean,
        isTimed: Boolean
    ) {
        synchronized(lyricsReadabilityLock) {
            lyricsInspectionCache[uri] = CachedLyricsInspection(
                stamp = stamp,
                format = format,
                readable = readable,
                isTimed = isTimed
            )
        }
    }

    private fun hasLyricsStampChanged(uri: String, currentStamp: LyricsFileStamp?): Boolean {
        if (currentStamp == null) return false
        val cached = synchronized(lyricsReadabilityLock) { lyricsReadabilityCache[uri] }
            ?: return false
        return cached.stamp != currentStamp
    }

    private fun getCachedLyricsReadability(
        uri: String,
        currentStamp: LyricsFileStamp?,
        isTtml: Boolean
    ): Boolean? {
        if (currentStamp == null) return null
        val cached = synchronized(lyricsReadabilityLock) { lyricsReadabilityCache[uri] }
            ?: return null
        return if (cached.stamp == currentStamp && cached.isTtml == isTtml) {
            cached.readable
        } else {
            null
        }
    }

    private fun putCachedLyricsReadability(
        uri: String,
        stamp: LyricsFileStamp,
        isTtml: Boolean,
        readable: Boolean
    ) {
        synchronized(lyricsReadabilityLock) {
            lyricsReadabilityCache[uri] = CachedLyricsReadability(
                stamp = stamp,
                isTtml = isTtml,
                readable = readable
            )
        }
    }

    private data class LyricsFileStamp(val modified: Long, val size: Long)

    private data class CachedLyricsReadability(
        val stamp: LyricsFileStamp,
        val isTtml: Boolean,
        val readable: Boolean
    )

    private data class CachedLyricsInspection(
        val stamp: LyricsFileStamp,
        val format: LyricsFileFormat,
        val readable: Boolean,
        val isTimed: Boolean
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
    }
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

private const val MAX_EXTERNAL_LYRICS_PRIORITY = 3
private const val MEDIASTORE_PRIORITY_LOOKUP_BATCH_SIZE = 500
private const val MEDIASTORE_PRIORITY_LOOKUP_TIMEOUT_MS = 5_000L

internal data class MediaStoreLyricsPriorityLookup(
    val priorities: Map<Long, Int> = emptyMap(),
    val unresolvedFileIds: Set<Long> = emptySet()
)

internal suspend fun lookupMediaStoreLyricsPrioritiesBatched(
    fileIds: Collection<Long>,
    batchSize: Int = MEDIASTORE_PRIORITY_LOOKUP_BATCH_SIZE,
    timeoutMs: Long = MEDIASTORE_PRIORITY_LOOKUP_TIMEOUT_MS,
    queryBatch: suspend (List<Long>) -> Map<Long, Int>?
): MediaStoreLyricsPriorityLookup {
    require(batchSize > 0) { "batchSize must be positive" }
    val distinctIds = fileIds.distinct()
    if (distinctIds.isEmpty()) return MediaStoreLyricsPriorityLookup()
    val priorities = HashMap<Long, Int>()
    val completedIds = HashSet<Long>()
    withTimeoutOrNull(timeoutMs) {
        for (chunk in distinctIds.chunked(batchSize)) {
            currentCoroutineContext().ensureActive()
            val batchResult = try {
                queryBatch(chunk)
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                null
            } ?: break
            priorities.putAll(batchResult)
            completedIds.addAll(chunk)
        }
    }
    val unresolved = distinctIds.filterTo(HashSet()) { it !in completedIds }
    return MediaStoreLyricsPriorityLookup(
        priorities = priorities,
        unresolvedFileIds = unresolved
    )
}

internal fun parseMediaStoreFileId(uri: String): Long? {
    val normalized = uri.substringBefore('#').substringBefore('?')
    val prefix = "content://media/"
    if (!normalized.lowercase(Locale.ROOT).startsWith(prefix)) return null
    val segments = normalized.substring(prefix.length).split('/')
    if (segments.size != 3) return null
    if (segments[0].isBlank() || !segments[1].equals("file", ignoreCase = true)) return null
    return segments[2].toLongOrNull()?.takeIf { it > 0L }
}

internal fun inferredExternalLyricsPriority(uri: String): Int? {
    val path = uri.substringBefore('#').substringBefore('?').lowercase(Locale.ROOT)
    return when {
        path.endsWith(".ttml") -> 3
        path.endsWith(".lrc") -> 2
        else -> null
    }
}

internal data class ExternalLyricsScanResult(
    val files: Map<String, String>,
    val mediaStoreComplete: Boolean,
    val safAllIncomplete: Boolean = false,
    val incompleteSafTreePrefixes: Set<String> = emptySet(),
    val priorities: Map<String, Int> = emptyMap(),
    val existingMediaStorePriorities: Map<Long, Int> = emptyMap(),
    val unresolvedMediaStoreFileIds: Set<Long> = emptySet()
) {
    fun mediaStoreFileIdNeedingPriorityLookup(key: String, existingUri: String?): Long? {
        if (mediaStoreComplete || existingUri == null || isSafLyricsUri(existingUri)) {
            return null
        }
        val freshUri = files[key] ?: return null
        val freshPriority = priorities[key]
            ?: inferredExternalLyricsPriority(freshUri)
            ?: return null
        if (freshPriority >= MAX_EXTERNAL_LYRICS_PRIORITY) return null
        if (inferredExternalLyricsPriority(existingUri) != null) return null
        return parseMediaStoreFileId(existingUri)
    }

    fun resolveUri(key: String, existingUri: String?): String? {
        val existingSourceIncomplete = existingUri != null &&
            isSourceIncomplete(existingUri)
        val freshUri = files[key]
        if (freshUri != null) {
            if (existingUri != null && existingSourceIncomplete) {
                val freshPriority = priorities[key]
                    ?: inferredExternalLyricsPriority(freshUri)
                if (freshPriority != null && freshPriority < MAX_EXTERNAL_LYRICS_PRIORITY) {
                    if (inferredExternalLyricsPriority(existingUri) == null &&
                        !isSafLyricsUri(existingUri) &&
                        parseMediaStoreFileId(existingUri)?.let {
                            it in unresolvedMediaStoreFileIds
                        } == true
                    ) {
                        return existingUri
                    }
                    val existingPriority = resolveExistingPriority(existingUri)
                    if (existingPriority != null && existingPriority > freshPriority) {
                        return existingUri
                    }
                }
            }
            return freshUri
        }
        if (existingUri == null) return null
        return if (existingSourceIncomplete) existingUri else null
    }

    private fun resolveExistingPriority(existingUri: String): Int? {
        val inferred = inferredExternalLyricsPriority(existingUri)
        if (inferred != null) return inferred
        if (isSafLyricsUri(existingUri)) return null
        return parseMediaStoreFileId(existingUri)?.let { existingMediaStorePriorities[it] }
    }

    private fun isSourceIncomplete(uri: String): Boolean {
        val treePrefix = safTreePrefix(uri)
        return if (treePrefix != null) {
            safAllIncomplete || treePrefix in incompleteSafTreePrefixes
        } else {
            !mediaStoreComplete
        }
    }
}

/**
 * MediaProvider sets `DATE_EXPIRES` on pending rows created through the MediaStore API, while
 * FUSE-created pending rows (files written directly on disk) keep it null.
 */
internal fun shouldSkipPendingLrc(isPending: Boolean, dateExpiresSec: Long?): Boolean =
    isPending && dateExpiresSec != null

/** Ranks bound external lyrics files: published `.ttml`, published `.lrc`, then pending ones. */
internal fun externalLyricsPriority(isTtml: Boolean, isPending: Boolean): Int = when {
    isTtml && !isPending -> 3
    !isTtml && !isPending -> 2
    isTtml && isPending -> 1
    else -> 0
}

internal suspend fun selectReadableLyricsCandidate(
    candidates: List<Pair<String, Int>>,
    read: (String) -> ByteArray?,
    canSkipSingleValidation: (String) -> Boolean = { false },
    cachedReadability: (String, Boolean) -> Boolean? = { _, _ -> null },
    onValidated: (String, Boolean, Boolean) -> Unit = { _, _, _ -> }
): Pair<String, Int>? {
    if (candidates.isEmpty()) return null
    if (candidates.size == 1 && canSkipSingleValidation(candidates[0].first)) {
        return candidates[0]
    }
    val ttmlPublished = externalLyricsPriority(isTtml = true, isPending = false)
    val ttmlPending = externalLyricsPriority(isTtml = true, isPending = true)
    for (candidate in candidates.sortedByDescending { it.second }) {
        currentCoroutineContext().ensureActive()
        val isTtml = candidate.second == ttmlPublished || candidate.second == ttmlPending
        val cached = cachedReadability(candidate.first, isTtml)
        if (cached != null) {
            if (cached) return candidate
            continue
        }
        val bytes = read(candidate.first) ?: continue
        val readable = LyricsResolver.isReadableExternalLyrics(bytes, expectTtml = isTtml)
        onValidated(candidate.first, isTtml, readable)
        if (readable) return candidate
    }
    return null
}
