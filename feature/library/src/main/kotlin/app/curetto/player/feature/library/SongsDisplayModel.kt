package app.curetto.player.feature.library

import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.TrackSummary
import app.curetto.player.core.model.songsSectionKeyFor

/** One row of the paged songs list: either a section header or an actual track. */
sealed interface SongListItem {
    data class Header(val sectionKey: String, val anchorFileId: Long) : SongListItem

    data class Track(val summary: TrackSummary) : SongListItem
}

/** One run of adjacent tracks sharing the same section label. */
internal data class SongsDisplaySection(
    val key: String,
    val trackIndices: List<Int>,
    val headerItemIndex: Int
)

/**
 * Display order model for the Songs tab.
 *
 * Sections are built only from adjacent runs, so flattening [sections] always reproduces the
 * input track order exactly. That keeps the visible list, the LazyColumn item positions and the
 * playback queue built by `onPlay(index)` in sync for every sort mode.
 */
internal data class SongsDisplayModel(
    val sections: List<SongsDisplaySection>,
    val showFastIndex: Boolean,
    val itemIndicesByFileId: Map<Long, Int>
) {
    val isFlat: Boolean
        get() = sections.isEmpty()

    val sectionLabels: List<String>
        get() = sections.map { it.key }

    val sectionStarts: Map<String, Int>
        get() = sections.associate { it.key to it.headerItemIndex }

    val orderedTrackIndices: List<Int>
        get() = if (sections.isEmpty()) {
            itemIndicesByFileId.values.sorted()
        } else {
            sections.flatMap { it.trackIndices }
        }
}

internal fun buildSongsDisplayModel(
    tracks: List<TrackSummary>,
    sortField: TrackSortField,
    albumFallback: String = ""
): SongsDisplayModel {
    val itemIndicesByFileId = HashMap<Long, Int>(tracks.size)
    val isLinear = sortField == TrackSortField.DATE_ADDED ||
        sortField == TrackSortField.DURATION
    if (isLinear) {
        tracks.forEachIndexed { index, track -> itemIndicesByFileId[track.fileId] = index }
        return SongsDisplayModel(
            sections = emptyList(),
            showFastIndex = false,
            itemIndicesByFileId = itemIndicesByFileId
        )
    }

    val runs = ArrayList<Pair<String, MutableList<Int>>>()
    tracks.forEachIndexed { index, track ->
        val key = sectionKeyForTrack(track, sortField, albumFallback)
        val lastRun = runs.lastOrNull()
        if (lastRun != null && lastRun.first == key) {
            lastRun.second.add(index)
        } else {
            runs.add(key to mutableListOf(index))
        }
    }

    var cursor = 0
    val sections = runs.map { (key, indices) ->
        val headerItemIndex = cursor
        cursor++
        indices.forEach { trackIndex ->
            itemIndicesByFileId[tracks[trackIndex].fileId] = cursor
            cursor++
        }
        SongsDisplaySection(
            key = key,
            trackIndices = indices,
            headerItemIndex = headerItemIndex
        )
    }
    return SongsDisplayModel(
        sections = sections,
        showFastIndex = sortField == TrackSortField.TITLE || sortField == TrackSortField.ARTIST,
        itemIndicesByFileId = itemIndicesByFileId
    )
}

private fun sectionKeyForTrack(
    track: TrackSummary,
    sortField: TrackSortField,
    albumFallback: String
): String = songsSectionKeyFor(
    sortField = sortField,
    sortKey = track.sortKey,
    artistSortKey = track.artistSortKey,
    artists = track.artists,
    albumName = track.albumName,
    albumFallback = albumFallback
)

/**
 * LazyColumn item index of the track at [trackIndex] once section headers are included.
 *
 * The paged list inserts one header before the first track of every adjacent section run, so the
 * index is the track offset plus the number of section headers at or before it. Linear sorts
 * (date added, duration) have no headers.
 */
internal fun songItemIndexForTrack(
    tracks: List<TrackSummary>,
    trackIndex: Int,
    sortField: TrackSortField,
    albumFallback: String = ""
): Int {
    if (trackIndex !in tracks.indices) return -1
    if (sortField == TrackSortField.DATE_ADDED || sortField == TrackSortField.DURATION) {
        return trackIndex
    }
    var headers = 0
    var previousKey: String? = null
    for (index in 0..trackIndex) {
        val key = sectionKeyForTrack(tracks[index], sortField, albumFallback)
        if (key != previousKey) {
            headers++
            previousKey = key
        }
    }
    return trackIndex + headers
}
