package app.curetto.addons.mcpbridge.mcp

import app.curetto.addons.mcpbridge.data.McpLogBus
import app.curetto.addons.mcpbridge.data.SortKeyIpcGateway
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class McpDispatcherTest {
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var gateway: FakeGateway
    private lateinit var dispatcher: McpDispatcher

    @Before
    fun setUp() {
        McpLogBus.clear()
        gateway = FakeGateway()
        dispatcher = McpDispatcher(gateway)
    }

    @After
    fun tearDown() {
        McpLogBus.clear()
    }

    @Test
    fun parsesInvalidJsonAsParseError() {
        val response = dispatcher.handle("not valid json")

        assertEquals(400, response.statusCode)
        assertEquals(-32700, errorCode(response))
    }

    @Test
    fun rejectsInvalidRequestsBatchesInitializePingAndUnknownMethods() {
        val wrongVersion = dispatcher.handle(
            """{"jsonrpc":"1.0","id":1,"method":"tools/list","params":{}}"""
        )
        assertEquals(400, wrongVersion.statusCode)
        assertEquals(-32600, errorCode(wrongVersion))

        val emptyMethod = dispatcher.handle("""{"jsonrpc":"2.0","id":2,"method":""}""")
        assertEquals(400, emptyMethod.statusCode)
        assertEquals(-32600, errorCode(emptyMethod))

        val batch = dispatcher.handle("""[{"jsonrpc":"2.0","id":1,"method":"tools/list"}]""")
        assertEquals(400, batch.statusCode)
        assertEquals(-32600, errorCode(batch))

        val retiredInitialize = request(
            id = 3,
            method = "initialize",
            params = paramsWithMeta()
        )
        assertEquals(404, retiredInitialize.statusCode)
        assertEquals(-32601, errorCode(retiredInitialize))

        val removedPing = request(
            id = 4,
            method = "ping",
            params = paramsWithMeta()
        )
        assertEquals(404, removedPing.statusCode)
        assertEquals(-32601, errorCode(removedPing))

        val unknownMethod = request(
            id = 5,
            method = "unknown_method",
            params = paramsWithMeta()
        )
        assertEquals(404, unknownMethod.statusCode)
        assertEquals(-32601, errorCode(unknownMethod))
    }

    @Test
    fun validatesProtocolVersionAndRoutingHeaders() {
        val missingProtocolHeader = request(
            id = 1,
            method = McpDispatcher.METHOD_TOOLS_LIST,
            params = paramsWithMeta(),
            protocolHeader = null
        )
        assertEquals(400, missingProtocolHeader.statusCode)
        assertEquals(-32020, errorCode(missingProtocolHeader))

        val mismatchedProtocolHeader = request(
            id = 2,
            method = McpDispatcher.METHOD_TOOLS_LIST,
            params = paramsWithMeta(),
            protocolHeader = "2025-03-26"
        )
        assertEquals(400, mismatchedProtocolHeader.statusCode)
        assertEquals(-32020, errorCode(mismatchedProtocolHeader))

        val unsupportedVersion = request(
            id = 3,
            method = McpDispatcher.METHOD_TOOLS_LIST,
            params = paramsWithMeta(meta = requestMeta(protocolVersion = "2025-03-26")),
            protocolHeader = "2025-03-26"
        )
        assertEquals(400, unsupportedVersion.statusCode)
        assertEquals(-32022, errorCode(unsupportedVersion))
        val unsupportedError = bodyOf(unsupportedVersion)["error"]!!.jsonObject
        val data = unsupportedError["data"]!!.jsonObject
        assertEquals(
            listOf(McpDispatcher.PROTOCOL_VERSION),
            data["supported"]!!.jsonArray.map { it.jsonPrimitive.content }
        )
        assertEquals("2025-03-26", data["requested"]!!.jsonPrimitive.content)

        val missingMethodHeader = request(
            id = 4,
            method = McpDispatcher.METHOD_TOOLS_LIST,
            params = paramsWithMeta(),
            methodHeader = null
        )
        assertEquals(400, missingMethodHeader.statusCode)
        assertEquals(-32020, errorCode(missingMethodHeader))

        val mismatchedMethodHeader = request(
            id = 5,
            method = McpDispatcher.METHOD_TOOLS_LIST,
            params = paramsWithMeta(),
            methodHeader = McpDispatcher.METHOD_TOOLS_CALL
        )
        assertEquals(400, mismatchedMethodHeader.statusCode)
        assertEquals(-32020, errorCode(mismatchedMethodHeader))

        val missingMeta = request(
            id = 6,
            method = McpDispatcher.METHOD_TOOLS_LIST,
            params = JsonObject(emptyMap())
        )
        assertEquals(400, missingMeta.statusCode)
        assertEquals(-32020, errorCode(missingMeta))

        val missingCapabilities = request(
            id = 7,
            method = McpDispatcher.METHOD_TOOLS_LIST,
            params = paramsWithMeta(meta = requestMeta(includeCapabilities = false))
        )
        assertEquals(400, missingCapabilities.statusCode)
        assertEquals(-32602, errorCode(missingCapabilities))
    }

    @Test
    fun validatesMcpNameHeaderForToolsCall() {
        val missingNameHeader = callTool(
            id = 1,
            name = "search_tracks",
            arguments = """{"query":"needle"}""",
            nameHeader = null
        )
        assertEquals(400, missingNameHeader.statusCode)
        assertEquals(-32020, errorCode(missingNameHeader))

        val mismatchedNameHeader = callTool(
            id = 2,
            name = "search_tracks",
            arguments = """{"query":"needle"}""",
            nameHeader = "get_missing_sort_keys"
        )
        assertEquals(400, mismatchedNameHeader.statusCode)
        assertEquals(-32020, errorCode(mismatchedNameHeader))
    }

    @Test
    fun notificationsWithoutIdReturnAcceptedWithEmptyBody() {
        val noId = dispatcher.handle("""{"jsonrpc":"2.0","method":"tools/list"}""")
        assertEquals(202, noId.statusCode)
        assertNull(noId.body)

        val nullId = dispatcher.handle("""{"jsonrpc":"2.0","id":null,"method":"tools/list"}""")
        assertEquals(202, nullId.statusCode)
        assertNull(nullId.body)
    }

    @Test
    fun serverDiscoverAndToolsListMatchProtocolShape() {
        val discover = request(
            id = 1,
            method = McpDispatcher.METHOD_SERVER_DISCOVER,
            params = paramsWithMeta()
        )
        assertEquals(200, discover.statusCode)
        val discoverResult = bodyOf(discover)["result"]!!.jsonObject
        assertEquals("complete", discoverResult["resultType"]!!.jsonPrimitive.content)
        assertEquals(
            listOf(McpDispatcher.PROTOCOL_VERSION),
            discoverResult["supportedVersions"]!!.jsonArray.map { it.jsonPrimitive.content }
        )
        assertEquals(3_600_000L, discoverResult["ttlMs"]!!.jsonPrimitive.long)
        assertEquals("public", discoverResult["cacheScope"]!!.jsonPrimitive.content)
        assertTrue(discoverResult["capabilities"]!!.jsonObject.containsKey("tools"))
        val serverInfo = discoverResult["_meta"]!!.jsonObject[
            "io.modelcontextprotocol/serverInfo"
        ]!!.jsonObject
        assertEquals("curetto-sortkey-bridge", serverInfo["name"]!!.jsonPrimitive.content)
        assertEquals("1.0.0", serverInfo["version"]!!.jsonPrimitive.content)
        assertFalse(discoverResult.containsKey("supportedProtocolVersions"))
        assertFalse(discoverResult.containsKey("protocolVersion"))
        assertFalse(discoverResult.containsKey("serverInfo"))
        val instructions = discoverResult["instructions"]!!.jsonPrimitive.content
        assertTrue(instructions.startsWith("Use get_missing_sort_keys"))
        assertTrue(instructions.contains("Provide accurate official full-width Katakana"))
        assertTrue(instructions.contains("get_playback_stats"))

        val toolsList = request(
            id = 2,
            method = McpDispatcher.METHOD_TOOLS_LIST,
            params = paramsWithMeta()
        )
        assertEquals(200, toolsList.statusCode)
        val toolsResult = bodyOf(toolsList)["result"]!!.jsonObject
        assertEquals("complete", toolsResult["resultType"]!!.jsonPrimitive.content)
        assertEquals(3_600_000L, toolsResult["ttlMs"]!!.jsonPrimitive.long)
        assertEquals("public", toolsResult["cacheScope"]!!.jsonPrimitive.content)
        val names = toolsResult["tools"]!!.jsonArray.map { tool ->
            tool.jsonObject["name"]!!.jsonPrimitive.content
        }
        assertTrue(names.contains("get_missing_sort_keys"))
        assertTrue(names.contains("search_tracks"))
        assertTrue(names.contains("upsert_sort_keys"))
        assertTrue(names.contains("get_playback_stats"))
    }

    @Test
    fun toolsListIncludesGetPlaybackStatsSchema() {
        val toolsList = request(
            id = 1,
            method = McpDispatcher.METHOD_TOOLS_LIST,
            params = paramsWithMeta()
        )
        assertEquals(200, toolsList.statusCode)
        val tools = bodyOf(toolsList)["result"]!!.jsonObject["tools"]!!.jsonArray
        val tool = tools.firstOrNull { element ->
            element.jsonObject["name"]!!.jsonPrimitive.content == "get_playback_stats"
        }?.jsonObject
        assertTrue(tool != null)
        val schema = tool!!["inputSchema"]!!.jsonObject
        assertEquals("object", schema["type"]!!.jsonPrimitive.content)
        assertFalse(schema["additionalProperties"]!!.jsonPrimitive.content.toBoolean())
        val properties = schema["properties"]!!.jsonObject
        assertEquals(
            setOf(
                "startDate",
                "endDate",
                "startMs",
                "endMs",
                "topLimit",
                "includeDaily"
            ),
            properties.keys
        )
        val startDateSchema = properties["startDate"]!!.jsonObject
        assertEquals("string", startDateSchema["type"]!!.jsonPrimitive.content)
        val endDateSchema = properties["endDate"]!!.jsonObject
        assertEquals("string", endDateSchema["type"]!!.jsonPrimitive.content)
        val startMsSchema = properties["startMs"]!!.jsonObject
        assertEquals("integer", startMsSchema["type"]!!.jsonPrimitive.content)
        assertFalse(startMsSchema.containsKey("default"))
        val endMsSchema = properties["endMs"]!!.jsonObject
        assertEquals("integer", endMsSchema["type"]!!.jsonPrimitive.content)
        assertFalse(endMsSchema.containsKey("default"))
        val topLimitSchema = properties["topLimit"]!!.jsonObject
        assertEquals(10, topLimitSchema["default"]!!.jsonPrimitive.int)
        assertEquals(1, topLimitSchema["minimum"]!!.jsonPrimitive.int)
        assertEquals(50, topLimitSchema["maximum"]!!.jsonPrimitive.int)
        val includeDailySchema = properties["includeDaily"]!!.jsonObject
        assertEquals("boolean", includeDailySchema["type"]!!.jsonPrimitive.content)
        assertFalse(includeDailySchema["default"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun getPlaybackStatsValidatesRangeArguments() {
        val empty = callTool(id = 1, name = "get_playback_stats", arguments = "{}")
        assertEquals(200, empty.statusCode)
        assertEquals(-32602, errorCode(empty))

        val onlyStartDate = callTool(
            id = 2,
            name = "get_playback_stats",
            arguments = """{"startDate":"2026-12-01"}"""
        )
        assertEquals(200, onlyStartDate.statusCode)
        assertEquals(-32602, errorCode(onlyStartDate))

        val onlyEndDate = callTool(
            id = 3,
            name = "get_playback_stats",
            arguments = """{"endDate":"2026-12-19"}"""
        )
        assertEquals(-32602, errorCode(onlyEndDate))

        val onlyStartMs = callTool(
            id = 4,
            name = "get_playback_stats",
            arguments = """{"startMs":0}"""
        )
        assertEquals(-32602, errorCode(onlyStartMs))

        val onlyEndMs = callTool(
            id = 5,
            name = "get_playback_stats",
            arguments = """{"endMs":0}"""
        )
        assertEquals(-32602, errorCode(onlyEndMs))

        val invalidDate = callTool(
            id = 6,
            name = "get_playback_stats",
            arguments = """{"startDate":"2026-02-30","endDate":"2026-03-01"}"""
        )
        assertEquals(-32602, errorCode(invalidDate))

        val malformedDate = callTool(
            id = 7,
            name = "get_playback_stats",
            arguments = """{"startDate":"2026-12-1","endDate":"2026-12-19"}"""
        )
        assertEquals(-32602, errorCode(malformedDate))

        val reversedDate = callTool(
            id = 8,
            name = "get_playback_stats",
            arguments = """{"startDate":"2026-12-19","endDate":"2026-12-01"}"""
        )
        assertEquals(-32602, errorCode(reversedDate))

        val nonNumericStartMs = callTool(
            id = 9,
            name = "get_playback_stats",
            arguments = """{"startMs":"soon","endMs":10}"""
        )
        assertEquals(-32602, errorCode(nonNumericStartMs))

        val nonNumericEndMs = callTool(
            id = 10,
            name = "get_playback_stats",
            arguments = """{"startMs":0,"endMs":"later"}"""
        )
        assertEquals(-32602, errorCode(nonNumericEndMs))

        val reversedMs = callTool(
            id = 11,
            name = "get_playback_stats",
            arguments = """{"startMs":10,"endMs":5}"""
        )
        assertEquals(-32602, errorCode(reversedMs))

        val bothRanges = callTool(
            id = 12,
            name = "get_playback_stats",
            arguments = """{"startDate":"2026-12-01","endDate":"2026-12-19",""" +
                """"startMs":0,"endMs":10}"""
        )
        assertEquals(-32602, errorCode(bothRanges))
    }

    @Test
    fun getPlaybackStatsAcceptsDateRangeAndClampsTopLimit() {
        val response = callTool(
            id = 1,
            name = "get_playback_stats",
            arguments = """{"startDate":"2026-12-01","endDate":"2026-12-19",""" +
                """"topLimit":999}"""
        )
        assertEquals(200, response.statusCode)
        assertFalse(isToolError(response))
        assertEquals(gateway.playbackStatsResult.getOrThrow(), toolText(response))
        assertEquals("2026-12-01", gateway.lastStartDate)
        assertEquals("2026-12-19", gateway.lastEndDate)
        assertNull(gateway.lastStartMs)
        assertNull(gateway.lastEndMs)
        assertEquals(50, gateway.lastTopLimit)
        assertFalse(gateway.lastIncludeDaily)
        val firstEntry = McpLogBus.entries.value.single()
        assertEquals("get_playback_stats", firstEntry.toolName)
        assertFalse(firstEntry.isError)
        assertEquals("Stats 2026-12-01..2026-12-19 (3 plays)", firstEntry.summary)

        callTool(
            id = 2,
            name = "get_playback_stats",
            arguments = """{"startDate":"2026-12-01","endDate":"2026-12-19",""" +
                """"topLimit":0}"""
        )
        assertEquals(1, gateway.lastTopLimit)
        assertEquals(2, McpLogBus.entries.value.size)
    }

    @Test
    fun getPlaybackStatsAcceptsMillisRangeWithDaily() {
        val response = callTool(
            id = 1,
            name = "get_playback_stats",
            arguments = """{"startMs":0,"endMs":1766102400000,""" +
                """"topLimit":25,"includeDaily":true}"""
        )
        assertEquals(200, response.statusCode)
        assertFalse(isToolError(response))
        assertEquals(gateway.playbackStatsResult.getOrThrow(), toolText(response))
        assertNull(gateway.lastStartDate)
        assertNull(gateway.lastEndDate)
        assertEquals(0L, requireNotNull(gateway.lastStartMs))
        assertEquals(1766102400000L, requireNotNull(gateway.lastEndMs))
        assertEquals(25, gateway.lastTopLimit)
        assertTrue(gateway.lastIncludeDaily)
        val entry = McpLogBus.entries.value.single()
        assertEquals("get_playback_stats", entry.toolName)
        assertFalse(entry.isError)
        assertEquals("Stats 0..1766102400000 (3 plays)", entry.summary)
    }

    @Test
    fun getPlaybackStatsReportsIpcFailure() {
        gateway.playbackStatsResult = Result.failure(
            IllegalStateException("stats unavailable")
        )
        val response = callTool(
            id = 1,
            name = "get_playback_stats",
            arguments = """{"startDate":"2026-12-01","endDate":"2026-12-19"}"""
        )
        assertTrue(isToolError(response))
        assertEquals("stats unavailable", toolText(response))
        val entry = McpLogBus.entries.value.single()
        assertEquals("get_playback_stats", entry.toolName)
        assertTrue(entry.isError)
        assertEquals("stats unavailable", entry.summary)
    }

    @Test
    fun getPlaybackStatsReportsErrorFieldInResponse() {
        gateway.playbackStatsResult = Result.success("""{"error":"bad range"}""")
        val response = callTool(
            id = 1,
            name = "get_playback_stats",
            arguments = """{"startDate":"2026-12-01","endDate":"2026-12-19"}"""
        )
        assertTrue(isToolError(response))
        assertEquals("bad range", toolText(response))
        val entry = McpLogBus.entries.value.single()
        assertEquals("get_playback_stats", entry.toolName)
        assertTrue(entry.isError)
        assertEquals("bad range", entry.summary)
    }

    @Test
    fun getMissingSortKeysClampsArguments() {
        val maxResponse = callTool(
            id = 1,
            name = "get_missing_sort_keys",
            arguments = """{"limit":999,"offset":-7,""" +
                """"includeAlreadySorted":true,"includeExcluded":true}"""
        )
        assertEquals(200, maxResponse.statusCode)
        assertEquals(200, gateway.lastLimit)
        assertEquals(0, gateway.lastOffset)
        assertTrue(gateway.lastIncludeAlreadySorted)
        assertTrue(gateway.lastIncludeExcluded)
        assertFalse(isToolError(maxResponse))
        assertEquals(
            gateway.missingResult.getOrThrow(),
            toolText(maxResponse)
        )

        callTool(
            id = 2,
            name = "get_missing_sort_keys",
            arguments = """{"limit":0,"offset":0}"""
        )
        assertEquals(1, gateway.lastLimit)
        assertEquals(0, gateway.lastOffset)
        assertFalse(gateway.lastIncludeAlreadySorted)
        assertFalse(gateway.lastIncludeExcluded)
    }

    @Test
    fun searchTracksRequiresQuery() {
        val response = callTool(
            id = 1,
            name = "search_tracks",
            arguments = "{}"
        )

        assertEquals(200, response.statusCode)
        assertEquals(-32602, errorCode(response))
    }

    @Test
    fun upsertSortKeysValidatesItemsAndBatchLimit() {
        val emptyItems = callTool(
            id = 1,
            name = "upsert_sort_keys",
            arguments = """{"items":[]}"""
        )
        assertEquals(-32602, errorCode(emptyItems))

        val oversized = (1..201).joinToString(",") { index ->
            """{"trackFingerprint":"fp-$index","titleSortKey":"k"}"""
        }
        val tooManyItems = callTool(
            id = 2,
            name = "upsert_sort_keys",
            arguments = """{"items":[$oversized]}"""
        )
        assertEquals(-32602, errorCode(tooManyItems))

        val missingFingerprint = callTool(
            id = 3,
            name = "upsert_sort_keys",
            arguments = """{"items":[{"titleSortKey":"title"}]}"""
        )
        assertEquals(-32602, errorCode(missingFingerprint))

        val missingSortKeys = callTool(
            id = 4,
            name = "upsert_sort_keys",
            arguments = """{"items":[{"trackFingerprint":"fp-only"}]}"""
        )
        assertEquals(-32602, errorCode(missingSortKeys))

        val titleOnly = callTool(
            id = 5,
            name = "upsert_sort_keys",
            arguments = """{"items":[{"trackFingerprint":"fp-title","titleSortKey":"title"}]}"""
        )
        assertEquals(200, titleOnly.statusCode)
        assertFalse(isToolError(titleOnly))

        val artistOnly = callTool(
            id = 6,
            name = "upsert_sort_keys",
            arguments = """{"items":[{"trackFingerprint":"fp-artist","artistSortKey":"artist"}]}"""
        )
        assertEquals(200, artistOnly.statusCode)
        assertFalse(isToolError(artistOnly))
        assertEquals(2, gateway.upsertPayloads.size)

        val titlePayload = json.parseToJsonElement(gateway.upsertPayloads[0])
            .jsonArray[0].jsonObject
        assertEquals("fp-title", titlePayload["trackFingerprint"]!!.jsonPrimitive.content)
        assertEquals("title", titlePayload["titleSortKey"]!!.jsonPrimitive.content)
        val artistPayload = json.parseToJsonElement(gateway.upsertPayloads[1])
            .jsonArray[0].jsonObject
        assertEquals("fp-artist", artistPayload["trackFingerprint"]!!.jsonPrimitive.content)
        assertEquals("artist", artistPayload["artistSortKey"]!!.jsonPrimitive.content)
    }

    @Test
    fun ipcFailuresReturnToolErrorAndRecordLogEntries() {
        gateway.missingResult = Result.failure(IllegalStateException("missing failed"))
        gateway.searchResult = Result.failure(IllegalStateException("search failed"))
        gateway.upsertResult = Result.failure(IllegalStateException("upsert failed"))

        val missingResponse = callTool(
            id = 1,
            name = "get_missing_sort_keys",
            arguments = "{}"
        )
        assertTrue(isToolError(missingResponse))
        assertEquals("missing failed", toolText(missingResponse))

        val searchResponse = callTool(
            id = 2,
            name = "search_tracks",
            arguments = """{"query":"needle"}"""
        )
        assertTrue(isToolError(searchResponse))
        assertEquals("search failed", toolText(searchResponse))

        val upsertResponse = callTool(
            id = 3,
            name = "upsert_sort_keys",
            arguments = """{"items":[{"trackFingerprint":"fp","titleSortKey":"key"}]}"""
        )
        assertTrue(isToolError(upsertResponse))
        assertEquals("upsert failed", toolText(upsertResponse))

        val entries = McpLogBus.entries.value
        assertEquals(3, entries.size)
        assertTrue(
            entries.any { entry ->
                entry.toolName == "get_missing_sort_keys" &&
                    entry.isError &&
                    entry.summary == "missing failed"
            }
        )
        assertTrue(
            entries.any { entry ->
                entry.toolName == "search_tracks" &&
                    entry.isError &&
                    entry.summary == "search failed"
            }
        )
        assertTrue(
            entries.any { entry ->
                entry.toolName == "upsert_sort_keys" &&
                    entry.isError &&
                    entry.summary == "upsert failed"
            }
        )
    }

    private fun request(
        id: Int,
        method: String,
        params: JsonObject,
        methodHeader: String? = method,
        nameHeader: String? = null,
        protocolHeader: String? = McpDispatcher.PROTOCOL_VERSION
    ): McpDispatchResponse = dispatcher.handle(
        body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }.toString(),
        mcpMethodHeader = methodHeader,
        mcpNameHeader = nameHeader,
        protocolVersionHeader = protocolHeader
    )

    private fun callTool(
        id: Int,
        name: String,
        arguments: String,
        nameHeader: String? = name
    ): McpDispatchResponse {
        val params = buildJsonObject {
            put("name", name)
            put("arguments", json.parseToJsonElement(arguments))
            put("_meta", requestMeta())
        }
        return request(
            id = id,
            method = McpDispatcher.METHOD_TOOLS_CALL,
            params = params,
            nameHeader = nameHeader
        )
    }

    private fun paramsWithMeta(
        meta: JsonObject = requestMeta(),
        extra: JsonObject = JsonObject(emptyMap())
    ): JsonObject = buildJsonObject {
        extra.forEach { (key, value) -> put(key, value) }
        put("_meta", meta)
    }

    private fun requestMeta(
        protocolVersion: String = McpDispatcher.PROTOCOL_VERSION,
        includeCapabilities: Boolean = true
    ): JsonObject = buildJsonObject {
        put(McpDispatcher.META_PROTOCOL_VERSION, protocolVersion)
        if (includeCapabilities) {
            put(McpDispatcher.META_CLIENT_CAPABILITIES, buildJsonObject { })
        }
        put(
            "io.modelcontextprotocol/clientInfo",
            buildJsonObject {
                put("name", "McpDispatcherTest")
                put("version", "1.0.0")
            }
        )
    }

    private fun bodyOf(response: McpDispatchResponse): JsonObject =
        json.parseToJsonElement(response.body ?: error("Expected a response body")).jsonObject

    private fun errorCode(response: McpDispatchResponse): Int =
        bodyOf(response)["error"]!!.jsonObject["code"]!!.jsonPrimitive.int

    private fun toolResult(response: McpDispatchResponse): JsonObject =
        bodyOf(response)["result"]!!.jsonObject

    private fun toolText(response: McpDispatchResponse): String =
        toolResult(response)["content"]!!.jsonArray[0].jsonObject["text"]!!
            .jsonPrimitive.content

    private fun isToolError(response: McpDispatchResponse): Boolean =
        toolResult(response)["isError"]?.jsonPrimitive?.content?.toBoolean() == true

    private class FakeGateway : SortKeyIpcGateway {
        var missingResult: Result<String> = Result.success(
            """{"items":[],"totalMissing":0,"hasMore":false}"""
        )
        var searchResult: Result<String> = Result.success("""{"items":[]}""")
        var upsertResult: Result<String> = Result.success(
            """{"updatedCount":1,"notFoundCount":0}"""
        )
        var playbackStatsResult: Result<String> = Result.success(
            """{"totalValidPlays":3,"topTracks":[],"topArtists":[],""" +
                """"topAlbums":[],"daily":[]}"""
        )
        var lastLimit: Int = -1
        var lastOffset: Int = -1
        var lastIncludeAlreadySorted: Boolean = false
        var lastIncludeExcluded: Boolean = false
        var lastStartDate: String? = null
        var lastEndDate: String? = null
        var lastStartMs: Long? = null
        var lastEndMs: Long? = null
        var lastTopLimit: Int = -1
        var lastIncludeDaily: Boolean = false
        val upsertPayloads = mutableListOf<String>()

        override fun getMissingSortKeys(
            limit: Int,
            offset: Int,
            includeAlreadySorted: Boolean,
            includeExcluded: Boolean
        ): Result<String> {
            lastLimit = limit
            lastOffset = offset
            lastIncludeAlreadySorted = includeAlreadySorted
            lastIncludeExcluded = includeExcluded
            return missingResult
        }

        override fun searchTracks(query: String): Result<String> = searchResult

        override fun upsertSortKeys(itemsJson: String): Result<String> {
            upsertPayloads += itemsJson
            return upsertResult
        }

        override fun getPlaybackStats(
            startDate: String?,
            endDate: String?,
            startMs: Long?,
            endMs: Long?,
            topLimit: Int,
            includeDaily: Boolean
        ): Result<String> {
            lastStartDate = startDate
            lastEndDate = endDate
            lastStartMs = startMs
            lastEndMs = endMs
            lastTopLimit = topLimit
            lastIncludeDaily = includeDaily
            return playbackStatsResult
        }
    }
}
