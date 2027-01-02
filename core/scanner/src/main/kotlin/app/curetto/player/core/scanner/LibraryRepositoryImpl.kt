package app.curetto.player.core.scanner

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import androidx.room3.withWriteTransaction
import app.curetto.player.core.database.CurettoDatabase
import app.curetto.player.core.database.ParsedTrackSearchQuery
import app.curetto.player.core.database.dao.PlaylistDao
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.dao.TrackExternalLyricsDao
import app.curetto.player.core.database.dao.TrackLyricsPreferenceDao
import app.curetto.player.core.database.dao.TrackLyricsSourceRow
import app.curetto.player.core.database.entity.PlaylistEntity
import app.curetto.player.core.database.entity.PlaylistTrackEntity
import app.curetto.player.core.database.entity.TrackExternalLyricsEntity
import app.curetto.player.core.database.model.TrackSummaryProjection
import app.curetto.player.core.database.parseTrackSearchQuery
import app.curetto.player.core.database.toDetail
import app.curetto.player.core.database.toDomain
import app.curetto.player.core.database.toPagedTrackItem
import app.curetto.player.core.database.toSummary
import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.AlbumSummary
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtistSummary
import app.curetto.player.core.model.FolderSummary
import app.curetto.player.core.model.GenreSummary
import app.curetto.player.core.model.LibraryRepository
import app.curetto.player.core.model.LrcLine
import app.curetto.player.core.model.LyricsFileFormat
import app.curetto.player.core.model.PagedTrackItem
import app.curetto.player.core.model.PlaylistEntry
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.core.model.PreferencesRepository
import app.curetto.player.core.model.ScanProgress
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackDetail
import app.curetto.player.core.model.TrackLocateResult
import app.curetto.player.core.model.TrackLyricsPreference
import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.TrackSummary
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
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withContext

