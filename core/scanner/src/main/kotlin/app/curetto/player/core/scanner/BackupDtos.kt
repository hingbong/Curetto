package app.curetto.player.core.scanner

import app.curetto.player.core.database.entity.PlayEventEntity
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.io.Writer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream

internal const val BACKUP_FORMAT = "curetto-backup-v1.json"
internal const val BACKUP_SCHEMA_VERSION = 1

private const val MAX_META_VALUE_CHARS = 1 shl 16
private const val MAX_PLAY_EVENT_VALUE_CHARS = 1 shl 20
private const val MAX_COLLECTION_VALUE_CHARS = 1 shl 25
private const val MAX_PLAYLISTS = 10_000
private const val MAX_PLAYLIST_ENTRIES = 100_000
private const val MAX_FILTER_RULES = 10_000
private const val MAX_TRACK_OVERRIDES = 500_000
private const val MAX_TRACK_SORT_KEYS = 500_000
private const val MAX_TRACK_LYRICS_PREFERENCES = 500_000
private const val VALUE_TOO_LARGE = "Backup value exceeds the supported maximum size"

/** Cross-playlist ceiling on total entries so many mid-sized lists cannot bypass per-list caps. */
internal const val MAX_TOTAL_PLAYLIST_ENTRIES = 1_000_000

private const val STREAM_PLAY_EVENT_BATCH_SIZE = 500
private const val PLAY_EVENT_CHANNEL_CAPACITY = 2

private const val INDEX_META = 0
private const val INDEX_PLAY_EVENTS = 1
private const val INDEX_PLAYLISTS = 2
private const val INDEX_FILTER_RULES = 3
private const val INDEX_TRACK_OVERRIDES = 4
private const val INDEX_TRACK_SORT_KEYS = 5
private const val INDEX_USER_PREFERENCES = 6
private const val INDEX_TRACK_LYRICS_PREFERENCES = 7

/** Hard ceiling on the play events one restore may accept. */
internal const val MAX_IMPORT_PLAY_EVENTS = 2_000_000

/** Hard ceiling on the raw size of an imported backup file (256 MB). */
internal const val MAX_IMPORT_BACKUP_BYTES: Long = 256L * 1024L * 1024L

/**
 * The one JSON configuration used for both export and import.
 *
 * `ignoreUnknownKeys` keeps forward compatibility with documents written by a newer app, and
 * `coerceInputValues` makes an explicit `null` for a member that has a default fall back to that
 * default, which is what legacy documents carrying `"meta": null` or null collections rely on.
 */
internal fun backupJson(): Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    coerceInputValues = true
}

private fun requireCollectionSize(size: Int, max: Int, name: String) {
    if (size > max) throw IOException("Backup $name exceed the supported maximum of $max")
}

