package app.curetto.addons.mcpbridge.mcp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class JsonRpcRequest(
    val jsonrpc: String = "2.0",
    val id: JsonElement? = null,
    val method: String = "",
    val params: JsonElement? = null
)

@Serializable
data class JsonRpcError(val code: Int, val message: String, val data: JsonElement? = null)

@Serializable
data class JsonRpcResponse(
    val jsonrpc: String = "2.0",
    val id: JsonElement? = null,
    val result: JsonElement? = null,
    val error: JsonRpcError? = null
)

@Serializable
data class McpTool(val name: String, val description: String, val inputSchema: JsonElement)

@Serializable
data class McpContent(val type: String = "text", val text: String)

@Serializable
data class McpToolCallResult(val content: List<McpContent>, val isError: Boolean? = null)

/** HTTP response returned by the stateless Streamable HTTP MCP dispatcher. */
data class McpDispatchResponse(
    val statusCode: Int,
    val body: String?,
    val contentType: String? = "application/json; charset=utf-8"
)
