package app.curetto.player.feature.library

import app.curetto.player.core.model.JapaneseSortText
import app.curetto.player.core.model.TrackSortField
import app.curetto.player.core.model.TrackSummary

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
): String = when (sortField) {
    TrackSortField.TITLE -> JapaneseSorting.sectionKey(track.sortKey)
    TrackSortField.ARTIST -> {
        val sortKey = track.artistSortKey
            ?: JapaneseSortText.localSortKey(track.artists.firstOrNull().orEmpty())
        JapaneseSorting.sectionKey(sortKey)
    }
    TrackSortField.ALBUM -> track.albumName.ifBlank { albumFallback }
    TrackSortField.DATE_ADDED, TrackSortField.DURATION -> albumFallback
}