@Serializable
internal data class BackupFileDto(
    val meta: BackupMetaDto = BackupMetaDto(),
    val playEvents: List<BackupPlayEventDto> = emptyList(),
    val playlists: List<BackupPlaylistDto> = emptyList(),
    val filterRules: List<BackupFilterRuleDto> = emptyList(),
    val trackOverrides: List<BackupTrackOverrideDto> = emptyList(),
    val trackSortKeys: List<BackupTrackSortKeyDto> = emptyList(),
    val userPreferences: BackupUserPreferencesDto? = null,
    val trackLyricsPreferences: List<BackupTrackLyricsPreferenceDto> = emptyList()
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
internal data class BackupTrackLyricsPreferenceDto(
    val trackFingerprint: String,
    val semanticKey: String = "",
    val selectionMode: String = "AUTO",
    val selectedFileName: String? = null,
    val offsetMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

/**
 * User preferences carried by a backup.
 *
 * An empty [whitelistPaths] (the key was omitted, or an explicit `null` was coerced to the default)
 * means the backup does not specify a whitelist: `applyImportedPreferences` keeps the stored
 * whitelist and the repair marker in that case. Exports always pass the current whitelist
 * explicitly, so exported non-empty whitelists are still written and restored in full.
 */
@Serializable
internal data class BackupUserPreferencesDto(
    val whitelistPaths: List<String> = emptyList(),
    val audioOffloading: Boolean = true,
    val artworkColorMode: String = "VIBRANT_FIRST",
    val themeMode: String = "SYSTEM",
    val gridDensity: String = "STANDARD",
    val trackSortField: String = "TITLE",
    val trackSortDirection: String = "ASCENDING",
    val albumSortField: String = "TITLE",
    val albumSortDirection: String = "ASCENDING",
    val artistSortField: String = "NAME",
    val artistSortDirection: String = "ASCENDING",
    val playlistSortField: String = "NAME",
    val playlistSortDirection: String = "ASCENDING"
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
    val userPreferences: BackupUserPreferencesDto?,
    val trackLyricsPreferences: List<BackupTrackLyricsPreferenceDto> = emptyList()
)

/**
 * Non-event contents of a restored backup. Play events are delivered to the caller in bounded
 * batches while decoding rather than stored in a list here.
 */
internal data class BackupImportHeader(
    val meta: BackupMetaDto,
    val playlists: List<BackupPlaylistDto>,
    val filterRules: List<BackupFilterRuleDto>,
    val trackOverrides: List<BackupTrackOverrideDto>,
    val trackSortKeys: List<BackupTrackSortKeyDto>,
    val userPreferences: BackupUserPreferencesDto?,
    val trackLyricsPreferences: List<BackupTrackLyricsPreferenceDto> = emptyList()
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
    trackLyricsPreferences: List<BackupTrackLyricsPreferenceDto> = emptyList(),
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
    writer.write(",\"trackLyricsPreferences\":")
    writer.write(
        json.encodeToString(
            ListSerializer(BackupTrackLyricsPreferenceDto.serializer()),
            trackLyricsPreferences
        )
    )
    writer.write("}")
    writer.flush()
}

/**
 * Streams and validates a backup document without materializing its play events.
 *
 * Decoding runs in a producer coroutine on [Dispatchers.IO] (never touching the database) and
 * pushes small play-event batches into a bounded channel; the calling coroutine consumes those
 * batches through [onPlayEvents]. Channel capacity and producer backpressure keep peak memory
 * independent of the total event count, and [maxPlayEvents] plus each event's character budget are
 * enforced on each event before it enters a batch.
 *
 * `meta` is validated with [validateMeta] and its size budget as soon as it is decoded, so a file
 * with an invalid `meta` near the start is rejected before any play event is delivered. A document
 * without `meta` (or with `"meta": null` coerced to its default) still uses [BackupMetaDto] and
 * runs [validateMeta] on that default before this function returns, matching the legacy v1
 * contract.
 * Malformed syntax, mismatched brackets and trailing data after the root object are rejected by
 * the kotlinx.serialization stream decoder (`decodeFromStream` verifies EOF on return).
 *
 * Exceptions from [validateMeta], size limits, the decoder or [onPlayEvents] propagate unchanged
 * to the caller; when the caller consumes inside a database transaction, throwing before return
 * rolls back every batch delivered so far. Cancellation is never swallowed.
 */
@OptIn(ExperimentalSerializationApi::class)
internal suspend fun readBackupDocumentStreaming(
    stream: InputStream,
    json: Json,
    validateMeta: (BackupMetaDto) -> Unit = {},
    maxPlayEvents: Int = MAX_IMPORT_PLAY_EVENTS,
    maxTotalPlaylistEntries: Int = MAX_TOTAL_PLAYLIST_ENTRIES,
    onPlayEvents: suspend (List<BackupPlayEventDto>) -> Unit = {}
): BackupImportHeader = coroutineScope {
    val channel = Channel<List<BackupPlayEventDto>>(capacity = PLAY_EVENT_CHANNEL_CAPACITY)
    var header: BackupImportHeader? = null
    val producer = launch(Dispatchers.IO) {
        val jobContext = currentCoroutineContext()
        val serializer = StreamingBackupFileSerializer(
            validateMeta = validateMeta,
            maxPlayEvents = maxPlayEvents,
            maxTotalPlaylistEntries = maxTotalPlaylistEntries,
            checkCancellation = { jobContext.ensureActive() },
            onBatchReady = { batch -> channel.trySendBlocking(batch).getOrThrow() }
        )
        try {
            header = json.decodeFromStream(
                serializer,
                guardAgainstDocumentWithoutMembers(stream)
            )
            channel.close()
        } catch (t: Throwable) {
            // Closing with the cause wakes any consumer and makes it fail with the same cause;
            // rethrowing lets coroutineScope cancel the consumer and propagate the root cause.
            channel.close(t)
            throw t
        }
    }
    try {
        for (batch in channel) {
            onPlayEvents(batch)
        }
        producer.join()
    } finally {
        // On consumer failure or cancellation, cancelling the job alone would not unblock a
        // producer suspended inside trySendBlocking (it uses its own runBlocking). Cancelling the
        // channel immediately resumes any blocked send and stops further decoding; producer.cancel
        // also ensures that secondary send failure is not reported to coroutineScope as a cause.
        producer.cancel()
        channel.cancel()
    }
    header ?: error("Backup streaming decode finished without a header")
}

/**
 * Root serializer for streaming import. A fresh instance is created per read so per-document
 * callbacks and limits are never shared across concurrent decodes.
 */
@OptIn(ExperimentalSerializationApi::class)
private class StreamingBackupFileSerializer(
    private val validateMeta: (BackupMetaDto) -> Unit,
    private val maxPlayEvents: Int,
    private val maxTotalPlaylistEntries: Int,
    private val checkCancellation: () -> Unit,
    onBatchReady: (List<BackupPlayEventDto>) -> Unit
) : KSerializer<BackupImportHeader> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor(
        "app.curetto.player.core.scanner.StreamingBackupFile"
    ) {
        element("meta", BackupMetaDto.serializer().descriptor, isOptional = true)
        element(
            "playEvents",
            ListSerializer(BackupPlayEventDto.serializer()).descriptor,
            isOptional = true
        )
        element(
            "playlists",
            ListSerializer(BackupPlaylistDto.serializer()).descriptor,
            isOptional = true
        )
        element(
            "filterRules",
            ListSerializer(BackupFilterRuleDto.serializer()).descriptor,
            isOptional = true
        )
        element(
            "trackOverrides",
            ListSerializer(BackupTrackOverrideDto.serializer()).descriptor,
            isOptional = true
        )
        element(
            "trackSortKeys",
            ListSerializer(BackupTrackSortKeyDto.serializer()).descriptor,
            isOptional = true
        )
        element(
            "userPreferences",
            BackupUserPreferencesDto.serializer().descriptor,
            isOptional = true
        )
        element(
            "trackLyricsPreferences",
            ListSerializer(BackupTrackLyricsPreferenceDto.serializer()).descriptor,
            isOptional = true
        )
    }

    private val playEventsListSerializer = StreamingPlayEventListSerializer(
        maxPlayEvents = maxPlayEvents,
        checkCancellation = checkCancellation,
        onBatchReady = onBatchReady
    )
    private val playlistListSerializer = ListSerializer(BackupPlaylistDto.serializer())
    private val filterRuleListSerializer = ListSerializer(BackupFilterRuleDto.serializer())
    private val trackOverrideListSerializer = ListSerializer(BackupTrackOverrideDto.serializer())
    private val trackSortKeyListSerializer = ListSerializer(BackupTrackSortKeyDto.serializer())
    private val trackLyricsPreferenceListSerializer =
        ListSerializer(BackupTrackLyricsPreferenceDto.serializer())

    override fun serialize(encoder: Encoder, value: BackupImportHeader): Unit =
        throw UnsupportedOperationException("Streaming backup serializer only decodes")

    override fun deserialize(decoder: Decoder): BackupImportHeader {
        val composite = decoder.beginStructure(descriptor)
        var meta: BackupMetaDto? = null
        var playlists: List<BackupPlaylistDto> = emptyList()
        var filterRules: List<BackupFilterRuleDto> = emptyList()
        var trackOverrides: List<BackupTrackOverrideDto> = emptyList()
        var trackSortKeys: List<BackupTrackSortKeyDto> = emptyList()
        var userPreferences: BackupUserPreferencesDto? = null
        var trackLyricsPreferences: List<BackupTrackLyricsPreferenceDto> = emptyList()
        var sawKnownMember = false
        while (true) {
            checkCancellation()
            val index = composite.decodeElementIndex(descriptor)
            if (index == CompositeDecoder.DECODE_DONE) break
            if (index == CompositeDecoder.UNKNOWN_NAME) continue
            sawKnownMember = true
            when (index) {
                INDEX_META -> {
                    val decoded = composite.decodeSerializableElement(
                        descriptor,
                        index,
                        BackupMetaDto.serializer()
                    )
                    validateMeta(decoded)
                    requireMetaWithinLimits(decoded)
                    meta = decoded
                }
                INDEX_PLAY_EVENTS -> {
                    composite.decodeSerializableElement(
                        descriptor,
                        index,
                        playEventsListSerializer
                    )
                }
                INDEX_PLAYLISTS -> {
                    val decoded = composite.decodeSerializableElement(
                        descriptor,
                        index,
                        playlistListSerializer
                    )
                    checkPlaylistsLimits(
                        playlists = decoded,
                        maxTotalPlaylistEntries = maxTotalPlaylistEntries
                    )
                    playlists = decoded
                }
                INDEX_FILTER_RULES -> {
                    val decoded = composite.decodeSerializableElement(
                        descriptor,
                        index,
                        filterRuleListSerializer
                    )
                    requireFilterRulesWithinLimits(decoded)
                    filterRules = decoded
                }
                INDEX_TRACK_OVERRIDES -> {
                    val decoded = composite.decodeSerializableElement(
                        descriptor,
                        index,
                        trackOverrideListSerializer
                    )
                    requireTrackOverridesWithinLimits(decoded)
                    trackOverrides = decoded
                }
                INDEX_TRACK_SORT_KEYS -> {
                    val decoded = composite.decodeSerializableElement(
                        descriptor,
                        index,
                        trackSortKeyListSerializer
                    )
                    requireTrackSortKeysWithinLimits(decoded)
                    trackSortKeys = decoded
                }
                INDEX_USER_PREFERENCES -> {
                    val decoded = composite.decodeNullableSerializableElement(
                        descriptor,
                        index,
                        BackupUserPreferencesDto.serializer(),
                        null
                    )
                    decoded?.let(::requireUserPreferencesWithinLimits)
                    userPreferences = decoded
                }
                INDEX_TRACK_LYRICS_PREFERENCES -> {
                    val decoded = composite.decodeSerializableElement(
                        descriptor,
                        index,
                        trackLyricsPreferenceListSerializer
                    )
                    requireTrackLyricsPreferencesWithinLimits(decoded)
                    trackLyricsPreferences = decoded
                }
            }
        }
        composite.endStructure(descriptor)
        if (!sawKnownMember) {
            throw IOException("Backup document contains no recognized members")
        }
        val resolvedMeta = meta ?: BackupMetaDto()
        if (meta == null) {
            validateMeta(resolvedMeta)
            requireMetaWithinLimits(resolvedMeta)
        }
        return BackupImportHeader(
            meta = resolvedMeta,
            playlists = playlists,
            filterRules = filterRules,
            trackOverrides = trackOverrides,
            trackSortKeys = trackSortKeys,
            userPreferences = userPreferences,
            trackLyricsPreferences = trackLyricsPreferences
        )
    }
}

/**
 * Streams the `playEvents` array one element at a time. Every decoded event is checked against
 * [maxPlayEvents] and its character budget immediately and then pushed in small batches through
 * the non-suspending backpressured [onBatchReady] callback, keeping at most a few batches resident.
 */
private class StreamingPlayEventListSerializer(
    private val maxPlayEvents: Int,
    private val checkCancellation: () -> Unit,
    private val onBatchReady: (List<BackupPlayEventDto>) -> Unit
) : KSerializer<Unit> {
    private var totalEvents = 0L

    override val descriptor: SerialDescriptor =
        ListSerializer(BackupPlayEventDto.serializer()).descriptor

    override fun serialize(encoder: Encoder, value: Unit): Unit =
        throw UnsupportedOperationException("Streaming play events cannot be serialized")

    override fun deserialize(decoder: Decoder) {
        val composite = decoder.beginStructure(descriptor)
        var batch = ArrayList<BackupPlayEventDto>(STREAM_PLAY_EVENT_BATCH_SIZE)
        while (true) {
            checkCancellation()
            val elementIndex = composite.decodeElementIndex(descriptor)
            if (elementIndex == CompositeDecoder.DECODE_DONE) break
            if (elementIndex == CompositeDecoder.UNKNOWN_NAME) continue
            val event = composite.decodeSerializableElement(
                descriptor,
                elementIndex,
                BackupPlayEventDto.serializer()
            )
            totalEvents++
            if (totalEvents > maxPlayEvents) {
                throw IOException(
                    "Backup exceeds the supported maximum of $maxPlayEvents play events"
                )
            }
            requirePlayEventWithinLimits(event)
            batch.add(event)
            if (batch.size >= STREAM_PLAY_EVENT_BATCH_SIZE) {
                checkCancellation()
                onBatchReady(batch)
                batch = ArrayList(STREAM_PLAY_EVENT_BATCH_SIZE)
            }
        }
        composite.endStructure(descriptor)
        if (batch.isNotEmpty()) {
            checkCancellation()
            onBatchReady(batch)
        }
    }
}

/**
 * Rejects a document that carries no member at all.
 *
 * Every top-level member of a backup has a default, so decoding alone cannot tell `{}` from a real
 * backup and would otherwise "restore successfully" with an all-default document. Only the opening
 * brace and the insignificant whitespace around it are inspected - no value is tokenized - and the
 * bytes the decoder needs are pushed back unchanged. Whitespace that is dropped here is
 * insignificant outside a value, so the decoder sees an equivalent document.
 */
private fun guardAgainstDocumentWithoutMembers(stream: InputStream): InputStream {
    val input = PushbackInputStream(stream, GUARD_PUSHBACK_BYTES)
    val opening = input.readSignificantByte()
    if (opening != OPENING_BRACE) {
        if (opening >= 0) input.unread(opening)
        return input
    }
    val next = input.readSignificantByte()
    if (next == CLOSING_BRACE) throw IOException("Backup document has no members")
    if (next >= 0) input.unread(next)
    input.unread(opening)
    return input
}

private fun PushbackInputStream.readSignificantByte(): Int {
    while (true) {
        val value = read()
        if (value < 0) return value
        if (value != SPACE && value != TAB && value != LINE_FEED && value != CARRIAGE_RETURN) {
            return value
        }
    }
}

private const val GUARD_PUSHBACK_BYTES = 2
private const val OPENING_BRACE = '{'.code
private const val CLOSING_BRACE = '}'.code
private const val SPACE = ' '.code
private const val TAB = '\t'.code
private const val LINE_FEED = '\n'.code
private const val CARRIAGE_RETURN = '\r'.code

/**
 * Running character budget for one decoded value.
 *
 * The decoder never materializes raw JSON text, so the per-value caps apply to the decoded
 * characters of the value. Decoded text is never longer than the raw text it came from, so every
 * document the previous raw-text cap rejected is still rejected.
 */
private class ValueBudget(private val maxChars: Int) {
    private var used = 0L

    fun add(value: String) {
        used += value.length
        if (used > maxChars) throw IOException(VALUE_TOO_LARGE)
    }

    fun addAll(values: List<String>) {
        for (value in values) add(value)
    }
}

private fun requireMetaWithinLimits(meta: BackupMetaDto) {
    val metaBudget = ValueBudget(MAX_META_VALUE_CHARS)
    metaBudget.add(meta.format)
    metaBudget.add(meta.appVersion)
}

private fun requirePlayEventWithinLimits(event: BackupPlayEventDto) {
    val budget = ValueBudget(MAX_PLAY_EVENT_VALUE_CHARS)
    budget.add(event.eventUuid)
    budget.add(event.trackFingerprint)
    budget.add(event.semanticKey)
    budget.add(event.titleSnapshot)
    budget.add(event.albumKeySnapshot)
    budget.add(event.albumNameSnapshot)
    budget.addAll(event.artistsSnapshot)
    budget.add(event.endReason)
}

/**
 * Applies the playlist count, per-playlist entry count, cross-playlist total entry count and
 * playlist character budgets. Kept internal so tests can exercise the cross-playlist cap with
 * small limits without building millions of entries.
 */
internal fun checkPlaylistsLimits(
    playlists: List<BackupPlaylistDto>,
    maxPlaylists: Int = MAX_PLAYLISTS,
    maxPlaylistEntries: Int = MAX_PLAYLIST_ENTRIES,
    maxTotalPlaylistEntries: Int = MAX_TOTAL_PLAYLIST_ENTRIES
) {
    requireCollectionSize(playlists.size, maxPlaylists, "playlists")
    var totalEntries = 0L
    val playlistBudget = ValueBudget(MAX_COLLECTION_VALUE_CHARS)
    for (playlist in playlists) {
        requireCollectionSize(playlist.entries.size, maxPlaylistEntries, "playlist entries")
        totalEntries += playlist.entries.size
        if (totalEntries > maxTotalPlaylistEntries) {
            throw IOException(
                "Backup total playlist entries exceed the supported maximum of " +
                    maxTotalPlaylistEntries
            )
        }
        playlistBudget.add(playlist.playlistUuid)
        playlistBudget.add(playlist.name)
        for (entry in playlist.entries) {
            playlistBudget.add(entry.trackFingerprint)
            playlistBudget.add(entry.semanticKey)
            playlistBudget.add(entry.titleSnapshot)
            playlistBudget.add(entry.artistSnapshot)
        }
    }
}

private fun requireFilterRulesWithinLimits(rules: List<BackupFilterRuleDto>) {
    requireCollectionSize(rules.size, MAX_FILTER_RULES, "filter rules")
    val ruleBudget = ValueBudget(MAX_COLLECTION_VALUE_CHARS)
    for (rule in rules) {
        ruleBudget.add(rule.name)
        ruleBudget.add(rule.pattern)
        ruleBudget.add(rule.matchType)
        ruleBudget.add(rule.targetField)
    }
}

private fun requireTrackOverridesWithinLimits(overrides: List<BackupTrackOverrideDto>) {
    requireCollectionSize(overrides.size, MAX_TRACK_OVERRIDES, "track overrides")
    val overrideBudget = ValueBudget(MAX_COLLECTION_VALUE_CHARS)
    for (override in overrides) overrideBudget.add(override.trackFingerprint)
}

private fun requireTrackSortKeysWithinLimits(sortKeys: List<BackupTrackSortKeyDto>) {
    requireCollectionSize(sortKeys.size, MAX_TRACK_SORT_KEYS, "track sort keys")
    val sortKeyBudget = ValueBudget(MAX_COLLECTION_VALUE_CHARS)
    for (sortKey in sortKeys) {
        sortKeyBudget.add(sortKey.trackFingerprint)
        sortKeyBudget.add(sortKey.semanticKey)
        sortKeyBudget.add(sortKey.titleSortKey.orEmpty())
        sortKeyBudget.add(sortKey.artistSortKey.orEmpty())
    }
}

private fun requireUserPreferencesWithinLimits(preferences: BackupUserPreferencesDto) {
    val budget = ValueBudget(MAX_COLLECTION_VALUE_CHARS)
    budget.addAll(preferences.whitelistPaths)
    budget.add(preferences.artworkColorMode)
    budget.add(preferences.themeMode)
    budget.add(preferences.gridDensity)
    budget.add(preferences.trackSortField)
    budget.add(preferences.trackSortDirection)
    budget.add(preferences.albumSortField)
    budget.add(preferences.albumSortDirection)
    budget.add(preferences.artistSortField)
    budget.add(preferences.artistSortDirection)
    budget.add(preferences.playlistSortField)
    budget.add(preferences.playlistSortDirection)
}

private fun requireTrackLyricsPreferencesWithinLimits(
    preferences: List<BackupTrackLyricsPreferenceDto>
) {
    requireCollectionSize(
        preferences.size,
        MAX_TRACK_LYRICS_PREFERENCES,
        "track lyrics preferences"
    )
    val budget = ValueBudget(MAX_COLLECTION_VALUE_CHARS)
    for (preference in preferences) {
        budget.add(preference.trackFingerprint)
        budget.add(preference.semanticKey)
        budget.add(preference.selectionMode)
        budget.add(preference.selectedFileName.orEmpty())
    }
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
