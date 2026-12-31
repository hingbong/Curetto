package app.curetto.player.core.stats

import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.RankedAlbumStat
import app.curetto.player.core.model.RankedArtistStat
import app.curetto.player.core.model.RankedTrackStat
import app.curetto.player.core.model.RecapReport
import app.curetto.player.core.model.SemanticKeys
import app.curetto.player.core.model.StatsPeriod
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.core.model.UNKNOWN_ARTIST
import java.text.Normalizer
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest

/**
 * Pure aggregation of play events into a [RecapReport].
 *
 * Only events flagged as valid plays contribute to any metric: totals, distinct tracks,
 * rankings, the Hi-Res ratio and peak listening hour. Events with `isValidPlay == false` are
 * counted nowhere in the report.
 *
 * Artist rankings credit each valid play once to the lead (first) credited artist. Splitting
 * a multi-artist credit across every name would let a single group or duet play count for the
 * group and each of its members at once, crowding the ranking with the same songs.
 *
 * Folder names can differ by case or character width on the same device.
 */
object StatsCalculator {
    const val NO_PEAK_HOUR_LABEL: String = "—"

    private const val TOP_TRACKS_LIMIT = 10
    private const val TOP_ARTISTS_LIMIT = 10
    private const val TOP_ALBUMS_LIMIT = 10
    private const val PEAK_WINDOW_HOURS = 3
    private const val HOURS_PER_DAY = 24
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val ALBUM_KEY_SEPARATOR_REGEX = Regex("\\s*::\\s*")

    private val trackPreferenceComparator: Comparator<TrackSummary> = compareBy(
        { it.isExcluded && !it.isForceIncluded },
        { !it.hasArtwork || it.contentUri.isBlank() },
        { it.fileId }
    )

    fun calculate(
        period: StatsPeriod,
        events: List<PlayEventRecord>,
        currentTracks: List<TrackSummary>,
        generatedAtMs: Long,
        topTracksLimit: Int = TOP_TRACKS_LIMIT,
        topArtistsLimit: Int = TOP_ARTISTS_LIMIT,
        topAlbumsLimit: Int = TOP_ALBUMS_LIMIT
    ): RecapReport = aggregate(
        period,
        events,
        LibraryIndex(currentTracks),
        generatedAtMs,
        topTracksLimit,
        topArtistsLimit,
        topAlbumsLimit
    )

    private class LibraryIndex(tracks: List<TrackSummary>) {
        val resolution = TrackResolution(tracks)
        val albumCounts = libraryAlbumTrackCounts(tracks)
        val folderAlbumKeys = buildSet {
            for (track in tracks) {
                if (isFolderAlbum(track)) add(track.albumKey)
            }
            for (track in tracks) {
                if (!isFolderAlbum(track)) remove(track.albumKey)
            }
        }
    }

    private fun aggregate(
        period: StatsPeriod,
        events: List<PlayEventRecord>,
        library: LibraryIndex,
        generatedAtMs: Long,
        topTracksLimit: Int = TOP_TRACKS_LIMIT,
        topArtistsLimit: Int = TOP_ARTISTS_LIMIT,
        topAlbumsLimit: Int = TOP_ALBUMS_LIMIT
    ): RecapReport {
        val resolution = library.resolution
        val libraryAlbumTrackCounts = library.albumCounts
        var totalValidPlays = 0
        var hiResPlayCount = 0
        var totalListenedMs = 0L
        var countedHourEvents = 0
        val hourBuckets = IntArray(HOURS_PER_DAY)
        val distinctTrackKeys = HashSet<String>()
        val trackAggregates = LinkedHashMap<String, TrackAggregate>()
        val artistAggregates = LinkedHashMap<String, ArtistAggregate>()
        val albumAggregates = LinkedHashMap<String, AlbumAggregate>()

        // Single pass: resolve each valid event once and update every metric and ranking.
        for (event in events) {
            if (!event.isValidPlay) continue
            totalValidPlays += 1
            if (event.isHiRes) hiResPlayCount += 1
            val listenedMs = event.listenedMs.coerceAtLeast(0L)
            totalListenedMs = saturatingAdd(totalListenedMs, listenedMs)
            val hour = event.hourOfDay
            if (hour in 0 until HOURS_PER_DAY) {
                hourBuckets[hour] += 1
                countedHourEvents += 1
            }

            val resolved = resolution.resolve(event)
            val artworkUri = artworkUriOf(resolved)
            val resolvedTrackKey = canonicalTrackKey(event, resolved)
            val uniqueTrackKey = resolvedTrackKey ?: anonymousTrackKey(event, totalValidPlays)
            distinctTrackKeys.add(uniqueTrackKey)

            updateTrackAggregate(trackAggregates, uniqueTrackKey, event, resolved, listenedMs)
            updateArtistAggregate(
                artistAggregates,
                event,
                resolved,
                artworkUri,
                listenedMs
            )
            updateAlbumAggregate(
                albumAggregates,
                event,
                resolved,
                artworkUri,
                uniqueTrackKey,
                listenedMs,
                library.folderAlbumKeys
            )
        }

        val hiResPlayRatio = if (totalValidPlays == 0) {
            0f
        } else {
            hiResPlayCount.toFloat() / totalValidPlays
        }
        return RecapReport(
            period = period,
            generatedAtMs = generatedAtMs,
            totalListenedMs = totalListenedMs,
            totalValidPlays = totalValidPlays,
            distinctTracksPlayed = distinctTrackKeys.size,
            hiResPlayRatio = hiResPlayRatio,
            peakHourRangeLabel = peakHourLabel(hourBuckets, countedHourEvents),
            topTracks = buildTopTracks(trackAggregates, topTracksLimit),
            topArtists = buildTopArtists(artistAggregates, topArtistsLimit),
            topAlbums = buildTopAlbums(albumAggregates, libraryAlbumTrackCounts, topAlbumsLimit)
        )
    }

