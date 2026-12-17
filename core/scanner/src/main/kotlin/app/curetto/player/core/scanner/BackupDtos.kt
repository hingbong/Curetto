package app.curetto.player.core.scanner

import kotlinx.serialization.Serializable

internal const val BACKUP_FORMAT = "curetto-backup-v1.json"
internal const val BACKUP_SCHEMA_VERSION = 1

@Serializable
internal data class BackupFileDto(
    val meta: BackupMetaDto = BackupMetaDto(),
    val playEvents: List<BackupPlayEventDto> = emptyList(),
    val playlists: List<BackupPlaylistDto> = emptyList(),
    val filterRules: List<BackupFilterRuleDto> = emptyList(),
    val trackOverrides: List<BackupTrackOverrideDto> = emptyList(),
    val trackSortKeys: List<BackupTrackSortKeyDto> = emptyList(),
    val userPreferences: BackupUserPreferencesDto? = null
)

@Serializable
internal data class BackupMetaDto(
    val format: String = BACKUP_FORMAT,
    val schemaVersion: Int = BACKUP_SCHEMA_VERSION,
    val appVersion: String = "",
    val exportedAtMs: Long = 0L
)

@Serializable
internal data class BackupPlayEventDto(
    val eventUuid: String,
    val trackFingerprint: String = "",
    val semanticKey: String = "",
    val titleSnapshot: String = "",
    val albumKeySnapshot: String = "",
    val albumNameSnapshot: String = "",
    val artistsSnapshot: List<String> = emptyList(),
    val startedAtMs: Long = 0L,
    val hourOfDay: Int = 0,
    val listenedMs: Long = 0L,
    val trackDurationMs: Long = 0L,
    val isValidPlay: Boolean = true,
    val isHiRes: Boolean = false,
    val isManualSelection: Boolean = false,
    val endReason: String = "UNKNOWN"
)

@Serializable
internal data class BackupPlaylistDto(
    val playlistUuid: String,
    val name: String = "",
    val updatedAtMs: Long = 0L,
    val entries: List<BackupPlaylistEntryDto> = emptyList()
)

@Serializable
internal data class BackupPlaylistEntryDto(
    val position: Int = 0,
    val trackFingerprint: String = "",
    val semanticKey: String = "",
    val titleSnapshot: String = "",
    val artistSnapshot: String = ""
)

@Serializable
internal data class BackupFilterRuleDto(
    val name: String = "",
    val pattern: String = "",
    val matchType: String = "CONTAINS_IGNORE_CASE",
    val targetField: String = "TITLE_OR_FILENAME",
    val maxDurationSec: Int? = null,
    val isEnabled: Boolean = true,
    val isPreset: Boolean = false
)

@Serializable
internal data class BackupTrackOverrideDto(
    val trackFingerprint: String,
    val isForceIncluded: Boolean
)

@Serializable
internal data class BackupTrackSortKeyDto(
    val trackFingerprint: String,
    val semanticKey: String = "",
    val titleSortKey: String? = null,
    val artistSortKey: String? = null,
    val updatedAtMs: Long = 0L
)

@Serializable
internal data class BackupUserPreferencesDto(
    val whitelistPaths: List<String> = listOf("Music/sync/"),
    val audioOffloading: Boolean = true,
    val artworkColorMode: String = "VIBRANT_FIRST",
    val gridDensity: String = "STANDARD",
    val pinyinFallbackForHan: Boolean = false,
    val trackSortField: String = "TITLE",
    val trackSortDirection: String = "ASCENDING",
    val albumSortField: String = "TITLE",
    val albumSortDirection: String = "ASCENDING",
    val artistSortField: String = "NAME",
    val artistSortDirection: String = "ASCENDING",
    val playlistSortField: String = "NAME",
    val playlistSortDirection: String = "ASCENDING"
)
