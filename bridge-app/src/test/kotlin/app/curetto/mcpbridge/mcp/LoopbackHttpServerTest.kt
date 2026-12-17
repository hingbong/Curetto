package app.curetto.mcpbridge.mcp

import app.curetto.mcpbridge.data.SortKeyIpcGateway
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoopbackHttpServerTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun bindsLoopbackAndServesUnauthenticatedHealth() {
        withServer { server, callbackCount ->
            val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            assertEquals(loopback, server.boundAddress)
            assertTrue(server.boundPort > 0)

            val response = send(
                server,
                "GET /health HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "Connection: close\r\n\r\n"
            )
            assertEquals(200, response.status)
            assertEquals("""{"ok":true}""", response.body)
            assertEquals(0, callbackCount.get())
        }
    }

    @Test
    fun enforcesMethodsAuthenticationAndBodyFraming() {
        withServer { server, callbackCount ->
            val getMcp = send(
                server,
                "GET /mcp HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "Connection: close\r\n\r\n"
            )
            assertEquals(405, getMcp.status)

            val deleteUnauthorized = send(
                server,
                "DELETE /mcp HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "Connection: close\r\n\r\n"
            )
            assertEquals(401, deleteUnauthorized.status)
            assertEquals("Bearer", deleteUnauthorized.headers["www-authenticate"])

            val deleteAuthorized = send(
                server,
                "DELETE /mcp HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "Authorization: Bearer $TOKEN\r\n" +
                    "Connection: close\r\n\r\n"
            )
            assertEquals(204, deleteAuthorized.status)
            assertTrue(deleteAuthorized.body.isEmpty())

            val wrongToken = send(
                server,
                postRequest(
                    token = "wrong-token",
                    body = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""
                )
            )
            assertEquals(401, wrongToken.status)

            val missingContentLength = send(
                server,
                "POST /mcp HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "Authorization: Bearer $TOKEN\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Connection: close\r\n\r\n"
            )
            assertEquals(411, missingContentLength.status)

            val oversized = send(
                server,
                "POST /mcp HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "Authorization: Bearer $TOKEN\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: 2097153\r\n" +
                    "Connection: close\r\n\r\n"
            )
            assertEquals(413, oversized.status)
            assertEquals(0, callbackCount.get())
        }
    }

    @Test
    fun handlesInitializeAndNotificationsOverContentLengthAndChunkedBodies() {
        withServer { server, callbackCount ->
            val initBody =
                """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}"""
            val initByLength = send(server, postRequest(TOKEN, initBody))
            assertEquals(200, initByLength.status)
            assertEquals(
                "2025-03-26",
                json.parseToJsonElement(initByLength.body).jsonObject["result"]!!
                    .jsonObject["protocolVersion"]!!.jsonPrimitive.content
            )
            assertEquals(1, callbackCount.get())

            val notificationBody = """{"jsonrpc":"2.0","method":"ping"}"""
            val notificationByLength = send(server, postRequest(TOKEN, notificationBody))
            assertEquals(202, notificationByLength.status)
            assertTrue(notificationByLength.body.isEmpty())
            assertEquals(2, callbackCount.get())

            val chunkedInit = send(server, chunkedPost(TOKEN, initBody))
            assertEquals(200, chunkedInit.status)
            assertEquals(
                "2025-03-26",
                json.parseToJsonElement(chunkedInit.body).jsonObject["result"]!!
                    .jsonObject["protocolVersion"]!!.jsonPrimitive.content
            )
            assertEquals(3, callbackCount.get())

            val chunkedNotification = send(server, chunkedPost(TOKEN, notificationBody))
            assertEquals(202, chunkedNotification.status)
            assertTrue(chunkedNotification.body.isEmpty())
            assertEquals(4, callbackCount.get())
        }
    }

    private fun withServer(block: (LoopbackHttpServer, AtomicInteger) -> Unit) {
        val callbackCount = AtomicInteger(0)
        val server = LoopbackHttpServer(
            port = 0,
            bearerToken = TOKEN,
            dispatcher = McpDispatcher(gateway),
            onValidMcpRequest = { callbackCount.incrementAndGet() }
        )
        server.start()
        try {
            block(server, callbackCount)
        } finally {
            server.stop()
        }
    }

    private fun postRequest(token: String?, body: String): String {
        val bytes = body.toByteArray(StandardCharsets.UTF_8).size
        return buildString {
            append("POST /mcp HTTP/1.1\r\n")
            append("Host: 127.0.0.1\r\n")
            if (token != null) {
                append("Authorization: Bearer ")
                append(token)
                append("\r\n")
            }
            append("Content-Type: application/json\r\n")
            append("Content-Length: ")
            append(bytes)
            append("\r\n")
            append("Connection: close\r\n\r\n")
            append(body)
        }
    }

    private fun chunkedPost(token: String, body: String): String {
        val first = body.take(10)
        val rest = body.drop(10)
        val chunkedBody = buildString {
            append(first.length.toString(16))
            append(";foo=bar\r\n")
            append(first)
            append("\r\n")
            if (rest.isNotEmpty()) {
                append(rest.length.toString(16))
                append("\r\n")
                append(rest)
                append("\r\n")
            }
            append("0\r\n")
            append("X-Checksum: 1\r\n")
            append("\r\n")
        }
        return buildString {
            append("POST /mcp HTTP/1.1\r\n")
            append("Host: 127.0.0.1\r\n")
            append("Authorization: Bearer ")
            append(token)
            append("\r\n")
            append("Content-Type: application/json\r\n")
            append("Transfer-Encoding: chunked\r\n")
            append("Connection: close\r\n\r\n")
            append(chunkedBody)
        }
    }

    private fun send(server: LoopbackHttpServer, request: String): HttpResponse {
        val address = requireNotNull(server.boundAddress)
        return Socket().use { socket ->
            socket.connect(InetSocketAddress(address, server.boundPort), SOCKET_TIMEOUT_MS)
            socket.soTimeout = SOCKET_TIMEOUT_MS
            socket.getOutputStream().apply {
                write(request.toByteArray(StandardCharsets.UTF_8))
                flush()
            }
            val raw = socket.getInputStream().readBytes()
                .toString(StandardCharsets.UTF_8)
            parseResponse(raw)
        }
    }

    private fun parseResponse(raw: String): HttpResponse {
        val separator = raw.indexOf("\r\n\r\n")
        require(separator >= 0) { "Malformed HTTP response" }
        val head = raw.substring(0, separator)
        val body = raw.substring(separator + 4)
        val lines = head.split("\r\n")
        val status = lines.first().split(" ")[1].toInt()
        val headers = lines.drop(1).mapNotNull { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) {
                null
            } else {
                line.substring(0, colon).trim().lowercase(Locale.ROOT) to
                    line.substring(colon + 1).trim()
            }
        }.toMap()
        return HttpResponse(status = status, headers = headers, body = body)
    }

    private data class HttpResponse(
        val status: Int,
        val headers: Map<String, String>,
        val body: String
    )

    private val gateway = object : SortKeyIpcGateway {
        override fun getMissingSortKeys(
            limit: Int,
            offset: Int,
            includeAlreadySorted: Boolean,
            includeExcluded: Boolean
        ): Result<String> = Result.success("""{"items":[],"totalMissing":0,"hasMore":false}""")

        override fun searchTracks(query: String): Result<String> =
            Result.success("""{"items":[]}""")

        override fun upsertSortKeys(itemsJson: String): Result<String> =
            Result.success("""{"updatedCount":0,"notFoundCount":0}""")
    }

    private companion object {
        const val TOKEN = "test-token"
        const val SOCKET_TIMEOUT_MS = 5_000
    }
}
