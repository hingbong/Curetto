package app.curetto.player.core.datastore

import app.curetto.player.core.model.ArtworkColorMode
import app.curetto.player.core.model.GridDensity

/** Parses a persisted color mode name, falling back to [ArtworkColorMode.VIBRANT_FIRST]. */
internal fun parseArtworkColorMode(value: String?): ArtworkColorMode =
    ArtworkColorMode.entries.firstOrNull { it.name == value } ?: ArtworkColorMode.VIBRANT_FIRST

/** Parses a persisted grid density name, falling back to [GridDensity.STANDARD]. */
internal fun parseGridDensity(value: String?): GridDensity =
    GridDensity.entries.firstOrNull { it.name == value } ?: GridDensity.STANDARD
