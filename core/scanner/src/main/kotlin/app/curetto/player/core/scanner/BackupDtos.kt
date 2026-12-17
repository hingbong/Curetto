package app.curetto.player.core.scanner

import app.curetto.player.core.database.entity.PlayEventEntity
import java.io.IOException
import java.io.PushbackReader
import java.io.Reader
import java.io.Writer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json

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

/** Everything in a backup file except the potentially huge play-event stream. */
internal data class BackupImportData(
    val playlists: List<BackupPlaylistDto> = emptyList(),
    val filterRules: List<BackupFilterRuleDto> = emptyList(),
    val trackOverrides: List<BackupTrackOverrideDto> = emptyList(),
    val trackSortKeys: List<BackupTrackSortKeyDto> = emptyList(),
    val userPreferences: BackupUserPreferencesDto? = null
)

/**
 * Export-time header of a backup file: everything except the streamed play events.
 *
 * Keeping the play-event list out of this type avoids constructing a whole-document
 * [BackupFileDto] with a placeholder empty event list on every export.
 */
internal data class BackupExportHeader(
    val meta: BackupMetaDto,
    val playlists: List<BackupPlaylistDto>,
    val filterRules: List<BackupFilterRuleDto>,
    val trackOverrides: List<BackupTrackOverrideDto>,
    val trackSortKeys: List<BackupTrackSortKeyDto>,
    val userPreferences: BackupUserPreferencesDto?
)

internal typealias BackupPlayEventEmitter = suspend (BackupPlayEventDto) -> Unit

/**
 * Writes the backup document field by field so only one play event is ever encoded at a time.
 *
 * The field order and the per-item encoding match [BackupFileDto]'s kotlinx.serialization output,
 * so files stay interchangeable with the previous whole-document serializer.
 */
internal suspend fun writeBackupJson(
    writer: Writer,
    json: Json,
    meta: BackupMetaDto,
    playlists: List<BackupPlaylistDto>,
    filterRules: List<BackupFilterRuleDto>,
    trackOverrides: List<BackupTrackOverrideDto>,
    trackSortKeys: List<BackupTrackSortKeyDto>,
    userPreferences: BackupUserPreferencesDto?,
    writePlayEvents: suspend (emit: BackupPlayEventEmitter) -> Unit
) {
    writer.write("{\"meta\":")
    writer.write(json.encodeToString(BackupMetaDto.serializer(), meta))
    writer.write(",\"playEvents\":[")
    var first = true
    writePlayEvents { event ->
        if (!first) writer.write(",")
        first = false
        writer.write(json.encodeToString(BackupPlayEventDto.serializer(), event))
    }
    writer.write("],\"playlists\":")
    writer.write(json.encodeToString(ListSerializer(BackupPlaylistDto.serializer()), playlists))
    writer.write(",\"filterRules\":")
    writer.write(json.encodeToString(ListSerializer(BackupFilterRuleDto.serializer()), filterRules))
    writer.write(",\"trackOverrides\":")
    writer.write(
        json.encodeToString(ListSerializer(BackupTrackOverrideDto.serializer()), trackOverrides)
    )
    writer.write(",\"trackSortKeys\":")
    writer.write(
        json.encodeToString(ListSerializer(BackupTrackSortKeyDto.serializer()), trackSortKeys)
    )
    writer.write(",\"userPreferences\":")
    writer.write(
        userPreferences?.let {
            json.encodeToString(BackupUserPreferencesDto.serializer(), it)
        } ?: "null"
    )
    writer.write("}")
    writer.flush()
}

/**
 * Scans only the top-level `meta` object, skipping every other field without decoding it.
 *
 * Import uses this as a cheap first pass so an unsupported schema version is rejected before any
 * play event is written to the database, even when a hand-written file puts `meta` last.
 */
