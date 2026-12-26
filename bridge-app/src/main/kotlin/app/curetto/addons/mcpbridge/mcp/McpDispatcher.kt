package app.curetto.addons.mcpbridge.mcp

import app.curetto.addons.mcpbridge.data.McpLogBus
import app.curetto.addons.mcpbridge.data.SortKeyIpcGateway
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Stateless JSON-RPC 2.0 / MCP (2026-07-28) dispatcher for Streamable HTTP.
 *
 * Implements the sessionless MCP 2026-07-28 specification:
 * - `server/discover` exposes the supported protocol version, capabilities, and cache hints.
 * - Every request carries `_meta` protocol version and client capabilities; the transport
 *   mirrors the version and method in `MCP-Protocol-Version`, `Mcp-Method`, and (for
 *   `tools/call`) `Mcp-Name` headers.
 * - Protocol and header validation failures use the MCP error codes `-32020` (Header
 *   mismatch), `-32022` (Unsupported protocol version), and HTTP `404` for unknown methods.
 * - Single-request JSON-RPC dispatch only (batch arrays are rejected with `-32600`).
 * - `tools/list` and `tools/call` forward to the main Curetto app through [SortKeyIpcGateway].
 */
class McpDispatcher(private val ipcClient: SortKeyIpcGateway) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun handle(
        body: String,
        mcpMethodHeader: String? = null,
        mcpNameHeader: String? = null,
        protocolVersionHeader: String? = null
    ): McpDispatchResponse {
        val root = try {
            json.parseToJsonElement(body)
        } catch (e: Exception) {
            return errorResponse(null, -32700, "Parse error")
        }
        return when (root) {
            is JsonObject -> handleObject(
                obj = root,
                mcpMethodHeader = mcpMethodHeader,
                mcpNameHeader = mcpNameHeader,
                protocolVersionHeader = protocolVersionHeader
            )
            // MCP 2026-07-28 removes JSON-RPC batching.
            is JsonArray -> errorResponse(null, -32600, "Batch requests are not supported")
            else -> errorResponse(null, -32600, "Invalid Request")
        }
    }

    private fun handleObject(
        obj: JsonObject,
        mcpMethodHeader: String?,
        mcpNameHeader: String?,
        protocolVersionHeader: String?
    ): McpDispatchResponse {
        if (obj["jsonrpc"].primitiveContent() != "2.0") {
            return errorResponse(null, -32600, "Invalid Request")
        }
        val id = obj["id"]
        val isNotification = id == null || id is JsonNull
        val method = obj["method"].primitiveContent()
        if (method.isNullOrBlank()) {
            return if (isNotification) {
                McpDispatchResponse(202, null)
            } else {
                errorResponse(id, -32600, "Invalid Request")
            }
        }
        if (isNotification) return McpDispatchResponse(202, null)

        val methodHeader = mcpMethodHeader?.trim().orEmpty()
        if (methodHeader.isEmpty() || methodHeader != method) {
            return headerMismatch(
                id,
                "Mcp-Method header does not match JSON-RPC method"
            )
        }
        val params = obj["params"] as? JsonObject
            ?: return errorResponse(id, -32602, "params must be an object")
        val meta = params["_meta"] as? JsonObject
            ?: return headerMismatch(
                id,
                "Missing params._meta; MCP-Protocol-Version cannot be validated"
            )
        val bodyProtocolVersion = meta[META_PROTOCOL_VERSION].primitiveContent()
        val headerProtocolVersion = protocolVersionHeader?.trim().orEmpty()
        if (
            headerProtocolVersion.isEmpty() ||
            bodyProtocolVersion.isNullOrBlank() ||
            headerProtocolVersion != bodyProtocolVersion
        ) {
            return headerMismatch(
                id,
                "MCP-Protocol-Version header does not match " +
                    "params._meta[$META_PROTOCOL_VERSION]"
            )
        }
        if (bodyProtocolVersion != PROTOCOL_VERSION) {
            return unsupportedProtocolVersion(id, bodyProtocolVersion)
        }
        if (meta[META_CLIENT_CAPABILITIES] !is JsonObject) {
            return errorResponse(
                id,
                -32602,
                "Missing required $META_CLIENT_CAPABILITIES in params._meta"
            )
        }
        if (method == METHOD_TOOLS_CALL) {
            val toolName = params["name"].primitiveContent()
            val nameHeader = mcpNameHeader?.trim().orEmpty()
            if (nameHeader.isEmpty() || nameHeader != toolName) {
                return headerMismatch(
                    id,
                    "Mcp-Name header does not match requested tool name"
                )
            }
        }
        return when (method) {
            METHOD_SERVER_DISCOVER -> successResponse(id, discoverResult())
            METHOD_TOOLS_LIST -> successResponse(id, toolsListResult())
            METHOD_TOOLS_CALL -> {
                when (val outcome = callTool(params)) {
                    is ToolCallOutcome.Result -> successResponse(id, outcome.value)
                    is ToolCallOutcome.ProtocolError ->
                        errorResponse(id, outcome.code, outcome.message, statusCode = 200)
                }
            }
            else -> errorResponse(id, -32601, "Method not found: $method", statusCode = 404)
        }
    }

    private fun discoverResult(): JsonObject = buildJsonObject {
        put(
            "supportedVersions",
            buildJsonArray {
                add(JsonPrimitive(PROTOCOL_VERSION))
            }
        )
        put(
            "capabilities",
            buildJsonObject {
                put(
                    "tools",
                    buildJsonObject {
                        put("listChanged", false)
                    }
                )
            }
        )
        put(
            "instructions",
            """
                Use get_missing_sort_keys to page through tracks missing a title sort
                key; upsert each with trackFingerprint and a non-blank titleSortKey
                (artistSortKey is optional and does not clear missing state). Provide
                accurate official full-width Katakana readings for Japanese Kanji/ateji
                (e.g. 「涙×」->「ナミダジャナイ」); skip pure English or already-kana
                titles. Query playback statistics for a time range with
                get_playback_stats.
            """.trimIndent().replace("\n", " ")
        )
        put("ttlMs", JsonPrimitive(CACHE_TTL_MS))
        put("cacheScope", CACHE_SCOPE_PUBLIC)
    }

    private fun toolsListResult(): JsonObject = buildJsonObject {
        put(
            "tools",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("name", TOOL_GET_MISSING_SORT_KEYS)
                        put(
                            "description",
                            """
                                List tracks missing a title sort key with pagination:
                                visible tracks (unless includeExcluded=true) where
                                needsSortKey=true or currentSortKey is null/empty,
                                usually Kanji titles without a reading. Items include
                                trackFingerprint, currentSortKey, and
                                currentArtistSortKey. Upsert a non-blank titleSortKey to
                                clear missing state; artistSortKey alone does not. Set
                                includeAlreadySorted=true to list all tracks.
                            """.trimIndent().replace("\n", " ")
                        )
                        put(
                            "inputSchema",
                            objectSchema(
                                properties = buildJsonObject {
                                    put(
                                        "limit",
                                        integerProperty(
                                            description = "Page size, default 50, max 200",
                                            defaultValue = 50,
                                            minimum = 1,
                                            maximum = 200
                                        )
                                    )
                                    put(
                                        "offset",
                                        integerProperty(
                                            description = "Pagination offset, default 0",
                                            defaultValue = 0,
                                            minimum = 0,
                                            maximum = null
                                        )
                                    )
                                    put(
                                        "includeAlreadySorted",
                                        booleanProperty(
                                            description = "When true, include tracks that " +
                                                "already have sort keys",
                                            defaultValue = false
                                        )
                                    )
                                    put(
                                        "includeExcluded",
                                        booleanProperty(
                                            description = "When true, include hidden/excluded " +
                                                "tracks (default only visible tracks)",
                                            defaultValue = false
                                        )
                                    )
                                }
                            )
                        )
                    }
                )
                add(
                    buildJsonObject {
                        put("name", TOOL_SEARCH_TRACKS)
                        put(
                            "description",
                            """
                                Search visible tracks by title, album, fileName, or artist;
                                returns up to 30 matches with their current sort keys.
                            """.trimIndent().replace("\n", " ")
                        )
                        put(
                            "inputSchema",
                            objectSchema(
                                properties = buildJsonObject {
                                    put("query", stringProperty("Search keyword"))
                                },
                                required = listOf("query")
                            )
                        )
                    }
                )
                add(
                    buildJsonObject {
                        put("name", TOOL_UPSERT_SORT_KEYS)
                        put(
                            "description",
                            """
                                Persist sort keys and sync them to the library (matches
                                trackFingerprint first, then semanticKey). Provide a
                                non-blank titleSortKey to clear missing state;
                                artistSortKey is optional. Use official full-width
                                Katakana for Japanese Kanji/ateji
                                (e.g. 「涙×」->「ナミダジャナイ」); do not transliterate
                                pure English titles.
                            """.trimIndent().replace("\n", " ")
                        )
                        put(
                            "inputSchema",
                            objectSchema(
                                properties = buildJsonObject {
                                    put(
                                        "items",
                                        buildJsonObject {
                                            put("type", "array")
                                            put("minItems", 1)
                                            put("maxItems", MAX_UPSERT_ITEMS)
                                            put(
                                                "description",
                                                """
                                                    Each item requires trackFingerprint and
                                                    a non-blank titleSortKey and/or
                                                    artistSortKey
                                                """.trimIndent().replace("\n", " ")
                                            )
                                            put("items", upsertItemSchema())
                                        }
                                    )
                                },
                                required = listOf("items")
                            )
                        )
                    }
                )
                add(
                    buildJsonObject {
                        put("name", TOOL_GET_PLAYBACK_STATS)
                        put(
                            "description",
                            """
                                Query playback stats for a local date range
                                (startDate/endDate) or Unix epoch-ms range
                                (startMs/endMs); provide exactly one pair. Returns
                                totals, top tracks, top artists, top albums, and an
                                optional daily breakdown.
                            """.trimIndent().replace("\n", " ")
                        )
                        put(
                            "inputSchema",
                            objectSchema(
                                properties = buildJsonObject {
                                    put(
                                        "startDate",
                                        stringProperty(
                                            "Inclusive start date (YYYY-MM-DD, local device " +
                                                "timezone); pair with endDate"
                                        )
                                    )
                                    put(
                                        "endDate",
                                        stringProperty(
                                            "Inclusive end date (YYYY-MM-DD, local device " +
                                                "timezone); pair with startDate"
                                        )
                                    )
                                    put(
                                        "startMs",
                                        optionalIntegerProperty(
                                            "Inclusive start Unix epoch milliseconds; " +
                                                "pair with endMs"
                                        )
                                    )
                                    put(
                                        "endMs",
                                        optionalIntegerProperty(
                                            "Inclusive end Unix epoch milliseconds; " +
                                                "pair with startMs"
                                        )
                                    )
                                    put(
                                        "topLimit",
                                        integerProperty(
                                            description = "Number of top tracks/artists/" +
                                                "albums to return, default 10, max 50",
                                            defaultValue = DEFAULT_TOP_LIMIT,
                                            minimum = 1,
                                            maximum = MAX_TOP_LIMIT
                                        )
                                    )
                                    put(
                                        "includeDaily",
                                        booleanProperty(
                                            description = "When true, include a per-day " +
                                                "summary array named daily",
                                            defaultValue = false
                                        )
                                    )
                                },
                                required = emptyList()
                            )
                        )
                    }
                )
            }
        )
        put("ttlMs", JsonPrimitive(CACHE_TTL_MS))
        put("cacheScope", CACHE_SCOPE_PUBLIC)
    }

    private fun upsertItemSchema(): JsonObject = objectSchema(
        properties = buildJsonObject {
            put("trackFingerprint", stringProperty("Track audio fingerprint"))
            put("semanticKey", stringProperty("Track semantic key (optional fallback match)"))
            put(
                "titleSortKey",
                stringProperty(
                    "Title sort key (e.g. full-width Katakana reading); non-blank " +
                        "clears missing state"
                )
            )
            put(
                "artistSortKey",
                stringProperty(
                    "Artist sort key (optional); does not clear missing state"
                )
            )
        },
        required = listOf("trackFingerprint")
    )

    private fun objectSchema(
        properties: JsonObject,
        required: List<String> = emptyList()
    ): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", properties)
        if (required.isNotEmpty()) {
            put("required", JsonArray(required.map { JsonPrimitive(it) }))
        }
        put("additionalProperties", false)
    }

    private fun stringProperty(description: String): JsonObject = buildJsonObject {
        put("type", "string")
        put("description", description)
    }

    private fun booleanProperty(description: String, defaultValue: Boolean): JsonObject =
        buildJsonObject {
            put("type", "boolean")
            put("description", description)
            put("default", defaultValue)
        }

    private fun integerProperty(
        description: String,
        defaultValue: Int,
        minimum: Int,
        maximum: Int?
    ): JsonObject = buildJsonObject {
        put("type", "integer")
        put("description", description)
        put("default", defaultValue)
        put("minimum", minimum)
        if (maximum != null) put("maximum", maximum)
    }

    private fun optionalIntegerProperty(description: String): JsonObject = buildJsonObject {
        put("type", "integer")
        put("description", description)
    }

    private fun callTool(params: JsonObject?): ToolCallOutcome {
        if (params == null) {
            return ToolCallOutcome.ProtocolError(-32602, "Missing tool parameters")
        }
        val name = params["name"].primitiveContent()
            ?: return ToolCallOutcome.ProtocolError(-32602, "Missing tool name")
        val arguments = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        return when (name) {
            TOOL_GET_MISSING_SORT_KEYS -> callGetMissingSortKeys(arguments)
            TOOL_SEARCH_TRACKS -> callSearchTracks(arguments)
            TOOL_UPSERT_SORT_KEYS -> callUpsertSortKeys(arguments)
            TOOL_GET_PLAYBACK_STATS -> callGetPlaybackStats(arguments)
            else -> ToolCallOutcome.ProtocolError(-32602, "Unknown tool: $name")
        }
    }

    private fun callGetMissingSortKeys(arguments: JsonObject): ToolCallOutcome {
        val limit = arguments["limit"].primitiveContent()?.toIntOrNull()
            ?.coerceIn(1, 200) ?: DEFAULT_LIMIT
        val offset = arguments["offset"].primitiveContent()?.toIntOrNull()
            ?.coerceAtLeast(0) ?: 0
        val includeAlreadySorted = arguments["includeAlreadySorted"].primitiveContent()
            ?.toBooleanStrictOrNull() ?: false
        val includeExcluded = arguments["includeExcluded"].primitiveContent()
            ?.toBooleanStrictOrNull() ?: false
        val result = ipcClient.getMissingSortKeys(
            limit,
            offset,
            includeAlreadySorted,
            includeExcluded
        )
        return result.fold(
            onSuccess = { jsonText ->
                McpLogBus.record(
                    toolName = TOOL_GET_MISSING_SORT_KEYS,
                    summary = missingSummary(jsonText)
                )
                ToolCallOutcome.Result(toolResult(jsonText, isError = false))
            },
            onFailure = { error ->
                val message = error.message ?: error.javaClass.simpleName
                McpLogBus.record(
                    toolName = TOOL_GET_MISSING_SORT_KEYS,
                    summary = message,
                    isError = true
                )
                ToolCallOutcome.Result(toolResult(message, isError = true))
            }
        )
    }

    private fun callSearchTracks(arguments: JsonObject): ToolCallOutcome {
        val query = arguments["query"].primitiveContent()
            ?: return ToolCallOutcome.ProtocolError(-32602, "query is required")
        return ipcClient.searchTracks(query).fold(
            onSuccess = { jsonText ->
                McpLogBus.record(
                    toolName = TOOL_SEARCH_TRACKS,
                    summary = "Search \"${query.take(30)}\""
                )
                ToolCallOutcome.Result(toolResult(jsonText, isError = false))
            },
            onFailure = { error ->
                val message = error.message ?: error.javaClass.simpleName
                McpLogBus.record(
                    toolName = TOOL_SEARCH_TRACKS,
                    summary = message,
                    isError = true
                )
                ToolCallOutcome.Result(toolResult(message, isError = true))
            }
        )
    }

    private fun callUpsertSortKeys(arguments: JsonObject): ToolCallOutcome {
        val items = arguments["items"] as? JsonArray
            ?: return ToolCallOutcome.ProtocolError(-32602, "items is required")
        if (items.isEmpty()) {
            return ToolCallOutcome.ProtocolError(-32602, "items must not be empty")
        }
        if (items.size > MAX_UPSERT_ITEMS) {
            return ToolCallOutcome.ProtocolError(
                -32602,
                "items exceeds maximum batch size of $MAX_UPSERT_ITEMS"
            )
        }
        for (element in items) {
            val item = element as? JsonObject
            if (item == null || !isValidUpsertItem(item)) {
                return ToolCallOutcome.ProtocolError(-32602, INVALID_UPSERT_ITEM_MESSAGE)
            }
        }
        return ipcClient.upsertSortKeys(items.toString()).fold(
            onSuccess = { jsonText ->
                val counts = parseUpsertCounts(jsonText)
                val updated = counts?.first ?: 0
                val notFound = counts?.second ?: 0
                McpLogBus.record(
                    toolName = TOOL_UPSERT_SORT_KEYS,
                    summary = "Updated $updated, not found $notFound",
                    updatedCount = updated
                )
                ToolCallOutcome.Result(toolResult(jsonText, isError = false))
            },
            onFailure = { error ->
                val message = error.message ?: error.javaClass.simpleName
                McpLogBus.record(
                    toolName = TOOL_UPSERT_SORT_KEYS,
                    summary = message,
                    isError = true
                )
                ToolCallOutcome.Result(toolResult(message, isError = true))
            }
        )
    }

    private fun isValidUpsertItem(item: JsonObject): Boolean {
        val fingerprint = item["trackFingerprint"].primitiveContent()
        val titleSortKey = item["titleSortKey"].primitiveContent()
        val artistSortKey = item["artistSortKey"].primitiveContent()
        val hasSortKey = !titleSortKey.isNullOrBlank() || !artistSortKey.isNullOrBlank()
        return !fingerprint.isNullOrBlank() && hasSortKey
    }

    private fun callGetPlaybackStats(arguments: JsonObject): ToolCallOutcome {
        val startDateRaw = arguments["startDate"].primitiveContent()
        val endDateRaw = arguments["endDate"].primitiveContent()
        val startMsRaw = arguments["startMs"].primitiveContent()
        val endMsRaw = arguments["endMs"].primitiveContent()
        val hasDateRange = startDateRaw != null || endDateRaw != null
        val hasMsRange = startMsRaw != null || endMsRaw != null
        if (!hasDateRange && !hasMsRange) {
            return ToolCallOutcome.ProtocolError(
                -32602,
                "Provide either startDate/endDate or startMs/endMs"
            )
        }
        if (hasDateRange && hasMsRange) {
            return ToolCallOutcome.ProtocolError(
                -32602,
                "Provide only one of date range or millisecond range"
            )
        }
        val startDate: String?
        val endDate: String?
        val startMs: Long?
        val endMs: Long?
        val rangeLabel: String
        if (hasDateRange) {
            if (startDateRaw == null || endDateRaw == null) {
                return ToolCallOutcome.ProtocolError(
                    -32602,
                    "Both startDate and endDate are required"
                )
            }
            val parsedStart = parseIsoDateOrNull(startDateRaw)
                ?: return ToolCallOutcome.ProtocolError(
                    -32602,
                    "startDate must be a valid YYYY-MM-DD date"
                )
            val parsedEnd = parseIsoDateOrNull(endDateRaw)
                ?: return ToolCallOutcome.ProtocolError(
                    -32602,
                    "endDate must be a valid YYYY-MM-DD date"
                )
            if (parsedStart.isAfter(parsedEnd)) {
                return ToolCallOutcome.ProtocolError(
                    -32602,
                    "startDate must not be after endDate"
                )
            }
            startDate = startDateRaw
            endDate = endDateRaw
            startMs = null
            endMs = null
            rangeLabel = "$startDateRaw..$endDateRaw"
        } else {
            if (startMsRaw == null || endMsRaw == null) {
                return ToolCallOutcome.ProtocolError(
                    -32602,
                    "Both startMs and endMs are required"
                )
            }
            val parsedStartMs = startMsRaw.toLongOrNull()
                ?: return ToolCallOutcome.ProtocolError(
                    -32602,
                    "startMs must be an integer epoch millisecond value"
                )
            val parsedEndMs = endMsRaw.toLongOrNull()
                ?: return ToolCallOutcome.ProtocolError(
                    -32602,
                    "endMs must be an integer epoch millisecond value"
                )
            if (parsedStartMs > parsedEndMs) {
                return ToolCallOutcome.ProtocolError(
                    -32602,
                    "startMs must not be greater than endMs"
                )
            }
            startDate = null
            endDate = null
            startMs = parsedStartMs
            endMs = parsedEndMs
            rangeLabel = "$startMsRaw..$endMsRaw"
        }
        val topLimit = arguments["topLimit"].primitiveContent()?.toIntOrNull()
            ?.coerceIn(1, MAX_TOP_LIMIT) ?: DEFAULT_TOP_LIMIT
        val includeDaily = arguments["includeDaily"].primitiveContent()
            ?.toBooleanStrictOrNull() ?: false
        return ipcClient.getPlaybackStats(
            startDate = startDate,
            endDate = endDate,
            startMs = startMs,
            endMs = endMs,
            topLimit = topLimit,
            includeDaily = includeDaily
        ).fold(
            onSuccess = { jsonText ->
                val errorMessage = playbackErrorSummary(jsonText)
                if (errorMessage != null) {
                    McpLogBus.record(
                        toolName = TOOL_GET_PLAYBACK_STATS,
                        summary = errorMessage,
                        isError = true
                    )
                    ToolCallOutcome.Result(toolResult(errorMessage, isError = true))
                } else {
                    McpLogBus.record(
                        toolName = TOOL_GET_PLAYBACK_STATS,
                        summary = statsSummary(rangeLabel, jsonText)
                    )
                    ToolCallOutcome.Result(toolResult(jsonText, isError = false))
                }
            },
            onFailure = { error ->
                val message = error.message ?: error.javaClass.simpleName
                McpLogBus.record(
                    toolName = TOOL_GET_PLAYBACK_STATS,
                    summary = message,
                    isError = true
                )
                ToolCallOutcome.Result(toolResult(message, isError = true))
            }
        )
    }

    private fun parseIsoDateOrNull(value: String): LocalDate? {
        if (!DATE_PATTERN.matches(value)) return null
        return try {
            LocalDate.parse(value)
        } catch (e: DateTimeParseException) {
            null
        }
    }

    private fun playbackErrorSummary(text: String): String? = runCatching {
        val obj = json.parseToJsonElement(text) as? JsonObject
        val errorElement = obj?.get("error") ?: return@runCatching null
        errorElement.primitiveContent()?.takeIf { it.isNotBlank() } ?: "Playback stats error"
    }.getOrNull()

    private fun statsSummary(rangeLabel: String, text: String): String = runCatching {
        val obj = json.parseToJsonElement(text) as JsonObject
        val totalPlays = obj["totalValidPlays"].primitiveContent()
        if (totalPlays == null) {
            "Stats $rangeLabel"
        } else {
            "Stats $rangeLabel ($totalPlays plays)"
        }
    }.getOrDefault("Stats $rangeLabel")

    private fun toolResult(text: String, isError: Boolean): JsonObject = buildJsonObject {
        put(
            "content",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("type", "text")
                        put("text", text)
                    }
                )
            }
        )
        if (isError) put("isError", true)
    }

    private fun missingSummary(text: String): String = runCatching {
        val obj = json.parseToJsonElement(text) as JsonObject
        val total = obj["totalMissing"].primitiveContent() ?: "?"
        val returned = (obj["items"] as? JsonArray)?.size ?: 0
        val hasMore = obj["hasMore"].primitiveContent()?.toBooleanStrictOrNull()
        val pagination = when (hasMore) {
            true -> ", more remaining"
            false -> ", all returned"
            null -> ""
        }
        "Missing $total, returned $returned$pagination"
    }.getOrDefault("Loaded missing sort keys")

    private fun parseUpsertCounts(text: String): Pair<Int, Int>? = runCatching {
        val obj = json.parseToJsonElement(text) as JsonObject
        val updated = obj["updatedCount"].primitiveContent()?.toIntOrNull() ?: 0
        val notFound = obj["notFoundCount"].primitiveContent()?.toIntOrNull() ?: 0
        updated to notFound
    }.getOrNull()

    private fun successResponse(id: JsonElement?, result: JsonObject): McpDispatchResponse =
        McpDispatchResponse(200, successBody(id, result).toString())

    private fun successBody(id: JsonElement?, result: JsonObject): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonNull)
        put(
            "result",
            buildJsonObject {
                put("resultType", RESULT_TYPE_COMPLETE)
                result.forEach { (key, value) -> put(key, value) }
                put("_meta", serverMeta())
            }
        )
    }

    private fun headerMismatch(id: JsonElement?, message: String): McpDispatchResponse =
        errorResponse(id, ERROR_CODE_HEADER_MISMATCH, message, statusCode = 400)

    private fun unsupportedProtocolVersion(
        id: JsonElement?,
        requested: String
    ): McpDispatchResponse {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id ?: JsonNull)
            put(
                "error",
                buildJsonObject {
                    put("code", ERROR_CODE_UNSUPPORTED_PROTOCOL_VERSION)
                    put("message", "Unsupported protocol version")
                    put(
                        "data",
                        buildJsonObject {
                            put(
                                "supported",
                                buildJsonArray {
                                    add(JsonPrimitive(PROTOCOL_VERSION))
                                }
                            )
                            put("requested", requested)
                        }
                    )
                }
            )
        }
        return McpDispatchResponse(400, body.toString())
    }

    private fun serverMeta(): JsonObject = buildJsonObject {
        put(
            "io.modelcontextprotocol/serverInfo",
            buildJsonObject {
                put("name", SERVER_NAME)
                put("version", SERVER_VERSION)
            }
        )
    }

    private fun errorResponse(
        id: JsonElement?,
        code: Int,
        message: String,
        statusCode: Int = 400
    ): McpDispatchResponse = McpDispatchResponse(
        statusCode = statusCode,
        body = errorBody(id, code, message).toString()
    )

    private fun errorBody(id: JsonElement?, code: Int, message: String): JsonObject =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id ?: JsonNull)
            put(
                "error",
                buildJsonObject {
                    put("code", code)
                    put("message", message)
                }
            )
        }

    private fun JsonElement?.primitiveContent(): String? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.contentOrNull
    }

    private sealed interface ToolCallOutcome {
        data class Result(val value: JsonObject) : ToolCallOutcome

        data class ProtocolError(val code: Int, val message: String) : ToolCallOutcome
    }

    companion object {
        const val PROTOCOL_VERSION = "2026-07-28"
        const val METHOD_SERVER_DISCOVER = "server/discover"
        const val METHOD_TOOLS_LIST = "tools/list"
        const val METHOD_TOOLS_CALL = "tools/call"
        const val TOOL_GET_MISSING_SORT_KEYS = "get_missing_sort_keys"
        const val TOOL_SEARCH_TRACKS = "search_tracks"
        const val TOOL_UPSERT_SORT_KEYS = "upsert_sort_keys"
        const val TOOL_GET_PLAYBACK_STATS = "get_playback_stats"
        const val META_PROTOCOL_VERSION = "io.modelcontextprotocol/protocolVersion"
        const val META_CLIENT_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities"
        const val RESULT_TYPE_COMPLETE = "complete"
        const val CACHE_TTL_MS = 3_600_000L
        const val CACHE_SCOPE_PUBLIC = "public"
        const val ERROR_CODE_HEADER_MISMATCH = -32020
        const val ERROR_CODE_UNSUPPORTED_PROTOCOL_VERSION = -32022
        const val MAX_UPSERT_ITEMS = 200
        private const val SERVER_NAME = "curetto-sortkey-bridge"
        private const val SERVER_VERSION = "1.0.0"
        private const val DEFAULT_LIMIT = 50
        private const val DEFAULT_TOP_LIMIT = 10
        private const val MAX_TOP_LIMIT = 50
        private val DATE_PATTERN = Regex("""\d{4}-\d{2}-\d{2}""")
        private const val INVALID_UPSERT_ITEM_MESSAGE =
            "each item requires trackFingerprint and at least one of " +
                "titleSortKey or artistSortKey"
    }
}
