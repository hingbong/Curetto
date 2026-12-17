package app.curetto.player.core.datastore

import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackSortField

/** Parses a persisted color mode name, falling back to [ArtworkColorMode.VIBRANT_FIRST]. */
internal fun parseArtworkColorMode(value: String?): ArtworkColorMode =
    ArtworkColorMode.entries.firstOrNull { it.name == value } ?: ArtworkColorMode.VIBRANT_FIRST

/** Parses a persisted grid density name, falling back to [GridDensity.STANDARD]. */
internal fun parseGridDensity(value: String?): GridDensity =
    GridDensity.entries.firstOrNull { it.name == value } ?: GridDensity.STANDARD

/** Parses a persisted sort direction name, falling back to [fallback]. */
internal fun parseSortDirection(value: String?, fallback: SortDirection): SortDirection =
    SortDirection.entries.firstOrNull { it.name == value } ?: fallback

/** Parses a persisted track sort field name, falling back to [TrackSortField.TITLE]. */
internal fun parseTrackSortField(value: String?): TrackSortField =
    TrackSortField.entries.firstOrNull { it.name == value } ?: TrackSortField.TITLE

/** Parses a persisted album sort field name, falling back to [AlbumSortField.TITLE]. */
internal fun parseAlbumSortField(value: String?): AlbumSortField =
    AlbumSortField.entries.firstOrNull { it.name == value } ?: AlbumSortField.TITLE

/** Parses a persisted artist sort field name, falling back to [ArtistSortField.NAME]. */
internal fun parseArtistSortField(value: String?): ArtistSortField =
    ArtistSortField.entries.firstOrNull { it.name == value } ?: ArtistSortField.NAME

/** Parses a persisted playlist sort field name, falling back to [PlaylistSortField.NAME]. */
internal fun parsePlaylistSortField(value: String?): PlaylistSortField =
    PlaylistSortField.entries.firstOrNull { it.name == value } ?: PlaylistSortField.NAME
