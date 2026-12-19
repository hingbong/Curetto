package app.curetto.mcpbridge.mcp

import app.curetto.mcpbridge.data.McpLogBus
import app.curetto.mcpbridge.data.SortKeyIpcGateway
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
 * - Mandatory `server/discover` RPC (replaces the retired `initialize` handshake).
 * - Request-level `params._meta` version validation (`io.modelcontextprotocol/protocolVersion`).
 * - Single-request JSON-RPC dispatch only (batch arrays are rejected with `-32600`).
 * - `ping`, `tools/list`, and `tools/call` forwarding to the main Curetto app through
 *   [SortKeyIpcGateway].
 * - Optional transport header alignment verification for `Mcp-Method` and `Mcp-Name`.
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
        mcpNameHeader: String? = null
    ): McpDispatchResponse {
        val root = try {
            json.parseToJsonElement(body)
        } catch (e: Exception) {
            return errorResponse(null, -32700, "Parse error")
        }
        return when (root) {
            is JsonObject -> {
                val response = handleObject(root, mcpMethodHeader, mcpNameHeader)
                if (response == null) {
                    McpDispatchResponse(202, null)
                } else {
                    McpDispatchResponse(200, response.toString())
                }
            }
            // MCP 2026-07-28 removes JSON-RPC batching.
            is JsonArray -> errorResponse(null, -32600, "Batch requests are not supported")
            else -> errorResponse(null, -32600, "Invalid Request")
        }
    }

    private fun handleObject(
        obj: JsonObject,
        mcpMethodHeader: String?,
        mcpNameHeader: String?
    ): JsonObject? {
        if (obj["jsonrpc"].primitiveContent() != "2.0") {
            return errorBody(null, -32600, "Invalid Request")
        }
        val id = obj["id"]
        val isNotification = id == null || id is JsonNull
        val method = obj["method"].primitiveContent()
        if (method.isNullOrBlank()) {
            return if (isNotification) null else errorBody(id, -32600, "Invalid Request")
        }
        if (mcpMethodHeader != null && mcpMethodHeader != method) {
            return errorBody(id, -32600, "Mcp-Method header does not match JSON-RPC method")
        }
        val params = obj["params"] as? JsonObject
        val metaError = validateMeta(params)
        if (metaError != null) {
            return if (isNotification) null else errorBody(id, -32602, metaError)
        }
        if (isNotification) return null
        return when (method) {
            METHOD_SERVER_DISCOVER -> successBody(id, discoverResult())
            METHOD_PING -> successBody(id, JsonObject(emptyMap()))
            METHOD_TOOLS_LIST -> successBody(id, toolsListResult())
            METHOD_TOOLS_CALL -> {
                val toolName = params?.get("name").primitiveContent()
                if (mcpNameHeader != null && mcpNameHeader != toolName) {
                    return errorBody(
                        id,
                        -32600,
                        "Mcp-Name header does not match requested tool name"
                    )
                }
                when (val outcome = callTool(params)) {
                    is ToolCallOutcome.Result -> successBody(id, outcome.value)
                    is ToolCallOutcome.ProtocolError ->
                        errorBody(id, outcome.code, outcome.message)
                }
            }
            else -> errorBody(id, -32601, "Method not found: $method")
        }
    }

    private fun validateMeta(params: JsonObject?): String? {
        val meta = params?.get("_meta") as? JsonObject ?: return null
        val requestedVersion = meta[META_PROTOCOL_VERSION].primitiveContent()
        if (requestedVersion != null && requestedVersion != PROTOCOL_VERSION) {
            return "Unsupported protocol version: $requestedVersion (expected $PROTOCOL_VERSION)"
        }
        val clientCapabilities = meta[META_CLIENT_CAPABILITIES]
        if (clientCapabilities != null && clientCapabilities !is JsonObject) {
            return "Invalid $META_CLIENT_CAPABILITIES: expected object"
        }
        return null
    }

    private fun discoverResult(): JsonObject = buildJsonObject {
        put(
            "supportedProtocolVersions",
            buildJsonArray {
                add(JsonPrimitive(PROTOCOL_VERSION))
            }
        )
        put("protocolVersion", PROTOCOL_VERSION)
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
            "serverInfo",
            buildJsonObject {
                put("name", "curetto-sortkey-bridge")
                put("version", "1.0.0")
            }
        )
        put(
            "instructions",
            "Use get_missing_sort_keys to page through tracks that need sort keys. " +
                "Provide accurate official full-width Katakana readings for Japanese " +
                "titles containing Kanji (including anime/game ateji, e.g. " +
                "「涙×」->「ナミダジャナイ」). Skip pure English or already-kana titles. " +
                "Batch updates via upsert_sort_keys using trackFingerprint and " +
                "titleSortKey and/or artistSortKey."
        )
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
                            "List tracks missing sort keys with pagination (includes title, " +
                                "artists, album, fileName, currentSortKey, and " +
                                "currentArtistSortKey). Set includeAlreadySorted=true to " +
                                "inspect the full library."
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
                            "Search visible library tracks by title, album, fileName, or " +
                                "artist (returns up to 30 tracks with current sort keys)."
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
                            "Persist track sort keys and sync them to the Curetto library " +
                                "(matches trackFingerprint first, falling back to " +
                                "semanticKey). Use official full-width Katakana for " +
                                "Japanese Kanji/ateji (e.g. 「涙×」->「ナミダジャナイ」); do " +
                                "not transliterate pure English titles."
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
                                            put("description", "Sort-key entries to upsert")
                                            put("items", upsertItemSchema())
                                        }
                                    )
                                },
                                required = listOf("items")
                            )
                        )
                    }
                )
            }
        )
    }

    private fun upsertItemSchema(): JsonObject = objectSchema(
        properties = buildJsonObject {
            put("trackFingerprint", stringProperty("Track audio fingerprint"))
            put("semanticKey", stringProperty("Track semantic key (optional fallback match)"))
            put(
                "titleSortKey",
                stringProperty(
                    "Title sort key, e.g. full-width Katakana reading; updates " +
                        "independently of artistSortKey, at least one required"
                )
            )
            put(
                "artistSortKey",
                stringProperty(
                    "Artist sort key, optional; updates independently of titleSortKey, " +
                        "at least one required"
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

    private fun toolResult(text: String, isError: Boolean): JsonElement {
        val payload = McpToolCallResult(
            content = listOf(McpContent(type = "text", text = text)),
            isError = if (isError) true else null
        )
        return json.encodeToJsonElement(McpToolCallResult.serializer(), payload)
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

    private fun successBody(id: JsonElement?, result: JsonElement): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonNull)
        put("result", result)
    }

    private fun errorResponse(id: JsonElement?, code: Int, message: String): McpDispatchResponse =
        McpDispatchResponse(
            statusCode = 200,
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
        data class Result(val value: JsonElement) : ToolCallOutcome

        data class ProtocolError(val code: Int, val message: String) : ToolCallOutcome
    }

    companion object {
        const val PROTOCOL_VERSION = "2026-07-28"
        const val METHOD_SERVER_DISCOVER = "server/discover"
        const val METHOD_PING = "ping"
        const val METHOD_TOOLS_LIST = "tools/list"
        const val METHOD_TOOLS_CALL = "tools/call"
        const val TOOL_GET_MISSING_SORT_KEYS = "get_missing_sort_keys"
        const val TOOL_SEARCH_TRACKS = "search_tracks"
        const val TOOL_UPSERT_SORT_KEYS = "upsert_sort_keys"
        const val META_PROTOCOL_VERSION = "io.modelcontextprotocol/protocolVersion"
        const val META_CLIENT_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities"
        const val MAX_UPSERT_ITEMS = 200
        private const val DEFAULT_LIMIT = 50
        private const val INVALID_UPSERT_ITEM_MESSAGE =
            "each item requires trackFingerprint and at least one of " +
                "titleSortKey or artistSortKey"
    }
}