internal fun readBackupMeta(reader: Reader, json: Json): BackupMetaDto {
    val cursor = BackupJsonCursor(reader)
    var meta: BackupMetaDto? = null
    cursor.beginObject()
    while (true) {
        val name = cursor.nextMemberName() ?: break
        if (name == "meta") {
            val raw = cursor.readRawValue()
            meta = if (raw.trim() == "null") {
                BackupMetaDto()
            } else {
                json.decodeFromString(BackupMetaDto.serializer(), raw)
            }
            break
        } else {
            cursor.skipValue()
        }
    }
    return meta ?: BackupMetaDto()
}

/**
 * Parses a backup document in a single streaming pass. Every play event is handed to
 * [onPlayEvent] immediately, so only one event object is decoded at a time.
 */
internal suspend fun readBackupDocument(
    reader: Reader,
    json: Json,
    onPlayEvent: BackupPlayEventEmitter
): BackupImportData {
    val cursor = BackupJsonCursor(reader)
    val eventSerializer = BackupPlayEventDto.serializer()
    val playlistSerializer = ListSerializer(BackupPlaylistDto.serializer())
    val ruleSerializer = ListSerializer(BackupFilterRuleDto.serializer())
    val overrideSerializer = ListSerializer(BackupTrackOverrideDto.serializer())
    val sortKeySerializer = ListSerializer(BackupTrackSortKeyDto.serializer())
    var playlists: List<BackupPlaylistDto> = emptyList()
    var filterRules: List<BackupFilterRuleDto> = emptyList()
    var trackOverrides: List<BackupTrackOverrideDto> = emptyList()
    var trackSortKeys: List<BackupTrackSortKeyDto> = emptyList()
    var userPreferences: BackupUserPreferencesDto? = null

    cursor.beginObject()
    while (true) {
        val name = cursor.nextMemberName() ?: break
        when (name) {
            "meta" -> cursor.skipValue()
            "playEvents" -> {
                if (!cursor.consumeNullIfPresent()) {
                    cursor.beginArray()
                    while (true) {
                        val rawEvent = cursor.nextArrayElement() ?: break
                        onPlayEvent(json.decodeFromString(eventSerializer, rawEvent))
                    }
                }
            }
            "playlists" -> {
                playlists = if (cursor.consumeNullIfPresent()) {
                    emptyList<BackupPlaylistDto>()
                } else {
                    json.decodeFromString(playlistSerializer, cursor.readRawValue())
                }
            }
            "filterRules" -> {
                filterRules = if (cursor.consumeNullIfPresent()) {
                    emptyList<BackupFilterRuleDto>()
                } else {
                    json.decodeFromString(ruleSerializer, cursor.readRawValue())
                }
            }
            "trackOverrides" -> {
                trackOverrides = if (cursor.consumeNullIfPresent()) {
                    emptyList<BackupTrackOverrideDto>()
                } else {
                    json.decodeFromString(overrideSerializer, cursor.readRawValue())
                }
            }
            "trackSortKeys" -> {
                trackSortKeys = if (cursor.consumeNullIfPresent()) {
                    emptyList<BackupTrackSortKeyDto>()
                } else {
                    json.decodeFromString(sortKeySerializer, cursor.readRawValue())
                }
            }
            "userPreferences" -> {
                userPreferences = json.decodeFromString(
                    BackupUserPreferencesDto.serializer().nullable,
                    cursor.readRawValue()
                )
            }
            else -> cursor.skipValue()
        }
    }
    return BackupImportData(
        playlists = playlists,
        filterRules = filterRules,
        trackOverrides = trackOverrides,
        trackSortKeys = trackSortKeys,
        userPreferences = userPreferences
    )
}

/**
 * Insert batching for streamed play events.
 *
 * Duplicate UUIDs inside one batch are filtered before hitting Room; duplicates already in the
 * database are counted from the `-1` row ids returned by the `IGNORE` insert conflict strategy.
 * The full UUID table is never loaded into memory.
 */
