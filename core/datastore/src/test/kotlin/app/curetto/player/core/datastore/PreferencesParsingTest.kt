package app.curetto.player.core.datastore

import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.GridDensity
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
}