@Singleton
class LibraryRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: CurettoDatabase,
    private val trackDao: TrackDao,
    private val trackExternalLyricsDao: TrackExternalLyricsDao,
    private val trackLyricsPreferenceDao: TrackLyricsPreferenceDao,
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

    private val trackSortPreference: Flow<SortPreference<TrackSortField>> =
        preferencesRepository.observePreferences()
            .map { preferences ->
                SortPreference(
                    preferences.trackSortField,
                    preferences.trackSortDirection
                )
            }
            .distinctUntilChanged()

    private val albumSortPreference: Flow<SortPreference<AlbumSortField>> =
        preferencesRepository.observePreferences()
            .map { preferences ->
                SortPreference(
                    preferences.albumSortField,
                    preferences.albumSortDirection
                )
            }
            .distinctUntilChanged()

    private val artistSortPreference: Flow<SortPreference<ArtistSortField>> =
        preferencesRepository.observePreferences()
            .map { preferences ->
                SortPreference(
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

    private val allTrackIndex: SharedFlow<TrackIndex> = allTrackProjections
        .map { projections -> TrackIndex(projections) }
        .shareIn(
            scope = computationScope,
            started = SharingStarted.WhileSubscribed(CACHE_TTL_MS),
            replay = 1
        )

    override fun observeVisibleTrackCount(): Flow<Int> = trackDao.observeVisibleTrackCount()

    override fun observeGenres(): Flow<List<GenreSummary>> =
        trackDao.observeVisibleGenres().map { rows ->
            val counts = LinkedHashMap<String, Pair<String, Int>>()
            for (row in rows) {
                val seenInTrack = HashSet<String>()
                for (rawGenre in row.genres) {
                    val trimmed = rawGenre.trim()
                    if (trimmed.isEmpty()) continue
                    val normalized = trimmed.lowercase(Locale.ROOT)
                    if (!seenInTrack.add(normalized)) continue
                    val existing = counts[normalized]
                    counts[normalized] = if (existing == null) {
                        trimmed to 1
                    } else {
                        existing.first to (existing.second + 1)
                    }
                }
            }
            counts.entries
                .sortedBy { it.key }
                .map { (_, pair) -> GenreSummary(name = pair.first, trackCount = pair.second) }
        }.flowOn(Dispatchers.Default)

    override suspend fun getGenreTracks(genreName: String): List<TrackSummary> {
        val target = genreName.trim().lowercase(Locale.ROOT)
        if (target.isEmpty()) return emptyList()
        val sort = trackSortPreference.first()
        return withContext(Dispatchers.Default) {
            trackDao.getVisibleTracksFiltered(
                query = ParsedTrackSearchQuery("", emptyList()),
                sortField = sort.field.name,
                ascending = sort.ascending
            ).filter { track ->
                track.genres.any { it.trim().lowercase(Locale.ROOT) == target }
            }.toSortedSummaries(sort)
        }
    }

    override fun observeVisibleTracksChanged(): Flow<Unit> =
        database.invalidationTracker.createFlow("tracks").map { }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observePagedVisibleTracks(query: String): Flow<PagingData<PagedTrackItem>> {
        val parsed = parseTrackSearchQuery(query)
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
                        query = parsed,
                        sortField = sort.field.name,
                        ascending = sort.ascending
                    )
                }
            ).flow.map { pagingData ->
                pagingData.map { row -> row.toPagedTrackItem() }
            }
        }.flowOn(Dispatchers.Default)
    }

    override suspend fun getPlayableVisibleTracks(query: String): List<TrackSummary> {
        val parsed = parseTrackSearchQuery(query)
        val sort = trackSortPreference.first()
        // The DAO call dispatches itself; the projection mapping below is CPU bound.
        return withContext(Dispatchers.Default) {
            trackDao.getVisibleTracksFiltered(
                query = parsed,
                sortField = sort.field.name,
                ascending = sort.ascending
            ).map { it.toSummary() }
        }
    }

    override suspend fun locateVisibleTrack(
        fileId: Long,
        trackFingerprint: String,
        query: String
    ): TrackLocateResult? {
        val parsed = parseTrackSearchQuery(query)
        val sort = trackSortPreference.first()
        return withContext(Dispatchers.Default) {
            val rows = trackDao.getVisibleSectionRows(
                query = parsed,
                sortField = sort.field.name,
                ascending = sort.ascending
            )
            var fingerprintMatch: TrackLocateResult? = null
            for (index in rows.indices) {
                val row = rows[index]
                if (row.fileId == fileId) {
                    return@withContext TrackLocateResult(
                        fileId = row.fileId,
                        itemIndex = index
                    )
                }
                if (fingerprintMatch == null &&
                    trackFingerprint.isNotEmpty() &&
                    row.trackFingerprint == trackFingerprint
                ) {
                    fingerprintMatch = TrackLocateResult(
                        fileId = row.fileId,
                        itemIndex = index
                    )
                }
            }
            fingerprintMatch
        }
    }

    override suspend fun getVisibleSectionStarts(query: String): Map<String, Int> {
        val sort = trackSortPreference.first()
        if (sort.field != TrackSortField.TITLE && sort.field != TrackSortField.ARTIST) {
            return emptyMap()
        }
        val parsed = parseTrackSearchQuery(query)
        return withContext(Dispatchers.Default) {
            val rows = trackDao.getVisibleSectionRows(
                query = parsed,
                sortField = sort.field.name,
                ascending = sort.ascending
            )
            val starts = LinkedHashMap<String, Int>()
            for (index in rows.indices) {
                val row = rows[index]
                val key = if (sort.field == TrackSortField.TITLE) {
                    row.titleSectionKey
                } else {
                    row.artistSectionKey
                }
                starts.putIfAbsent(key, index)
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
                sort.direction
            )
        }
    }.flowOn(Dispatchers.Default)

    override fun observeAlbumTracks(albumKey: String): Flow<List<TrackSummary>> =
        visibleTrackProjections.map { projections ->
            projections.filter { it.albumKey == albumKey }
                .map { it.toSummary() }
                .sortedWith { left, right -> compareAlbumTrackOrder(left, right) }
        }.flowOn(Dispatchers.Default)

    override fun observeArtists(): Flow<List<ArtistSummary>> =
        combine(visibleTrackProjections, artistSortPreference) { projections, sort ->
            buildArtistSummaries(projections) { track -> track.artists }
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
            buildArtistSummaries(projections) { track ->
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
        artistNames: (TrackSummaryProjection) -> List<String>
    ): List<ArtistSummary> {
        val accumulators = LinkedHashMap<String, ArtistAccumulator>()
        for (track in projections) {
            val seenInTrack = HashSet<String>()
            for (rawArtist in artistNames(track)) {
                val trimmed = rawArtist.trim()
                if (trimmed.isEmpty()) continue
                val normalized = trimmed.lowercase(Locale.ROOT)
                if (!seenInTrack.add(normalized)) continue
                accumulators.getOrPut(normalized) { ArtistAccumulator(displayName = trimmed) }
                    .add(track)
            }
        }
        return accumulators.values.map { accumulator ->
            val sortKey = accumulator.explicitSortKey
                ?: artistSortKey(accumulator.displayName)
            ArtistSummary(
                name = accumulator.displayName,
                sortKey = sortKey,
                trackCount = accumulator.trackCount,
                albumCount = accumulator.albumKeys.size,
                artworkUri = accumulator.artworkUri ?: accumulator.fallbackArtworkUri
            )
        }
    }

    private fun artistSortKey(name: String): String =
        SortKeyGenerator.localSortKey(name) ?: SortKeyGenerator.normalize(name)

    override fun observeArtistTracks(artistName: String): Flow<List<TrackSummary>> =
        observeArtistDetailTracks(artistName, albumArtistOnly = false)

    override fun observeArtistDetailTracks(
        artistName: String,
        albumArtistOnly: Boolean
    ): Flow<List<TrackSummary>> {
        val target = artistName.trim()
        return visibleTrackProjections.map { projections ->
            projections.filter { track ->
                val names = if (albumArtistOnly) track.albumArtists else track.artists
                names.any { it.trim().equals(target, ignoreCase = true) }
            }.map { it.toSummary() }
                .sortedWith { left, right -> SortKeyGenerator.compareTracks(left, right) }
        }.flowOn(Dispatchers.Default)
    }

    override fun observeFolders(): Flow<List<FolderSummary>> =
        visibleTrackProjections.map { projections ->
            projections.groupBy { it.relativePath }.map { (relativePath, tracks) ->
                FolderSummary(
                    relativePath = relativePath,
                    folderName = folderDisplayName(relativePath),
                    trackCount = tracks.size
                )
            }.sortedBy { it.relativePath.lowercase(Locale.ROOT) }
        }.flowOn(Dispatchers.Default)

    override fun observeFolderTracks(relativePath: String): Flow<List<TrackSummary>> =
        visibleTrackSummaries.map { tracks -> tracks.filter { it.relativePath == relativePath } }
            .flowOn(Dispatchers.Default)

    override fun observePlaylists(): Flow<List<PlaylistSummary>> = combine(
        playlistDao.observePlaylists(),
        playlistDao.observeAllEntries(),
        allTrackIndex,
        playlistSortPreference
    ) { playlists, entries, index, sort ->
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
        allTrackIndex
    ) { entries, index ->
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

    private fun effectiveAppLocale(): Locale {
        val locales = ContextCompat.getContextForLanguage(context).resources.configuration.locales
        return if (!locales.isEmpty && locales[0] != null) locales[0] else Locale.getDefault()
    }

    // The DAO call dispatches itself, but resolving lyrics reads an external file through the
    // content resolver, so these two stay on the IO dispatcher.
    override suspend fun getTrackDetail(fileId: Long): TrackDetail? = withContext(Dispatchers.IO) {
        trackDao.getEntity(fileId)?.toDetail()?.let { detail ->
            val externalRows = trackExternalLyricsDao.getByFileId(fileId)
            val candidates = externalRows.toCandidateInputs(detail.externalLrcUri)
            val preference = findEffectiveLyricsPreference(
                trackFingerprint = detail.summary.trackFingerprint,
                semanticKey = detail.summary.semanticKey
            )
            val resolved = LyricsResolver.resolveWithCandidates(
                externalFiles = candidates,
                embeddedLyrics = detail.embeddedLyrics,
                preference = preference,
                readExternalBytes = ::readExternalLyricsBytes,
                preferredLocale = effectiveAppLocale()
            )
            detail.copy(lyricsInfo = resolved.info)
        }
    }

    /**
     * Resolves active lyrics reactively across external files, user preferences, and embedded
     * lyrics (plain text is handled by [LrcParser] as untimed lines).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeTrackLyrics(fileId: Long): Flow<List<LrcLine>> =
        trackDao.observeLyricsSource(fileId)
            .distinctUntilChanged()
            .flatMapLatest { source ->
                if (source == null) {
                    flowOf(emptyList())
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
                        scanner.scanRevision
                    ) { externalRows, preference, _ ->
                        LyricsWatchState(source, externalRows, preference)
                    }.flatMapLatest { state ->
                        val fallbackUri = state.source.externalLrcUri
                        val uris = buildList {
                            for (row in state.externalRows) add(row.uri)
                            if (isEmpty() && !fallbackUri.isNullOrBlank()) {
                                add(fallbackUri)
                            }
                        }
                        observeExternalLyricsChanges(uris).map { state }
                    }.mapLatest { state ->
                        val candidates = state.externalRows.toCandidateInputs(
                            state.source.externalLrcUri
                        )
                        LyricsResolver.resolveWithCandidates(
                            externalFiles = candidates,
                            embeddedLyrics = state.source.embeddedLyrics,
                            preference = state.preference,
                            readExternalBytes = ::readExternalLyricsBytes,
                            preferredLocale = effectiveAppLocale()
                        ).lines
                    }
                }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    private suspend fun findEffectiveLyricsPreference(
        trackFingerprint: String,
        semanticKey: String
    ): TrackLyricsPreference? {
        val byFingerprint = trackLyricsPreferenceDao.findByFingerprint(trackFingerprint)
        if (byFingerprint != null) return byFingerprint.toDomain()
        val normalizedSemantic = semanticKey.trim()
        if (normalizedSemantic.isEmpty()) return null
        return trackLyricsPreferenceDao.findBySemanticKey(normalizedSemantic)?.toDomain()
    }

    private fun List<TrackExternalLyricsEntity>.toCandidateInputs(
        fallbackExternalUri: String?
    ): List<ExternalLyricsCandidateInput> {
        if (isNotEmpty()) {
            return map { row ->
                ExternalLyricsCandidateInput(
                    uri = row.uri,
                    displayName = row.displayName,
                    format = parseLyricsFileFormat(row.format)
                )
            }
        }
        val fallback = fallbackExternalUri?.trim()?.takeIf { it.isNotEmpty() }
            ?: return emptyList()
        val path = fallback.substringBefore('#').substringBefore('?')
        val ext = path.substringAfterLast('.', "")
        val format = LyricsFileFormat.fromExtension(ext) ?: LyricsFileFormat.LRC
        val displayName = path.substringAfterLast('/').ifBlank { "lyrics.${format.extension}" }
        return listOf(
            ExternalLyricsCandidateInput(
                uri = fallback,
                displayName = displayName,
                format = format
            )
        )
    }

    private fun observeExternalLyricsChanges(uriStrings: List<String>): Flow<Unit> {
        val distinctUris = uriStrings.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinctUris.isEmpty()) return flowOf(Unit)
        return callbackFlow {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    trySend(Unit)
                }
            }
            var registeredAny = false
            for (uriString in distinctUris) {
                val registered = try {
                    context.contentResolver.registerContentObserver(
                        uriString.toUri(),
                        false,
                        observer
                    )
                    true
                } catch (_: SecurityException) {
                    false
                } catch (_: IllegalArgumentException) {
                    false
                }
                if (registered) registeredAny = true
            }
            trySend(Unit)
            awaitClose {
                if (registeredAny) {
                    try {
                        context.contentResolver.unregisterContentObserver(observer)
                    } catch (_: IllegalArgumentException) {
                        // Observer may already be unregistered.
                    }
                }
            }
        }
    }

    override suspend fun createPlaylist(name: String): Long {
        val cleanedName = name.trim().ifEmpty {
            ContextCompat.getContextForLanguage(context)
                .getString(R.string.default_playlist_name)
        }
        val playlistUuid = UUID.randomUUID().toString()
        val insertedId = playlistDao.insertPlaylist(
            PlaylistEntity(
                playlistUuid = playlistUuid,
                name = cleanedName,
                updatedAtMs = System.currentTimeMillis()
            )
        )
        // The insert is IGNORE on the unique uuid, so a lost race returns -1 instead of an id.
        if (insertedId > 0L) return insertedId
        return playlistDao.findByUuid(playlistUuid)?.id ?: insertedId
    }

    override suspend fun renamePlaylist(playlistId: Long, newName: String) {
        val cleanedName = newName.trim()
        if (cleanedName.isEmpty()) return
        playlistDao.renamePlaylist(playlistId, cleanedName, System.currentTimeMillis())
    }

    override suspend fun deletePlaylist(playlistId: Long) {
        database.withWriteTransaction {
            playlistDao.deleteEntries(playlistId)
            playlistDao.deletePlaylist(playlistId)
        }
    }

    override suspend fun addTracksToPlaylist(playlistId: Long, tracks: List<TrackSummary>) {
        if (tracks.isEmpty()) return
        database.withWriteTransaction {
            val playlist = checkNotNull(playlistDao.getPlaylist(playlistId)) {
                "Playlist no longer exists"
            }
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

    override suspend fun removeTrackFromPlaylist(
        playlistId: Long,
        position: Int,
        expectedEntries: List<PlaylistEntry>
    ) {
        database.withWriteTransaction {
            val playlist = checkNotNull(playlistDao.getPlaylist(playlistId)) {
                "Playlist has changed"
            }
            val entries = playlistDao.getEntries(playlistId)
            check(entries.matchesPlaylist(expectedEntries)) { "Playlist has changed" }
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

    override suspend fun reorderPlaylist(
        playlistId: Long,
        fromPos: Int,
        toPos: Int,
        expectedEntries: List<PlaylistEntry>
    ) {
        database.withWriteTransaction {
            val playlist = checkNotNull(playlistDao.getPlaylist(playlistId)) {
                "Playlist has changed"
            }
            val entries = playlistDao.getEntries(playlistId).toMutableList()
            check(entries.matchesPlaylist(expectedEntries)) { "Playlist has changed" }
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

    override fun observeScanProgress(): Flow<ScanProgress> = scanner.progress

    override suspend fun triggerIncrementalScan(forceFull: Boolean) {
        scanner.scan(forceFull = forceFull)
    }

    override suspend fun clearTracksForEmptyWhitelist(): Boolean =
        scanner.clearTracksForEmptyWhitelist()

    private fun readExternalLyricsBytes(uriString: String): ByteArray? = try {
        val uri = uriString.toUri()
        val maxBytes = maxOf(LrcParser.MAX_LRC_BYTES, TtmlParser.MAX_TTML_BYTES)
        context.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = ByteStreams.readUpTo(input, maxBytes + 1)
            bytes.takeIf { it.size <= maxBytes }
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
        sort: SortPreference<TrackSortField>
    ): List<TrackSummary> = map { it.toSummary() }
        .sortedWith { left, right ->
            LibrarySortComparators.compareTracks(
                left,
                right,
                sort.field,
                sort.direction
            )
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

    private class ArtistAccumulator(val displayName: String) {
        var trackCount: Int = 0
        val albumKeys = LinkedHashSet<String>()
        var artworkUri: String? = null
        var fallbackArtworkUri: String? = null
        var explicitSortKey: String? = null

        fun add(track: TrackSummaryProjection) {
            trackCount++
            albumKeys.add(track.albumKey)
            if (explicitSortKey == null &&
                track.artistSortKey != null &&
                track.artists.firstOrNull()?.trim()?.equals(displayName, ignoreCase = true) == true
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

private data class SortPreference<T>(val field: T, val direction: SortDirection) {
    val ascending: Boolean
        get() = direction == SortDirection.ASCENDING
}

private data class PlaylistSortPreference(
    val field: PlaylistSortField,
    val direction: SortDirection
)

private data class LyricsWatchState(
    val source: TrackLyricsSourceRow,
    val externalRows: List<TrackExternalLyricsEntity>,
    val preference: TrackLyricsPreference?
)

internal fun List<PlaylistTrackEntity>.matchesPlaylist(expected: List<PlaylistEntry>): Boolean =
    size == expected.size && indices.all { index ->
        val row = this[index]
        val entry = expected[index]
        row.position == entry.position &&
            row.trackFingerprint == entry.trackFingerprint &&
            row.semanticKey == entry.semanticKey &&
            row.titleSnapshot == entry.titleSnapshot &&
            row.artistSnapshot == entry.artistSnapshot
    }