internal class PlayEventImportAccumulator(
    private val batchSize: Int,
    private val entityFor: (BackupPlayEventDto) -> PlayEventEntity,
    private val insertBatch: suspend (List<PlayEventEntity>) -> List<Long>
) {
    private val pending = ArrayList<PlayEventEntity>(batchSize)
    private val seenInBatch = HashSet<String>(batchSize)
    private var inserted = 0
    private var skipped = 0

    suspend fun add(event: BackupPlayEventDto) {
        if (event.eventUuid.isBlank() || !seenInBatch.add(event.eventUuid)) {
            skipped++
            return
        }
        pending.add(entityFor(event))
        if (pending.size >= batchSize) flush()
    }

    suspend fun finish(): Pair<Int, Int> {
        flush()
        return inserted to skipped
    }

    private suspend fun flush() {
        if (pending.isEmpty()) return
        val rowIds = insertBatch(pending.toList())
        for (rowId in rowIds) {
            if (rowId == -1L) skipped++ else inserted++
        }
        pending.clear()
        seenInBatch.clear()
    }
}

/**
 * Minimal pull parser for the top-level backup object.
 *
 * Known top-level values are captured as raw JSON text and decoded with kotlinx.serialization so
 * its `ignoreUnknownKeys` semantics stay in effect. The play-event array is the only value that is
 * consumed element by element instead of materialized as one string.
 */
internal class BackupJsonCursor(reader: Reader) {
    private val input = PushbackReader(reader, PUSHBACK_BUFFER_SIZE)

    fun beginObject() {
        skipWhitespace()
        expect('{')
    }

    fun nextMemberName(): String? {
        skipWhitespace()
        val c = input.read()
        when (c) {
            '}'.code -> return null
            ','.code -> skipWhitespace()
            -1 -> throw IOException("Unexpected end of JSON object")
            else -> input.unread(c)
        }
        skipWhitespace()
        val name = readEscapedString()
        skipWhitespace()
        expect(':')
        return name
    }

    fun beginArray() {
        skipWhitespace()
        expect('[')
    }

    /**
     * Consumes an explicit JSON `null` literal if the next value is one.
     *
     * Up to [NULL_LITERAL] characters are read; when they do not spell `null` every character is
     * pushed back unchanged so the caller can still parse the actual value. The pushback buffer is
     * sized for this lookahead. Returns true only when `null` was consumed.
     */
    fun consumeNullIfPresent(): Boolean {
        skipWhitespace()
        val read = CharArray(NULL_LITERAL.length)
        var count = 0
        while (count < read.size) {
            val c = input.read()
            if (c == -1) break
            read[count++] = c.toChar()
        }
        if (count == read.size && read.concatToString() == NULL_LITERAL) {
            return true
        }
        for (index in count - 1 downTo 0) {
            input.unread(read[index].code)
        }
        return false
    }

    fun nextArrayElement(): String? {
        skipWhitespace()
        val c = input.read()
        when (c) {
            ']'.code -> return null
            ','.code -> skipWhitespace()
            -1 -> throw IOException("Unexpected end of JSON array")
            else -> input.unread(c)
        }
        skipWhitespace()
        return readRawValue()
    }

    fun readRawValue(): String {
        skipWhitespace()
        val c = input.read()
        if (c == -1) throw IOException("Unexpected end of JSON value")
        return when (c.toChar()) {
            '"' -> readRawString()
            '{', '[' -> readRawContainer(c.toChar())
            else -> readRawPrimitive(c.toChar())
        }
    }

    fun skipValue() {
        skipWhitespace()
        val c = input.read()
        if (c == -1) throw IOException("Unexpected end of JSON value")
        when (c.toChar()) {
            '"' -> skipString()
            '{', '[' -> skipContainer()
            else -> skipPrimitive()
        }
    }

    private fun readRawString(): String {
        val builder = StringBuilder()
        builder.append('"')
        while (true) {
            val c = input.read()
            if (c == -1) throw IOException("Unterminated JSON string")
            builder.append(c.toChar())
            if (c == '\\'.code) {
                val escaped = input.read()
                if (escaped == -1) throw IOException("Unterminated JSON escape")
                builder.append(escaped.toChar())
            } else if (c == '"'.code) {
                return builder.toString()
            }
        }
    }

