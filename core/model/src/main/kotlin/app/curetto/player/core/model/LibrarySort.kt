package app.curetto.player.core.model

/** Direction applied to the primary sort dimension of a library list. */
enum class SortDirection {
    ASCENDING,
    DESCENDING
}

enum class TrackSortField(val defaultDirection: SortDirection) {
    TITLE(SortDirection.ASCENDING),
    ARTIST(SortDirection.ASCENDING),
    ALBUM(SortDirection.ASCENDING),
    DATE_ADDED(SortDirection.DESCENDING),
    DURATION(SortDirection.DESCENDING)
}

enum class AlbumSortField(val defaultDirection: SortDirection) {
    TITLE(SortDirection.ASCENDING),
    ARTIST(SortDirection.ASCENDING),
    YEAR(SortDirection.DESCENDING),
    TRACK_COUNT(SortDirection.DESCENDING)
}

enum class ArtistSortField(val defaultDirection: SortDirection) {
    NAME(SortDirection.ASCENDING),
    TRACK_COUNT(SortDirection.DESCENDING),
    ALBUM_COUNT(SortDirection.DESCENDING)
}

enum class PlaylistSortField(val defaultDirection: SortDirection) {
    NAME(SortDirection.ASCENDING),
    UPDATED_AT(SortDirection.DESCENDING),
    TRACK_COUNT(SortDirection.DESCENDING)
}
