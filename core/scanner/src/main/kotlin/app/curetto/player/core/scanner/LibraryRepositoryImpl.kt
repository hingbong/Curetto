package app.curetto.player.core.scanner

import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.room3.withWriteTransaction
import app.curetto.player.core.database.CurettoDatabase
import app.curetto.player.core.database.dao.PlaylistDao
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.entity.PlaylistEntity
import app.curetto.player.core.database.entity.PlaylistTrackEntity
import app.curetto.player.core.database.model.TrackSummaryProjection
import app.curetto.player.core.database.toDetail
import app.curetto.player.core.database.toSummary
import app.curetto.player.core.model.AlbumSummary
import app.curetto.player.core.model.ArtistSummary
import app.curetto.player.core.model.FolderSummary
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.PlaylistEntry
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.ScanProgress
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.TrackSummary
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withContext

@Singleton
class LibraryRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: CurettoDatabase,
    private val trackDao: TrackDao,
    private val playlistDao: PlaylistDao,
    private val scanner: LibraryScanner,
    private val preferencesRepository: PreferencesRepository
) : LibraryRepository {
    private val computationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** One watched query shared by every library surface, retained briefly for warm returns. */
    private val visibleTrackProjections: SharedFlow<List<TrackSummaryProjection>> =
        trackDao.observeVisibleTrackProjections().shareIn(
            scope = computationScope,
            started = SharingStarted.WhileSubscribed(CACHE_TTL_MS),
            replay = 1
        )

    private val pinyinFallbackForHan: Flow<Boolean> = preferencesRepository.observePreferences()
        .map { it.pinyinFallbackForHan }
        .distinctUntilChanged()

    private val visibleTrackSummaries: SharedFlow<List<TrackSummary>> =
        combine(visibleTrackProjections, pinyinFallbackForHan) { projections, pinyinFallback ->
            projections.toSortedSummaries(pinyinFallback)
        }.shareIn(
            scope = computationScope,
            started = SharingStarted.WhileSubscribed(CACHE_TTL_MS),
            replay = 1
        )

    private val allTrackProjections: SharedFlow<List<TrackSummaryProjection>> =
        trackDao.observeAllTrackProjections().shareIn(
            scope = computationScope,
            started = SharingStarted.WhileSubscribed(CACHE_TTL_MS),
            replay = 1
        )

    override fun observeVisibleTracks(query: String): Flow<List<TrackSummary>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return visibleTrackSummaries
        return visibleTrackSummaries.map { tracks ->
            tracks.filter { track -> track.matchesSearchQuery(trimmed) }
        }.flowOn(Dispatchers.Default)
    }

    override fun observeAlbums(): Flow<List<AlbumSummary>> = combine(
        visibleTrackProjections,
        pinyinFallbackForHan
    ) { projections, pinyinFallback ->
        projections.groupBy { it.albumKey }.map { (albumKey, tracks) ->
            val first = tracks.first()
            val albumName = tracks.firstNotNullOfOrNull { track ->
                track.albumName.takeIf { it.isNotBlank() }
            } ?: first.albumName
            val displayArtist = tracks.firstNotNullOfOrNull { track ->
                track.albumArtists.takeIf { it.isNotEmpty() }
            }?.joinToString(" / ") ?: tracks.flatMap { it.artists }.distinct()
                .joinToString(" / ")
            val artworkTrack = tracks.firstOrNull { it.hasArtwork } ?: first
            AlbumSummary(
                albumKey = albumKey,
                albumName = albumName,
                displayArtist = displayArtist,
                year = tracks.firstNotNullOfOrNull { it.year },
                trackCount = tracks.size,
                totalDurationMs = tracks.sumOf { it.durationMs },
                artworkUri = artworkTrack.contentUri,
                hasHiResTrack = tracks.any { it.isHiRes }
            )
        }.map { album ->
            val sortKey = SortKeyGenerator.effectiveSortKey(
                null,
                album.albumName,
                pinyinFallback
            ) ?: SortKeyGenerator.localSortKey(album.albumName)
            album to sortKey
        }.sortedWith { left, right ->
            SortKeyGenerator.compareLabels(
                left.first.albumName,
                left.second,
                right.first.albumName,
                right.second
            )
        }.map { it.first }
    }.flowOn(Dispatchers.Default)

    override fun observeAlbumTracks(albumKey: String): Flow<List<TrackSummary>> =
        combine(visibleTrackProjections, pinyinFallbackForHan) { projections, pinyinFallback ->
            projections.filter { it.albumKey == albumKey }.toSortedSummaries(pinyinFallback)
        }.flowOn(Dispatchers.Default)

    override fun observeArtists(): Flow<List<ArtistSummary>> =
        combine(visibleTrackProjections, pinyinFallbackForHan) { projections, pinyinFallback ->
            buildArtistSummaries(projections, pinyinFallback) { track -> track.artists }
        }.flowOn(Dispatchers.Default)

    override fun observeAlbumArtists(): Flow<List<ArtistSummary>> =
        combine(visibleTrackProjections, pinyinFallbackForHan) { projections, pinyinFallback ->
            buildArtistSummaries(projections, pinyinFallback) { track ->
                track.albumArtists
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
            }
        }.flowOn(Dispatchers.Default)

    private fun buildArtistSummaries(
        projections: List<TrackSummaryProjection>,
        pinyinFallback: Boolean,
        artistNames: (TrackSummaryProjection) -> List<String>
    ): List<ArtistSummary> {
        val accumulators = LinkedHashMap<String, ArtistAccumulator>()
        for (track in projections) {
            for (artist in artistNames(track)) {
                accumulators.getOrPut(artist) { ArtistAccumulator() }.add(track, artist)
            }
        }
        return accumulators.map { (name, accumulator) ->
            val sortKey = accumulator.explicitSortKey
                ?: artistSortKey(name, pinyinFallback)
            ArtistSummary(
                name = name,
                sortKey = sortKey,
                trackCount = accumulator.trackCount,
                albumCount = accumulator.albumKeys.size,
                artworkUri = accumulator.artworkUri ?: accumulator.fallbackArtworkUri
            )
        }.sortedWith { left, right ->
            SortKeyGenerator.compareLabels(left.name, left.sortKey, right.name, right.sortKey)
        }
    }

    private fun artistSortKey(name: String, pinyinFallback: Boolean): String {
        if (pinyinFallback) {
            return SortKeyGenerator.effectiveSortKey(null, name, pinyinFallback = true)
                ?: SortKeyGenerator.localSortKey(name)
                ?: SortKeyGenerator.normalize(name)
        }
        return SortKeyGenerator.localSortKey(name) ?: SortKeyGenerator.normalize(name)
    }

    override fun observeArtistTracks(artistName: String): Flow<List<TrackSummary>> =
        combine(visibleTrackProjections, pinyinFallbackForHan) { projections, pinyinFallback ->
            projections.filter { artistName in it.artists }.toSortedSummaries(pinyinFallback)
        }.flowOn(Dispatchers.Default)

    override fun observeFolders(): Flow<List<FolderSummary>> =
        visibleTrackProjections.map { projections ->
            projections.groupBy { it.relativePath }.map { (relativePath, tracks) ->
                FolderSummary(
                    relativePath = relativePath,
                    folderName = folderDisplayName(relativePath),
                    trackCount = tracks.size
                )
            }.sortedBy { it.relativePath.lowercase() }
        }.flowOn(Dispatchers.Default)

    override fun observeFolderTracks(relativePath: String): Flow<List<TrackSummary>> =
        combine(visibleTrackProjections, pinyinFallbackForHan) { projections, pinyinFallback ->
            projections.filter { it.relativePath == relativePath }.toSortedSummaries(pinyinFallback)
        }.flowOn(Dispatchers.Default)

    override fun observePlaylists(): Flow<List<PlaylistSummary>> = combine(
        playlistDao.observePlaylists(),
        playlistDao.observeAllEntries(),
        allTrackProjections
    ) { playlists, entries, tracks ->
        val index = TrackIndex(tracks)
        val entriesByPlaylist = entries.groupBy { it.playlistId }
        playlists.map { playlist ->
            val playlistEntries = entriesByPlaylist[playlist.id].orEmpty()
            val artworkUri = playlistEntries.firstNotNullOfOrNull { entry ->
                index.resolve(entry.trackFingerprint, entry.semanticKey)
                    ?.takeIf { it.hasArtwork }
                    ?.contentUri
            } ?: playlistEntries.firstNotNullOfOrNull { entry ->
                index.resolve(entry.trackFingerprint, entry.semanticKey)?.contentUri
            }
            PlaylistSummary(
                id = playlist.id,
                playlistUuid = playlist.playlistUuid,
                name = playlist.name,
                trackCount = playlistEntries.size,
                artworkUri = artworkUri,
                updatedAtMs = playlist.updatedAtMs
            )
        }
    }.flowOn(Dispatchers.Default)

    override fun observePlaylistEntries(playlistId: Long): Flow<List<PlaylistEntry>> = combine(
        playlistDao.observeEntries(playlistId),
        allTrackProjections
    ) { entries, tracks ->
        val index = TrackIndex(tracks)
        entries.map { entry ->
            PlaylistEntry(
                position = entry.position,
                trackFingerprint = entry.trackFingerprint,
                semanticKey = entry.semanticKey,
                titleSnapshot = entry.titleSnapshot,
                artistSnapshot = entry.artistSnapshot,
                resolvedTrack = index.resolve(entry.trackFingerprint, entry.semanticKey)
                    ?.toSummary()
            )
        }
    }.flowOn(Dispatchers.Default)

    override suspend fun getTrackDetail(fileId: Long): TrackDetail? = withContext(Dispatchers.IO) {
        trackDao.getEntity(fileId)?.toDetail()
    }

    /**
     * Prefers a readable external `.lrc` file (usually time-synced) and falls back to embedded
     * lyrics (plain text is handled by [LrcParser] as untimed lines).
     */
    override suspend fun getTrackLyrics(fileId: Long): List<LrcLine> = withContext(Dispatchers.IO) {
        val entity = trackDao.getEntity(fileId) ?: return@withContext emptyList()
        val external = entity.externalLrcUri?.let { readExternalLyricsBytes(it) }
        if (external != null && external.isNotEmpty()) {
            val parsed = LrcParser.parse(external)
            if (parsed.isNotEmpty()) return@withContext parsed
        }
        entity.embeddedLyrics?.let { LrcParser.parse(it) }.orEmpty()
    }

    override suspend fun createPlaylist(name: String): Long = withContext(Dispatchers.IO) {
        val cleanedName = name.trim().ifEmpty {
            ContextCompat.getContextForLanguage(context)
                .getString(R.string.default_playlist_name)
        }
        playlistDao.insertPlaylist(
            PlaylistEntity(
                playlistUuid = UUID.randomUUID().toString(),
                name = cleanedName,
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    override suspend fun renamePlaylist(playlistId: Long, newName: String) {
        val cleanedName = newName.trim()
        if (cleanedName.isEmpty()) return
        withContext(Dispatchers.IO) {
            val playlist = playlistDao.getPlaylist(playlistId) ?: return@withContext
            playlistDao.updatePlaylist(
                playlist.copy(name = cleanedName, updatedAtMs = System.currentTimeMillis())
            )
        }
    }

    override suspend fun deletePlaylist(playlistId: Long) {
        withContext(Dispatchers.IO) {
            database.withWriteTransaction {
                playlistDao.deleteEntries(playlistId)
                playlistDao.deletePlaylist(playlistId)
            }
        }
    }

    override suspend fun addTracksToPlaylist(playlistId: Long, tracks: List<TrackSummary>) {
        if (tracks.isEmpty()) return
        withContext(Dispatchers.IO) {
            database.withWriteTransaction {
                val playlist = playlistDao.getPlaylist(playlistId)
                    ?: return@withWriteTransaction
                var position = playlistDao.maxPosition(playlistId) + 1
                val entries = tracks.map { track ->
                    PlaylistTrackEntity(
                        playlistId = playlistId,
                        position = position++,
                        trackFingerprint = track.trackFingerprint,
                        semanticKey = track.semanticKey,
                        titleSnapshot = track.title,
                        artistSnapshot = track.artists.joinToString(" / ")
                    )
                }
                playlistDao.insertEntries(entries)
                playlistDao.updatePlaylist(
                    playlist.copy(updatedAtMs = System.currentTimeMillis())
                )
            }
        }
    }

    override suspend fun removeTrackFromPlaylist(playlistId: Long, position: Int) {
        withContext(Dispatchers.IO) {
            database.withWriteTransaction {
                val playlist = playlistDao.getPlaylist(playlistId)
                    ?: return@withWriteTransaction
                val entries = playlistDao.getEntries(playlistId)
                val remaining = entries.filter { it.position != position }
                if (remaining.size == entries.size) return@withWriteTransaction
                val renumbered = remaining.mapIndexed { index, entry ->
                    entry.copy(position = index)
                }
                playlistDao.deleteEntries(playlistId)
                playlistDao.insertEntries(renumbered)
                playlistDao.updatePlaylist(
                    playlist.copy(updatedAtMs = System.currentTimeMillis())
                )
            }
        }
    }

    override suspend fun reorderPlaylist(playlistId: Long, fromPos: Int, toPos: Int) {
        withContext(Dispatchers.IO) {
            database.withWriteTransaction {
                val playlist = playlistDao.getPlaylist(playlistId)
                    ?: return@withWriteTransaction
                val entries = playlistDao.getEntries(playlistId).toMutableList()
                val fromIndex = entries.indexOfFirst { it.position == fromPos }
                val toIndex = entries.indexOfFirst { it.position == toPos }
                if (fromIndex < 0 || toIndex < 0 || fromIndex == toIndex) {
                    return@withWriteTransaction
                }
                val moved = entries.removeAt(fromIndex)
                entries.add(toIndex, moved)
                val renumbered = entries.mapIndexed { index, entry ->
                    entry.copy(position = index)
                }
                playlistDao.deleteEntries(playlistId)
                playlistDao.insertEntries(renumbered)
                playlistDao.updatePlaylist(
                    playlist.copy(updatedAtMs = System.currentTimeMillis())
                )
            }
        }
    }

    override fun observeScanProgress(): Flow<ScanProgress> = scanner.progress

    override suspend fun triggerIncrementalScan(forceFull: Boolean) {
        scanner.scan(forceFull = forceFull)
    }

    private fun readExternalLyricsBytes(uriString: String): ByteArray? = try {
        val uri = Uri.parse(uriString)
        context.contentResolver.openInputStream(uri)?.use { input ->
            input.readBytes()
        }
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun folderDisplayName(relativePath: String): String {
        val trimmed = relativePath.trim('/')
        return if (trimmed.isEmpty()) "/" else trimmed.substringAfterLast('/')
    }

    private fun List<TrackSummaryProjection>.toSortedSummaries(
        pinyinFallbackForHan: Boolean
    ): List<TrackSummary> = map { projection ->
        val summary = projection.toSummary()
        if (pinyinFallbackForHan) {
            summary.copy(
                sortKey = SortKeyGenerator.effectiveSortKey(
                    trackSortKey = summary.sortKey,
                    title = summary.title,
                    pinyinFallback = pinyinFallbackForHan
                )
            )
        } else {
            summary
        }
    }.sortedWith { left, right -> SortKeyGenerator.compareTracks(left, right) }

    private class ArtistAccumulator {
        var trackCount: Int = 0
        val albumKeys = LinkedHashSet<String>()
        var artworkUri: String? = null
        var fallbackArtworkUri: String? = null
        var explicitSortKey: String? = null

        fun add(track: TrackSummaryProjection, artistName: String) {
            trackCount++
            albumKeys.add(track.albumKey)
            if (explicitSortKey == null &&
                track.artistSortKey != null &&
                track.artists.firstOrNull() == artistName
            ) {
                explicitSortKey = track.artistSortKey
            }
            if (artworkUri == null && track.hasArtwork) artworkUri = track.contentUri
            if (fallbackArtworkUri == null) fallbackArtworkUri = track.contentUri
        }
    }

    companion object {
        private const val CACHE_TTL_MS = 5_000L
    }
}

internal fun TrackSummary.matchesSearchQuery(query: String): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return false
    return title.contains(needle, ignoreCase = true) ||
        albumName.contains(needle, ignoreCase = true) ||
        fileName.contains(needle, ignoreCase = true) ||
        artists.any { it.contains(needle, ignoreCase = true) } ||
        albumArtists.any { it.contains(needle, ignoreCase = true) }
}
