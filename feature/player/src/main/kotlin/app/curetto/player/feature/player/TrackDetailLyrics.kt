package app.curetto.player.feature.player

import app.curetto.player.core.designsystem.component.bitrateKbps as sharedBitrateKbps
import app.curetto.player.core.designsystem.component.joinTrackPath as sharedJoinTrackPath
import app.curetto.player.core.designsystem.component.lyrics.quickInspectRawLyrics as sharedQuickInspectRawLyrics
import app.curetto.player.core.model.ImportedLyricsPreview
import app.curetto.player.core.model.embeddedLyricsFormatLabel as modelEmbeddedLyricsFormatLabel

/**
 * Returns the embedded lyrics tag label for formats parsed by the scanner, or null when the
 * format has no embedded lyrics reader.
 */
internal fun embeddedLyricsFormatLabel(format: String): String? =
    modelEmbeddedLyricsFormatLabel(format)

/**
 * Lightweight, non-blocking lyrics preview inspection for the editor dialog. Delegates to the
 * shared `:core:designsystem` helper.
 */
internal fun quickInspectRawLyrics(
    rawText: String,
    originalFileName: String
): ImportedLyricsPreview = sharedQuickInspectRawLyrics(rawText, originalFileName)

/** Rounds bits-per-second to kbps without Int overflow; returns 0 for non-positive inputs. */
internal fun bitrateKbps(bitRate: Int): Int = sharedBitrateKbps(bitRate)

/** Joins a relative directory and filename, inserting a `/` separator when missing. */
internal fun joinTrackPath(relativePath: String, fileName: String): String =
    sharedJoinTrackPath(relativePath, fileName)
