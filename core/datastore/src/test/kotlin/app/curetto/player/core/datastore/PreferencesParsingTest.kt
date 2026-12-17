package app.curetto.player.core.datastore

import app.curetto.player.core.model.AlbumSortField
import app.curetto.player.core.model.ArtistSortField
import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.GridDensity
import app.curetto.player.core.model.PlaylistSortField
import app.curetto.player.core.model.SortDirection
import app.curetto.player.core.model.TrackSortField
import org.junit.Assert.assertEquals
import org.junit.Test

class PreferencesParsingTest {
    @Test
    fun artworkColorModeFallsBackToVibrantFirst() {
        assertEquals(
            ArtworkColorMode.SYSTEM_DYNAMIC,
            parseArtworkColorMode(ArtworkColorMode.SYSTEM_DYNAMIC.name)
        )
        assertEquals(ArtworkColorMode.VIBRANT_FIRST, parseArtworkColorMode("unknown"))
        assertEquals(ArtworkColorMode.VIBRANT_FIRST, parseArtworkColorMode(null))
    }

    @Test
    fun gridDensityFallsBackToStandard() {
        assertEquals(GridDensity.COMPACT, parseGridDensity(GridDensity.COMPACT.name))
        assertEquals(GridDensity.STANDARD, parseGridDensity("unknown"))
        assertEquals(GridDensity.STANDARD, parseGridDensity(null))
    }

    @Test
    fun trackSortFieldParsesEveryEntryAndFallsBackToTitle() {
        TrackSortField.entries.forEach { field ->
            assertEquals(field, parseTrackSortField(field.name))
        }
        assertEquals(TrackSortField.TITLE, parseTrackSortField("unknown"))
        assertEquals(TrackSortField.TITLE, parseTrackSortField(null))
    }

    @Test
    fun albumSortFieldParsesEveryEntryAndFallsBackToTitle() {
        AlbumSortField.entries.forEach { field ->
            assertEquals(field, parseAlbumSortField(field.name))
        }
        assertEquals(AlbumSortField.TITLE, parseAlbumSortField("unknown"))
        assertEquals(AlbumSortField.TITLE, parseAlbumSortField(null))
    }

    @Test
    fun artistSortFieldParsesEveryEntryAndFallsBackToName() {
        ArtistSortField.entries.forEach { field ->
            assertEquals(field, parseArtistSortField(field.name))
        }
        assertEquals(ArtistSortField.NAME, parseArtistSortField("unknown"))
        assertEquals(ArtistSortField.NAME, parseArtistSortField(null))
    }

    @Test
    fun playlistSortFieldParsesEveryEntryAndFallsBackToName() {
        PlaylistSortField.entries.forEach { field ->
            assertEquals(field, parsePlaylistSortField(field.name))
        }
        assertEquals(PlaylistSortField.NAME, parsePlaylistSortField("unknown"))
        assertEquals(PlaylistSortField.NAME, parsePlaylistSortField(null))
    }

    @Test
    fun sortDirectionParsesEveryEntryAndUsesSuppliedFallback() {
        SortDirection.entries.forEach { direction ->
            assertEquals(
                direction,
                parseSortDirection(direction.name, SortDirection.ASCENDING)
            )
            assertEquals(
                direction,
                parseSortDirection(direction.name, SortDirection.DESCENDING)
            )
        }
        assertEquals(
            SortDirection.ASCENDING,
            parseSortDirection("unknown", SortDirection.ASCENDING)
        )
        assertEquals(
            SortDirection.DESCENDING,
            parseSortDirection("unknown", SortDirection.DESCENDING)
        )
        assertEquals(SortDirection.ASCENDING, parseSortDirection(null, SortDirection.ASCENDING))
        assertEquals(SortDirection.DESCENDING, parseSortDirection(null, SortDirection.DESCENDING))
    }
}