    private fun readRawContainer(opening: Char): String {
        val builder = StringBuilder()
        builder.append(opening)
        var depth = 1
        var inString = false
        while (depth > 0) {
            val c = input.read()
            if (c == -1) throw IOException("Unterminated JSON container")
            builder.append(c.toChar())
            if (inString) {
                if (c == '\\'.code) {
                    val escaped = input.read()
                    if (escaped == -1) throw IOException("Unterminated JSON escape")
                    builder.append(escaped.toChar())
                } else if (c == '"'.code) {
                    inString = false
                }
            } else {
                when (c.toChar()) {
                    '"' -> inString = true
                    '{', '[' -> depth++
                    '}', ']' -> depth--
                }
            }
        }
        return builder.toString()
    }

    private fun readRawPrimitive(first: Char): String {
        val builder = StringBuilder()
        builder.append(first)
        while (true) {
            val c = input.read()
            if (c == -1) return builder.toString()
            if (c.toChar().isWhitespace() || c == ','.code || c == ']'.code || c == '}'.code) {
                input.unread(c)
                return builder.toString()
            }
            builder.append(c.toChar())
        }
    }

    private fun skipString() {
        while (true) {
            val c = input.read()
            if (c == -1) throw IOException("Unterminated JSON string")
            if (c == '\\'.code) {
                if (input.read() == -1) throw IOException("Unterminated JSON escape")
            } else if (c == '"'.code) {
                return
            }
        }
    }

    private fun skipContainer() {
        var depth = 1
        var inString = false
        while (depth > 0) {
            val c = input.read()
            if (c == -1) throw IOException("Unterminated JSON container")
            if (inString) {
                if (c == '\\'.code) {
                    if (input.read() == -1) throw IOException("Unterminated JSON escape")
                } else if (c == '"'.code) {
                    inString = false
                }
            } else {
                when (c.toChar()) {
                    '"' -> inString = true
                    '{', '[' -> depth++
                    '}', ']' -> depth--
                }
            }
        }
    }

    private fun skipPrimitive() {
        while (true) {
            val c = input.read()
            if (c == -1) return
            if (c.toChar().isWhitespace() || c == ','.code || c == ']'.code || c == '}'.code) {
                input.unread(c)
                return
            }
        }
    }

    private fun readEscapedString(): String {
        val c = input.read()
        if (c != '"'.code) throw IOException("Expected JSON member name")
        val builder = StringBuilder()
        while (true) {
            val ch = input.read()
            if (ch == -1) throw IOException("Unterminated JSON member name")
            when (ch.toChar()) {
                '"' -> return builder.toString()
                '\\' -> {
                    val escaped = input.read()
                    if (escaped == -1) throw IOException("Unterminated JSON escape")
                    when (escaped.toChar()) {
                        '"' -> builder.append('"')
                        '\\' -> builder.append('\\')
                        '/' -> builder.append('/')
                        'b' -> builder.append('\b')
                        'f' -> builder.append('\u000C')
                        'n' -> builder.append('\n')
                        'r' -> builder.append('\r')
                        't' -> builder.append('\t')
                        'u' -> {
                            val hex = StringBuilder(4)
                            repeat(4) {
                                val digit = input.read()
                                if (digit == -1) throw IOException("Unterminated JSON escape")
                                hex.append(digit.toChar())
                            }
                            builder.append(hex.toString().toInt(16).toChar())
                        }
                        else -> builder.append(escaped.toChar())
                    }
                }
                else -> builder.append(ch.toChar())
            }
        }
    }

    private fun skipWhitespace() {
        while (true) {
            val c = input.read()
            if (c == -1) return
            if (!c.toChar().isWhitespace()) {
                input.unread(c)
                return
            }
        }
    }

    private fun expect(expected: Char) {
        val c = input.read()
        if (c != expected.code) {
            throw IOException("Expected '$expected' but found '${c.toChar()}'")
        }
    }

    private companion object {
        const val PUSHBACK_BUFFER_SIZE = 4
        const val NULL_LITERAL = "null"
    }
}
