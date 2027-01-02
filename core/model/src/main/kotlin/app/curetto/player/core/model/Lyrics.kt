package app.curetto.player.core.model

import java.util.Locale

enum class LyricsFileFormat(val extension: String) {
    TTML("ttml"),
    LRC("lrc"),
    TXT("txt");

    companion object {
        fun fromExtension(ext: String): LyricsFileFormat? =
            when (ext.trim().lowercase(Locale.ROOT).removePrefix(".")) {
                "ttml" -> TTML
                "lrc" -> LRC
                "txt" -> TXT
                else -> null
            }
    }
}

enum class LyricsSelectionMode {
    AUTO,
    EMBEDDED,
    EXTERNAL_FILE,
    NONE
}

enum class LyricsDirectoryWriteAccess {
    WRITABLE,
    READ_ONLY,
    NO_SAF_GRANT
}

enum class LyricsLibraryFilter {
    ALL,
    MISSING,
    MULTIPLE_SOURCES,
    EXTERNAL_ONLY,
    EMBEDDED_ONLY,
    STATIC_ONLY,
    MANUAL_SELECTION
}

data class TrackLyricsPreference(
    val trackFingerprint: String,
    val semanticKey: String = "",
    val selectionMode: LyricsSelectionMode = LyricsSelectionMode.AUTO,
    val selectedFileName: String? = null,
    val offsetMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

data class ExternalLyricsFile(
    val uri: String,
    val displayName: String,
    val format: LyricsFileFormat,
    val isTimed: Boolean,
    val hasTranslation: Boolean = false,
    val hasTransliteration: Boolean = false,
    val isReadable: Boolean = true,
    val sizeBytes: Long = 0L,
    val dateModifiedSec: Long = 0L,
    val isSafBacked: Boolean = false
)

data class ExternalLyricsSummary(
    val displayName: String,
    val format: LyricsFileFormat,
    val isTimed: Boolean
)

data class EmbeddedLyricsCandidate(
    val formatLabel: String?,
    val detectedFormat: LyricsFileFormat,
    val isTimed: Boolean,
    val hasTranslation: Boolean,
    val hasTransliteration: Boolean,
    val lineCount: Int,
    val rawText: String
)

data class TrackLyricsDetail(
    val track: TrackSummary,
    val activeInfo: LyricsInfo,
    val preference: TrackLyricsPreference,
    val externalFiles: List<ExternalLyricsFile>,
    val embedded: EmbeddedLyricsCandidate?,
    val writeAccess: LyricsDirectoryWriteAccess,
    val matchingWhitelistPath: String?
)

data class LyricsTrackOverview(
    val track: TrackSummary,
    val hasEmbeddedLyrics: Boolean,
    val embeddedIsTimed: Boolean,
    val externalFiles: List<ExternalLyricsSummary>,
    val selectionMode: LyricsSelectionMode,
    val selectedFileName: String?,
    val offsetMs: Long
) {
    val totalSourceCount: Int
        get() = externalFiles.size + if (hasEmbeddedLyrics) 1 else 0

    val hasAnyLyrics: Boolean
        get() = totalSourceCount > 0

    val hasTimedLyrics: Boolean
        get() = embeddedIsTimed || externalFiles.any { it.isTimed }

    val hasManualSelection: Boolean
        get() = selectionMode != LyricsSelectionMode.AUTO || offsetMs != 0L

    fun matches(filter: LyricsLibraryFilter): Boolean = when (filter) {
        LyricsLibraryFilter.ALL -> true
        LyricsLibraryFilter.MISSING -> !hasAnyLyrics
        LyricsLibraryFilter.MULTIPLE_SOURCES -> totalSourceCount > 1
        LyricsLibraryFilter.EXTERNAL_ONLY -> externalFiles.isNotEmpty() && !hasEmbeddedLyrics
        LyricsLibraryFilter.EMBEDDED_ONLY -> hasEmbeddedLyrics && externalFiles.isEmpty()
        LyricsLibraryFilter.STATIC_ONLY -> hasAnyLyrics && !hasTimedLyrics
        LyricsLibraryFilter.MANUAL_SELECTION -> hasManualSelection
    }
}

data class ImportedLyricsPreview(
    val sourceUri: String,
    val originalFileName: String,
    val rawText: String,
    val suggestedFormat: LyricsFileFormat,
    val isTimed: Boolean,
    val lineCount: Int,
    val hasTranslation: Boolean,
    val hasTransliteration: Boolean
)

sealed interface LyricsSaveResult {
    data class Saved(val fileName: String, val uri: String) : LyricsSaveResult

    data class Conflict(val existingFileName: String, val existingUri: String) : LyricsSaveResult

    data class WritePermissionRequired(
        val access: LyricsDirectoryWriteAccess,
        val relativePath: String
    ) : LyricsSaveResult

    data class Error(val message: String) : LyricsSaveResult
}

sealed interface LyricsDeleteResult {
    data object Deleted : LyricsDeleteResult

    data class WritePermissionRequired(
        val access: LyricsDirectoryWriteAccess,
        val relativePath: String
    ) : LyricsDeleteResult

    data class Error(val message: String) : LyricsDeleteResult
}

/**
 * Returns the read-only embedded lyrics tag label for formats parsed by the scanner, or null
 * when the format has no embedded lyrics reader.
 */
fun embeddedLyricsFormatLabel(format: String): String? =
    when (format.trim().uppercase(Locale.ROOT)) {
        "MP3", "WAV" -> "ID3 USLT"
        "FLAC" -> "Vorbis Comment"
        "M4A", "ALAC" -> "MP4 \u00A9lyr"
        else -> null
    }

/**
 * Computes the sibling external lyrics filename (`<baseName>.<ext>`) for [audioFileName],
 * keeping the original name intact when it has no extension separator.
 */
fun siblingLyricsFileName(audioFileName: String, format: LyricsFileFormat): String {
    val dotIndex = audioFileName.lastIndexOf('.')
    val baseName = if (dotIndex > 0) audioFileName.substring(0, dotIndex) else audioFileName
    return "$baseName.${format.extension}"
}
