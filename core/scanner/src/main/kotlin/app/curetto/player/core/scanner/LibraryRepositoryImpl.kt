package app.curetto.player.core.scanner

import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import androidx.room3.withWriteTransaction
import app.curetto.player.core.database.CurettoDatabase
import app.curetto.player.core.database.dao.PlaylistDao
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.entity.PlaylistEntity
import app.curetto.player.core.database.entity.PlaylistTrackEntity
import app.curetto.player.core.database.model.TrackSummaryProjection
import app.curetto.player.core.database.toDetail
import app.curetto.player.core.database.toSummary
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.AlbumSummary
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtistSummary
import app.curetto.player.core.model.FolderSummary
import app.curetto.player.core.model.GenreSummary
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.PlaylistEntry
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.ScanProgress
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.TrackLocateResult
import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.core.model.songsSectionKeyFor
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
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

    private val trackSortPreference: Flow<PinyinSortPreference<TrackSortField>> =
        preferencesRepository.observePreferences()
            .map { preferences ->
                PinyinSortPreference(
                    preferences.pinyinFallbackForHan,
                    preferences.trackSortField,
                    preferences.trackSortDirection
                )
            }
            .distinctUntilChanged()

    private val albumSortPreference: Flow<PinyinSortPreference<AlbumSortField>> =
        preferencesRepository.observePreferences()
            .map { preferences ->
                PinyinSortPreference(
                    preferences.pinyinFallbackForHan,
                    preferences.albumSortField,
                    preferences.albumSortDirection
                )
            }
            .distinctUntilChanged()

    private val artistSortPreference: Flow<PinyinSortPreference<ArtistSortField>> =
        preferencesRepository.observePreferences()
            .map { preferences ->
                PinyinSortPreference(
                    preferences.pinyinFallbackForHan,
                    preferences.artistSortField,
                    preferences.artistSortDirection
                )
            }
            .distinctUntilChanged()

    private val playlistSortPreference: Flow<PlaylistSortPreference> =
        preferencesRepository.observePreferences()
            .map { preferences ->
                PlaylistSortPreference(
                    preferences.playlistSortField,
                    preferences.playlistSortDirection
                )
            }
            .distinctUntilChanged()

    private val visibleTrackSummaries: SharedFlow<List<TrackSummary>> =
        combine(visibleTrackProjections, trackSortPreference) { projections, sort ->
            projections.toSortedSummaries(sort)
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

    override fun observeVisibleTrackCount(): Flow<Int> = trackDao.observeVisibleTrackCount()

    override fun observeGenres(): Flow<List<GenreSummary>> =
        trackDao.observeVisibleGenres().map { rows ->
            val counts = LinkedHashMap<String, Int>()
            for (row in rows) {
                row.genres.asSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .forEach { genre -> counts[genre] = (counts[genre] ?: 0) + 1 }
            }
            counts.entries
                .sortedBy { it.key.lowercase(Locale.ROOT) }
                .map { (name, trackCount) -> GenreSummary(name = name, trackCount = trackCount) }
        }.flowOn(Dispatchers.Default)

    override fun observeVisibleTracksChanged(): Flow<Unit> =
        database.invalidationTracker.createFlow("tracks").map { }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observePagedVisibleTracks(query: String): Flow<PagingData<TrackSummary>> {
        val escapedQuery = escapeLikeQuery(query.trim())
        return trackSortPreference.flatMapLatest { sort ->
            Pager(
                config = PagingConfig(
                    pageSize = PAGE_SIZE,
                    prefetchDistance = PREFETCH_DISTANCE,
                    initialLoadSize = INITIAL_LOAD_SIZE,
                    enablePlaceholders = true
                ),
                pagingSourceFactory = {
                    trackDao.pagingVisibleTracks(
                        escapedQuery = escapedQuery,
                        sortField = sort.field.name,
                        ascending = sort.ascending
                    )
                }
            ).flow.map { pagingData ->
                pagingData.map { projection -> projection.toSummary() }
            }
        }.flowOn(Dispatchers.Default)
    }

    override suspend fun getPlayableVisibleTracks(query: String): List<TrackSummary> {
        val escapedQuery = escapeLikeQuery(query.trim())
        val sort = trackSortPreference.first()
        return withContext(Dispatchers.IO) {
            trackDao.getVisibleTracksFiltered(
                escapedQuery = escapedQuery,
                sortField = sort.field.name,
                ascending = sort.ascending
            ).toSummaries(sort.pinyinFallbackForHan)
        }
    }

    override suspend fun locateVisibleTrack(
        fileId: Long,
        trackFingerprint: String,
        sortField: TrackSortField,
        query: String
    ): TrackLocateResult? {
        val escapedQuery = escapeLikeQuery(query.trim())
        val sort = trackSortPreference.first()
        return withContext(Dispatchers.IO) {
            val rows = trackDao.getVisibleSectionRows(
                escapedQuery = escapedQuery,
                sortField = sortField.name,
                ascending = sort.ascending
            )
            val isLinear = sortField == TrackSortField.DATE_ADDED ||
                sortField == TrackSortField.DURATION
            var previousKey: String? = null
            var itemIndex = 0
            var fingerprintMatch: TrackLocateResult? = null
            for (row in rows) {
                if (!isLinear) {
                    val key = songsSectionKeyFor(
                        sortField = sortField,
                        sortKey = row.sortKey,
                        artistSortKey = row.artistSortKey,
                        artists = row.artists,
                        albumName = row.albumName
                    )
                    if (key != previousKey) {
                        itemIndex++
                        previousKey = key
                    }
                }
                if (row.fileId == fileId) {
                    return@withContext TrackLocateResult(
                        fileId = row.fileId,
                        itemIndex = itemIndex
                    )
                }
                if (fingerprintMatch == null &&
                    trackFingerprint.isNotEmpty() &&
                    row.trackFingerprint == trackFingerprint
                ) {
                    fingerprintMatch = TrackLocateResult(
                        fileId = row.fileId,
                        itemIndex = itemIndex
                    )
                }
                itemIndex++
            }
            fingerprintMatch
        }
    }

    override suspend fun getVisibleSectionStarts(query: String): Map<String, Int> {
        val sort = trackSortPreference.first()
        if (sort.field != TrackSortField.TITLE && sort.field != TrackSortField.ARTIST) {
            return emptyMap()
        }
        val escapedQuery = escapeLikeQuery(query.trim())
        return withContext(Dispatchers.IO) {
            val rows = trackDao.getVisibleSectionRows(
                escapedQuery = escapedQuery,
                sortField = sort.field.name,
                ascending = sort.ascending
            )
            val starts = LinkedHashMap<String, Int>()
            var previousKey: String? = null
            var trackOffset = 0
            var headerCount = 0
            for (row in rows) {
                val key = songsSectionKeyFor(
                    sortField = sort.field,
                    sortKey = row.sortKey,
                    artistSortKey = row.artistSortKey,
                    artists = row.artists,
                    albumName = row.albumName
                )
                if (key != previousKey) {
                    starts.putIfAbsent(key, trackOffset + headerCount)
                    headerCount++
                    previousKey = key
                }
                trackOffset++
            }
            starts
        }
    }

    override fun observeAlbums(): Flow<List<AlbumSummary>> = combine(
        visibleTrackProjections,
        albumSortPreference
    ) { projections, sort ->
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
        }.sortedWith { left, right ->
            LibrarySortComparators.compareAlbums(
                left,
                right,
                sort.field,
                sort.direction,
                sort.pinyinFallbackForHan
            )
        }
    }.flowOn(Dispatchers.Default)

    override fun observeAlbumTracks(albumKey: String): Flow<List<TrackSummary>> =
        combine(visibleTrackProjections, pinyinFallbackForHan) { projections, pinyinFallback ->
            projections.filter { it.albumKey == albumKey }
                .toSummaries(pinyinFallback)
                .sortedWith { left, right -> compareAlbumTrackOrder(left, right) }
        }.flowOn(Dispatchers.Default)

    override fun observeArtists(): Flow<List<ArtistSummary>> =
        combine(visibleTrackProjections, artistSortPreference) { projections, sort ->
            buildArtistSummaries(projections, sort.pinyinFallbackForHan) { track -> track.artists }
                .sortedWith { left, right ->
                    LibrarySortComparators.compareArtists(
                        left,
                        right,
                        sort.field,
                        sort.direction
                    )
                }
        }.flowOn(Dispatchers.Default)

    override fun observeAlbumArtists(): Flow<List<ArtistSummary>> =
        combine(visibleTrackProjections, artistSortPreference) { projections, sort ->
            buildArtistSummaries(projections, sort.pinyinFallbackForHan) { track ->
                track.albumArtists
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
            }.sortedWith { left, right ->
                LibrarySortComparators.compareArtists(
                    left,
                    right,
                    sort.field,
                    sort.direction
                )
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
            projections.filter { artistName in it.artists }
                .toSummaries(pinyinFallback)
                .sortedWith { left, right -> SortKeyGenerator.compareTracks(left, right) }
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
        visibleTrackSummaries.map { tracks -> tracks.filter { it.relativePath == relativePath } }
            .flowOn(Dispatchers.Default)

    override fun observePlaylists(): Flow<List<PlaylistSummary>> = combine(
        playlistDao.observePlaylists(),
        playlistDao.observeAllEntries(),
        allTrackProjections,
        playlistSortPreference
    ) { playlists, entries, tracks, sort ->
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
        }.sortedWith { left, right ->
            LibrarySortComparators.comparePlaylists(left, right, sort.field, sort.direction)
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
        trackDao.getEntity(fileId)?.toDetail()?.let { detail ->
            val resolved = LyricsResolver.resolve(
                externalLrcUri = detail.externalLrcUri,
                embeddedLyrics = detail.embeddedLyrics,
                readExternalBytes = ::readExternalLyricsBytes
            )
            detail.copy(lyricsInfo = resolved.info)
        }
    }

    /**
     * Prefers a readable external `.lrc` file (usually time-synced) and falls back to embedded
     * lyrics (plain text is handled by [LrcParser] as untimed lines).
     */
    override suspend fun getTrackLyrics(fileId: Long): List<LrcLine> = withContext(Dispatchers.IO) {
        val entity = trackDao.getEntity(fileId) ?: return@withContext emptyList()
        LyricsResolver.resolve(
            externalLrcUri = entity.externalLrcUri,
            embeddedLyrics = entity.embeddedLyrics,
            readExternalBytes = ::readExternalLyricsBytes
        ).lines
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

    private fun List<TrackSummaryProjection>.toSummaries(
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
    }

    private fun List<TrackSummaryProjection>.toSortedSummaries(
        sort: PinyinSortPreference<TrackSortField>
    ): List<TrackSummary> = toSummaries(sort.pinyinFallbackForHan)
        .sortedWith { left, right ->
            LibrarySortComparators.compareTracks(
                left,
                right,
                sort.field,
                sort.direction,
                sort.pinyinFallbackForHan
            )
        }

    private fun escapeLikeQuery(query: String): String = buildString(query.length) {
        for (char in query) {
            when (char) {
                '\\', '%', '_' -> {
                    append('\\')
                    append(char)
                }
                else -> append(char)
            }
        }
    }

    private fun compareAlbumTrackOrder(left: TrackSummary, right: TrackSummary): Int {
        val byDisc = (left.discNumber ?: Int.MAX_VALUE)
            .compareTo(right.discNumber ?: Int.MAX_VALUE)
        if (byDisc != 0) return byDisc
        val byTrack = (left.trackNumber ?: Int.MAX_VALUE)
            .compareTo(right.trackNumber ?: Int.MAX_VALUE)
        if (byTrack != 0) return byTrack
        return SortKeyGenerator.compareTracks(left, right)
    }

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
        private const val PAGE_SIZE = 60
        private const val PREFETCH_DISTANCE = 30
        private const val INITIAL_LOAD_SIZE = 120
    }
}

private data class PinyinSortPreference<T>(
    val pinyinFallbackForHan: Boolean,
    val field: T,
    val direction: SortDirection
) {
    val ascending: Int
        get() = if (direction == SortDirection.ASCENDING) 1 else 0
}

private data class PlaylistSortPreference(
    val field: PlaylistSortField,
    val direction: SortDirection
)

internal fun TrackSummary.matchesSearchQuery(query: String): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return false
    return title.contains(needle, ignoreCase = true) ||
        albumName.contains(needle, ignoreCase = true) ||
        fileName.contains(needle, ignoreCase = true) ||
        artists.any { it.contains(needle, ignoreCase = true) } ||
        albumArtists.any { it.contains(needle, ignoreCase = true) }
}