    /**
     * Cold flow that recomputes the report whenever either query emits. [nowMs] supplies the
     * report timestamp and [zoneIdProvider] resolves the active timezone on each recomputation.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun observe(
        events: Flow<List<PlayEventRecord>>,
        currentTracks: Flow<List<TrackSummary>>,
        period: StatsPeriod,
        nowMs: () -> Long = { System.currentTimeMillis() },
        zoneIdProvider: () -> ZoneId
    ): Flow<RecapReport> = combine(
        events,
        currentTracks.map { LibraryIndex(it) }
    ) { rows, library -> rows to library }.transformLatest { (rows, library) ->
        while (true) {
            val now = nowMs()
            val zone = zoneIdProvider()
            val range = StatsPeriodRangeCalculator.rangeFor(period, now, zone)
            val scoped = when (period) {
                StatsPeriod.AllTime, is StatsPeriod.Custom -> rows
                else -> rows.filter { it.startedAtMs in range.startMs until range.endMs }
            }
            emit(aggregate(period, scoped, library, now))
            if (period != StatsPeriod.Last7Days) break
            val expiry = scoped.minOfOrNull { it.startedAtMs }?.let {
                StatsPeriodRangeCalculator.firstExpiredMs(it)
            }
            // A clock correction can put a recorded play in the future.
            val arrival = rows.asSequence().map { it.startedAtMs }.filter { it > now }.minOrNull()
            val next = listOfNotNull(expiry, arrival).minOrNull() ?: break
            val after = nowMs()
            if (next > after) delay((next - after).takeIf { it > 0L } ?: Long.MAX_VALUE)
        }
    }

    /** Overload keeping fixed-[ZoneId] injection convenient and unambiguous for callers/tests. */
    internal fun observe(
        events: Flow<List<PlayEventRecord>>,
        currentTracks: Flow<List<TrackSummary>>,
        period: StatsPeriod,
        nowMs: () -> Long = { System.currentTimeMillis() },
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Flow<RecapReport> = observe(
        events = events,
        currentTracks = currentTracks,
        period = period,
        nowMs = nowMs,
        zoneIdProvider = { zoneId }
    )

    private fun canonicalTrackKey(event: PlayEventRecord, resolved: TrackSummary?): String? =
        resolved?.trackFingerprint?.takeIf { it.isNotBlank() }
            ?: event.trackFingerprint.takeIf { it.isNotBlank() }
            ?: event.semanticKey.takeIf { it.isNotBlank() }

    private fun anonymousTrackKey(event: PlayEventRecord, sequence: Int): String =
        if (event.eventUuid.isNotBlank()) "\u0000${event.eventUuid}" else "\u0000#$sequence"

    private fun isFolderAlbum(track: TrackSummary): Boolean =
        track.albumKey.substringAfter("::", "").isNotEmpty() &&
            track.albumArtists.none { it.isNotBlank() }

    private fun normalizeAlbumKey(rawKey: String): String =
        Normalizer.normalize(rawKey.trim(), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(WHITESPACE_REGEX, " ")
            .replace(ALBUM_KEY_SEPARATOR_REGEX, "::")
            .trim()

    private fun artistNames(artists: List<String>): List<String> = artists.map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .ifEmpty { listOf(UNKNOWN_ARTIST) }

    private fun artistDisplay(artists: List<String>): String =
        artistNames(artists).joinToString(", ")

    private fun artworkUriOf(track: TrackSummary?): String? =
        track?.takeIf { it.hasArtwork && it.contentUri.isNotBlank() }?.contentUri

    private fun saturatingAdd(a: Long, b: Long): Long {
        val sum = a + b
        return if (b > 0L && sum < a) Long.MAX_VALUE else sum
    }

    private fun updateTrackAggregate(
        aggregates: MutableMap<String, TrackAggregate>,
        key: String,
        event: PlayEventRecord,
        resolved: TrackSummary?,
        listenedMs: Long
    ) {
        val existing = aggregates[key]
        if (existing == null) {
            aggregates[key] = TrackAggregate(
                latestEvent = event,
                latestResolvedTrack = resolved,
                validPlayCount = 1,
                totalListenedMs = listenedMs
            )
        } else {
            existing.validPlayCount += 1
            existing.totalListenedMs = saturatingAdd(existing.totalListenedMs, listenedMs)
            if (event.startedAtMs >= existing.latestEvent.startedAtMs) {
                existing.latestEvent = event
                existing.latestResolvedTrack = resolved
            }
        }
    }

    private fun updateArtistAggregate(
        aggregates: MutableMap<String, ArtistAggregate>,
        event: PlayEventRecord,
        resolved: TrackSummary?,
        artworkUri: String?,
        listenedMs: Long
    ) {
        val resolvedArtists = resolved?.artists?.takeIf { list ->
            list.firstOrNull { it.isNotBlank() } != null
        }
        val effectiveArtists = resolvedArtists ?: event.artistsSnapshot
        val artist = artistNames(effectiveArtists).first()
        val aggregate = aggregates.getOrPut(artist) { ArtistAggregate(latestEvent = event) }
        aggregate.validPlayCount += 1
        aggregate.totalListenedMs = saturatingAdd(aggregate.totalListenedMs, listenedMs)
        if (event.startedAtMs >= aggregate.latestEvent.startedAtMs) {
            aggregate.latestEvent = event
        }
        if (artworkUri != null &&
            (!aggregate.hasArtwork || event.startedAtMs >= aggregate.latestArtworkAtMs)
        ) {
            aggregate.hasArtwork = true
            aggregate.latestArtworkAtMs = event.startedAtMs
            aggregate.latestArtworkUri = artworkUri
        }
    }

    private fun updateAlbumAggregate(
        aggregates: MutableMap<String, AlbumAggregate>,
        event: PlayEventRecord,
        resolved: TrackSummary?,
        artworkUri: String?,
        trackKey: String,
        listenedMs: Long,
        folderAlbumKeys: Set<String>
    ) {
        val liveAlbumTrack = resolved?.takeIf { it.albumKey.isNotBlank() }
        val rawAlbumKey = liveAlbumTrack?.albumKey
            ?: event.albumKeySnapshot.takeIf { it.isNotBlank() }
            ?: return
        val isFolder = if (liveAlbumTrack != null) {
            isFolderAlbum(liveAlbumTrack)
        } else {
            rawAlbumKey in folderAlbumKeys
        }
        val normalizedKey = if (isFolder) rawAlbumKey else normalizeAlbumKey(rawAlbumKey)
        val aggregate = aggregates.getOrPut(normalizedKey) {
            AlbumAggregate(latestEvent = event, displayAlbumKey = rawAlbumKey)
        }
        aggregate.validPlayCount += 1
        aggregate.totalListenedMs = saturatingAdd(aggregate.totalListenedMs, listenedMs)
        aggregate.trackKeys.add(trackKey)
        if (event.startedAtMs >= aggregate.latestEvent.startedAtMs) {
            aggregate.latestEvent = event
            if (!aggregate.hasResolved) {
                aggregate.displayAlbumKey = rawAlbumKey
            }
        }
        if (resolved != null &&
            (!aggregate.hasResolved || event.startedAtMs >= aggregate.latestResolvedAtMs)
        ) {
            aggregate.hasResolved = true
            aggregate.latestResolvedAtMs = event.startedAtMs
            aggregate.latestResolvedTrack = resolved
            aggregate.displayAlbumKey = resolved.albumKey.ifBlank { rawAlbumKey }
        }
        if (artworkUri != null &&
            (!aggregate.hasArtwork || event.startedAtMs >= aggregate.latestArtworkAtMs)
        ) {
            aggregate.hasArtwork = true
            aggregate.latestArtworkAtMs = event.startedAtMs
            aggregate.latestArtworkUri = artworkUri
        }
    }

    private fun buildTopTracks(
        aggregates: Map<String, TrackAggregate>,
        limit: Int
    ): List<RankedTrackStat> = aggregates.values
        .map { aggregate ->
            val latest = aggregate.latestEvent
            val resolved = aggregate.latestResolvedTrack
            RankedTrackStat(
                trackFingerprint = latest.trackFingerprint,
                semanticKey = latest.semanticKey,
                title = resolved?.title ?: latest.titleSnapshot,
                artistDisplay = artistDisplay(resolved?.artists ?: latest.artistsSnapshot),
                albumName = resolved?.albumName ?: latest.albumNameSnapshot,
                validPlayCount = aggregate.validPlayCount,
                totalListenedMs = aggregate.totalListenedMs,
                resolvedTrack = resolved
            )
        }
        .sortedWith(
            compareByDescending<RankedTrackStat> { it.validPlayCount }
                .thenByDescending { it.totalListenedMs }
                .thenBy { it.title }
                .thenBy { it.trackFingerprint }
                .thenBy { it.semanticKey }
        )
        .take(limit.coerceAtLeast(0))

    private fun buildTopArtists(
        aggregates: Map<String, ArtistAggregate>,
        limit: Int
    ): List<RankedArtistStat> = aggregates.map { (artistName, aggregate) ->
        RankedArtistStat(
            artistName = artistName,
            validPlayCount = aggregate.validPlayCount,
            totalListenedMs = aggregate.totalListenedMs,
            artworkUri = aggregate.latestArtworkUri
        )
    }.sortedWith(
        compareByDescending<RankedArtistStat> { it.validPlayCount }
            .thenByDescending { it.totalListenedMs }
            .thenBy { it.artistName }
    ).take(limit.coerceAtLeast(0))

    private fun buildTopAlbums(
        aggregates: Map<String, AlbumAggregate>,
        libraryAlbumTrackCounts: Map<String, Int>,
        limit: Int
    ): List<RankedAlbumStat> = aggregates.mapNotNull { (normalizedKey, aggregate) ->
        val distinctTracksPlayed = aggregate.trackKeys.size
        val libraryTrackCount = libraryAlbumTrackCounts[normalizedKey] ?: 0
        val singleTrackAlbumExempt = libraryTrackCount == 1
        if (distinctTracksPlayed < 2 && !singleTrackAlbumExempt) {
            return@mapNotNull null
        }
        val latest = aggregate.latestEvent
        val resolved = aggregate.latestResolvedTrack
        val albumArtists = if (resolved != null) {
            resolved.albumArtists.ifEmpty { resolved.artists }
        } else {
            latest.artistsSnapshot
        }
        RankedAlbumStat(
            albumKey = aggregate.displayAlbumKey,
            albumName = resolved?.albumName?.takeIf { it.isNotBlank() } ?: latest.albumNameSnapshot,
            artistDisplay = artistDisplay(albumArtists),
            distinctTracksPlayed = distinctTracksPlayed,
            validPlayCount = aggregate.validPlayCount,
            totalListenedMs = aggregate.totalListenedMs,
            artworkUri = aggregate.latestArtworkUri
        )
    }.sortedWith(
        compareByDescending<RankedAlbumStat> { it.totalListenedMs }
            .thenByDescending { it.validPlayCount }
            .thenBy { it.albumName }
            .thenBy { it.albumKey }
    ).take(limit.coerceAtLeast(0))

    private fun peakHourLabel(buckets: IntArray, countedEvents: Int): String {
        if (countedEvents == 0) return NO_PEAK_HOUR_LABEL
        var bestStartHour = 0
        var bestCount = 0
        for (startHour in 0 until HOURS_PER_DAY) {
            var windowCount = 0
            for (offset in 0 until PEAK_WINDOW_HOURS) {
                windowCount += buckets[(startHour + offset) % HOURS_PER_DAY]
            }
            if (windowCount > bestCount) {
                bestCount = windowCount
                bestStartHour = startHour
            }
        }
        val endHour = (bestStartHour + PEAK_WINDOW_HOURS) % HOURS_PER_DAY
        return String.format(Locale.ROOT, "%02d:00 - %02d:00", bestStartHour, endHour)
    }

    /**
     * Album grouping of the visible library: an album is exempt from the "at least two distinct
     * tracks played" rule only when the library holds exactly one visible track for it.
     */
    private fun libraryAlbumTrackCounts(tracks: List<TrackSummary>): Map<String, Int> {
        val counts = HashMap<String, Int>()
        for (track in tracks) {
            if (track.isExcluded && !track.isForceIncluded) continue
            val rawKey = track.albumKey
            if (rawKey.isBlank()) continue
            val key = if (isFolderAlbum(track)) rawKey else normalizeAlbumKey(rawKey)
            counts[key] = (counts[key] ?: 0) + 1
        }
        return counts
    }

    private class TrackResolution(tracks: List<TrackSummary>) {
        private val byFingerprint: Map<String, TrackSummary>
        private val bySemanticKey: Map<String, List<TrackSummary>>
        private val bySemanticBase: Map<String, List<TrackSummary>>

        init {
            val fingerprints = HashMap<String, TrackSummary>()
            val semanticKeys = HashMap<String, MutableList<TrackSummary>>()
            val semanticBases = HashMap<String, MutableList<TrackSummary>>()
            tracks.forEach { track ->
                if (track.trackFingerprint.isNotEmpty()) {
                    val existing = fingerprints[track.trackFingerprint]
                    if (existing == null ||
                        trackPreferenceComparator.compare(track, existing) < 0
                    ) {
                        fingerprints[track.trackFingerprint] = track
                    }
                }
                if (track.semanticKey.isNotEmpty()) {
                    semanticKeys.getOrPut(track.semanticKey) { ArrayList() }.add(track)
                    SemanticKeys.baseKey(track.semanticKey)?.let { base ->
                        semanticBases.getOrPut(base) { ArrayList() }.add(track)
                    }
                }
            }
            byFingerprint = fingerprints
            bySemanticKey = semanticKeys
            bySemanticBase = semanticBases
        }

        fun resolve(event: PlayEventRecord): TrackSummary? {
            if (event.trackFingerprint.isNotEmpty()) {
                byFingerprint[event.trackFingerprint]?.let { return it }
            }
            if (event.semanticKey.isEmpty()) return null
            val expectedDurationMs = SemanticKeys.durationMs(event.semanticKey)
            val exact = bySemanticKey[event.semanticKey]
            if (!exact.isNullOrEmpty()) {
                if (expectedDurationMs == null) {
                    return exact.minWithOrNull(trackPreferenceComparator)
                }
                return exact.minWithOrNull(
                    compareBy<TrackSummary> { abs(it.durationMs - expectedDurationMs) }
                        .then(trackPreferenceComparator)
                )
            }
            val base = SemanticKeys.baseKey(event.semanticKey) ?: return null
            if (expectedDurationMs == null) return null
            return bySemanticBase[base].orEmpty()
                .filter {
                    abs(it.durationMs - expectedDurationMs) <= SemanticKeys.DURATION_TOLERANCE_MS
                }
                .minWithOrNull(
                    compareBy<TrackSummary> { abs(it.durationMs - expectedDurationMs) }
                        .then(trackPreferenceComparator)
                )
        }
    }

    private class TrackAggregate(
        var latestEvent: PlayEventRecord,
        var latestResolvedTrack: TrackSummary?,
        var validPlayCount: Int,
        var totalListenedMs: Long
    )

    private class ArtistAggregate(
        var latestEvent: PlayEventRecord,
        var hasArtwork: Boolean = false,
        var latestArtworkAtMs: Long = Long.MIN_VALUE,
        var latestArtworkUri: String? = null,
        var validPlayCount: Int = 0,
        var totalListenedMs: Long = 0L
    )

    private class AlbumAggregate(
        var latestEvent: PlayEventRecord,
        var displayAlbumKey: String,
        var hasResolved: Boolean = false,
        var latestResolvedAtMs: Long = Long.MIN_VALUE,
        var latestResolvedTrack: TrackSummary? = null,
        var hasArtwork: Boolean = false,
        var latestArtworkAtMs: Long = Long.MIN_VALUE,
        var latestArtworkUri: String? = null,
        var validPlayCount: Int = 0,
        var totalListenedMs: Long = 0L,
        val trackKeys: MutableSet<String> = LinkedHashSet()
    )
}
