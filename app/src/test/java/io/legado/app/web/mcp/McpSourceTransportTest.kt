package io.legado.app.web.mcp

import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

class McpSourceTransportTest {
    @Test
    fun largeSourceArrivesIntactThroughStreamableHttp() {
        val received = AtomicReference<String>()
        val engine = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            installMcpHttp {
                Server(
                    Implementation(name = "test", version = "1"),
                    ServerOptions(capabilities = ServerCapabilities(tools = ServerCapabilities.Tools()))
                ).apply {
                    addTool("save_source", "test", ToolSchema()) { request ->
                        received.set(request.arguments.str("source"))
                        ok("saved")
                    }
                }
            }
        }.start(wait = false)
        try {
            val port = runBlocking { engine.engine.resolvedConnectors().single().port }
            val endpoint = URL("http://127.0.0.1:$port/mcp")
            var session: String? = null
            fun request(body: String?, expected: Int): String {
                val http = endpoint.openConnection() as HttpURLConnection
                try {
                    http.connectTimeout = 5_000
                    http.readTimeout = 20_000
                    if (body == null) http.requestMethod = "DELETE" else http.doOutput = true
                    http.setRequestProperty("Content-Type", "application/json")
                    http.setRequestProperty("Accept", "application/json, text/event-stream")
                    session?.let { http.setRequestProperty("Mcp-Session-Id", it) }
                    if (body != null) http.outputStream.use { it.write(body.toByteArray()) }
                    val status = http.responseCode
                    val text = (if (status >= 400) http.errorStream else http.inputStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    assertEquals(text.take(500), expected, status)
                    if (session == null) session = http.getHeaderField("Mcp-Session-Id")
                    return text
                } finally {
                    http.disconnect()
                }
            }
            request("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","clientInfo":{"name":"test","version":"1"},"capabilities":{}}}""", 200)
            assertTrue(!session.isNullOrBlank())
            request("""{"jsonrpc":"2.0","method":"notifications/initialized"}""", 202)

            val source = """{"bookSourceName":"长书源","bookSourceUrl":"https://large.test","jsLib":"${"中文📖".repeat(430_000)}END"}"""
            val body = """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"save_source","arguments":{"source":${JsonPrimitive(source)}}}}"""
            assertTrue(body.toByteArray().size > 4 * 1024 * 1024)
            val reply = Json.parseToJsonElement(request(body, 200)).jsonObject
            assertTrue(reply.toString(), "result" in reply)
            assertEquals(source, received.get())
            received.set(null)
            val tooLarge = body + " ".repeat(MCP_MAX_BODY_BYTES.toInt() + 1 - body.toByteArray().size)
            assertTrue(request(tooLarge, 413).contains(MCP_MAX_BODY_BYTES.toString()))
            assertEquals(null, received.get())
            request(null, 200)
            request(body = "{}", expected = 404)
        } finally {
            engine.stop(100, 1000)
        }
    }
}
