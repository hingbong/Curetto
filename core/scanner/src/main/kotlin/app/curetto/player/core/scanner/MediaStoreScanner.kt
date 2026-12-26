package app.curetto.player.core.scanner

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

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
class MediaStoreScanner @Inject constructor(@ApplicationContext private val context: Context) {
    fun queryTracks(whitelistPaths: List<String>): List<MediaStoreTrack> {
        val prefixes = whitelistPaths
            .mapNotNull { LibraryPathMatcher.normalizeDirectoryPrefix(it) }
            .distinct()
        if (prefixes.isEmpty()) return emptyList()
        val projection = buildProjection()
        val selection = buildSelection(prefixes)
        val rows = ArrayList<MediaStoreTrack>()
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection.first,
            selection.second,
            null
        )?.use { cursor ->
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
     * Finds `.lrc` and `.ttml` files under the whitelist folders. Returns a map of
     * `directory|basename` (lowercase basename without extension) to content URI, or null when the
     * Files collection could not be queried (for example missing permission), so the caller keeps
     * old bindings. When a song has both formats, the highest priority entry wins: published
     * `.ttml`, published `.lrc`, pending `.ttml`, then pending `.lrc`.
     */
    fun queryLrcFiles(whitelistPaths: List<String>): Map<String, String>? {
        val prefixes = whitelistPaths
            .mapNotNull { LibraryPathMatcher.normalizeDirectoryPrefix(it) }
            .distinct()
        if (prefixes.isEmpty()) return emptyMap()
        return try {
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
            val projection = arrayOf(
                "_id",
                "_display_name",
                "relative_path",
                MediaStore.MediaColumns.IS_PENDING,
                MediaStore.MediaColumns.DATE_EXPIRES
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
            val result = HashMap<String, String>()
            val priorities = HashMap<String, Int>()
            queryLrcCursor(collection, projection, selection, args)?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow("_id")
                val nameIndex = cursor.getColumnIndexOrThrow("_display_name")
                val pathIndex = cursor.getColumnIndexOrThrow("relative_path")
                val pendingIndex = cursor.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                val expiresIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_EXPIRES)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idIndex)
                    val name = cursor.getStringOrNull(nameIndex) ?: continue
                    val path = cursor.getStringOrNull(pathIndex) ?: continue
                    val isPending = (cursor.getIntOrNull(pendingIndex) ?: 0) != 0
                    val expiresSec = cursor.getLongOrNull(expiresIndex)
                    // Skip in-progress MediaStore-API pending rows (which carry DATE_EXPIRES)
                    // while keeping FUSE-created pending rows (whose DATE_EXPIRES is null).
                    if (shouldSkipPendingLrc(isPending, expiresSec)) {
                        continue
                    }
                    val isTtml = name.lowercase(Locale.ROOT).endsWith(".ttml")
                    val priority = externalLyricsPriority(isTtml = isTtml, isPending = isPending)
                    val key = lrcKey(path, name)
                    val existingPriority = priorities[key]
                    if (existingPriority == null || priority > existingPriority) {
                        val uri = ContentUris.withAppendedId(collection, id).toString()
                        result[key] = uri
                        priorities[key] = priority
                    }
                }
            }
            result
        } catch (e: SecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun queryLrcCursor(
        collection: Uri,
        projection: Array<String>,
        selection: String,
        args: Array<String>
    ): Cursor? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val queryArgs = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            if (args.isNotEmpty()) {
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            }
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        context.contentResolver.query(collection, projection, queryArgs, null)
    } else {
        @Suppress("DEPRECATION")
        val queryUri = MediaStore.setIncludePending(collection)
        context.contentResolver.query(queryUri, projection, selection, args, null)
    }

    fun lrcKey(relativePath: String, displayName: String): String {
        val directory = LibraryPathMatcher.normalizeRelativePath(relativePath)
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            columns.add("genre")
            columns.add("album_artist")
            columns.add("disc_number")
            columns.add("bitrate")
        }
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
