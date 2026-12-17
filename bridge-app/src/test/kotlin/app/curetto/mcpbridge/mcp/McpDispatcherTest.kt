package app.curetto.mcpbridge.mcp

import app.curetto.mcpbridge.data.McpLogBus
import app.curetto.mcpbridge.data.SortKeyIpcGateway
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

        assertEquals(200, response.statusCode)
        assertEquals(-32700, errorCode(response))
    }

    @Test
    fun rejectsInvalidRequestsAndUnknownMethods() {
        val wrongVersion = dispatcher.handle(
            """{"jsonrpc":"1.0","id":1,"method":"ping"}"""
        )
        assertEquals(200, wrongVersion.statusCode)
        assertEquals(-32600, errorCode(wrongVersion))
        assertEquals("1", bodyOf(wrongVersion)["id"]!!.jsonPrimitive.content)

        val emptyMethod = dispatcher.handle(
            """{"jsonrpc":"2.0","id":2,"method":""}"""
        )
        assertEquals(-32600, errorCode(emptyMethod))

        val unknownMethod = dispatcher.handle(
            """{"jsonrpc":"2.0","id":3,"method":"unknown_method"}"""
        )
        assertEquals(-32601, errorCode(unknownMethod))
    }

    @Test
    fun notificationsWithoutIdReturnAcceptedWithEmptyBody() {
        val noId = dispatcher.handle(
            """{"jsonrpc":"2.0","method":"ping"}"""
        )
        assertEquals(202, noId.statusCode)
        assertNull(noId.body)

        val nullId = dispatcher.handle(
            """{"jsonrpc":"2.0","id":null,"method":"ping"}"""
        )
        assertEquals(202, nullId.statusCode)
        assertNull(nullId.body)
    }

    @Test
    fun handlesJsonRpcBatches() {
        val mixed = dispatcher.handle(
            """[{"jsonrpc":"2.0","id":1,"method":"ping"},""" +
                """{"jsonrpc":"2.0","method":"notifications/initialized"}]"""
        )
        assertEquals(200, mixed.statusCode)
        val mixedBody = json.parseToJsonElement(mixed.body!!).jsonArray
        assertEquals(1, mixedBody.size)
        val mixedResponse = mixedBody[0].jsonObject
        assertEquals("1", mixedResponse["id"]!!.jsonPrimitive.content)
        assertTrue(mixedResponse["result"]!!.jsonObject.isEmpty())

        val allNotifications = dispatcher.handle(
            """[{"jsonrpc":"2.0","method":"notifications/initialized"},""" +
                """{"jsonrpc":"2.0","id":null,"method":"ping"}]"""
        )
        assertEquals(202, allNotifications.statusCode)
        assertNull(allNotifications.body)

        val emptyBatch = dispatcher.handle("[]")
        assertEquals(200, emptyBatch.statusCode)
        assertEquals(-32600, errorCode(emptyBatch))
    }

    @Test
    fun initializePingAndToolsListExposeProtocolAndTools() {
        val initialize = dispatcher.handle(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}"""
        )
        val initResult = bodyOf(initialize)["result"]!!.jsonObject
        assertEquals("2025-03-26", initResult["protocolVersion"]!!.jsonPrimitive.content)
        val instructions = initResult["instructions"]!!.jsonPrimitive.content
        assertTrue(instructions.startsWith("Use get_missing_sort_keys"))
        assertTrue(instructions.contains("Provide accurate official full-width Katakana"))

        val ping = dispatcher.handle("""{"jsonrpc":"2.0","id":2,"method":"ping"}""")
        assertTrue(bodyOf(ping)["result"]!!.jsonObject.isEmpty())

        val toolsList = dispatcher.handle(
            """{"jsonrpc":"2.0","id":3,"method":"tools/list"}"""
        )
        val tools = bodyOf(toolsList)["result"]!!.jsonObject["tools"]!!.jsonArray
        val names = tools.map { tool -> tool.jsonObject["name"]!!.jsonPrimitive.content }
        assertTrue(names.contains("get_missing_sort_keys"))
        assertTrue(names.contains("search_tracks"))
        assertTrue(names.contains("upsert_sort_keys"))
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
    fun upsertSortKeysValidatesItemsAndAllowsIndependentKeys() {
        val emptyItems = callTool(
            id = 1,
            name = "upsert_sort_keys",
            arguments = """{"items":[]}"""
        )
        assertEquals(-32602, errorCode(emptyItems))

        val missingFingerprint = callTool(
            id = 2,
            name = "upsert_sort_keys",
            arguments = """{"items":[{"titleSortKey":"title"}]}"""
        )
        assertEquals(-32602, errorCode(missingFingerprint))

        val missingSortKeys = callTool(
            id = 3,
            name = "upsert_sort_keys",
            arguments = """{"items":[{"trackFingerprint":"fp-only"}]}"""
        )
        assertEquals(-32602, errorCode(missingSortKeys))

        val titleOnly = callTool(
            id = 4,
            name = "upsert_sort_keys",
            arguments = """{"items":[{"trackFingerprint":"fp-title","titleSortKey":"title"}]}"""
        )
        assertEquals(200, titleOnly.statusCode)
        assertFalse(isToolError(titleOnly))

        val artistOnly = callTool(
            id = 5,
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

    private fun callTool(id: Int, name: String, arguments: String): McpDispatchResponse =
        dispatcher.handle(
            """{"jsonrpc":"2.0","id":$id,"method":"tools/call",""" +
                """"params":{"name":"$name","arguments":$arguments}}"""
        )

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
        var lastLimit: Int = -1
        var lastOffset: Int = -1
        var lastIncludeAlreadySorted: Boolean = false
        var lastIncludeExcluded: Boolean = false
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
    }
}
