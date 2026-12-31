package io.legado.app.web.mcp

import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.delete
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.sse.SSE
import io.ktor.server.sse.sse
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.StreamableHttpServerTransport
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCError
import io.modelcontextprotocol.kotlin.sdk.types.McpJson
import io.modelcontextprotocol.kotlin.sdk.types.RPCError
import java.util.concurrent.ConcurrentHashMap

private const val SESSION_HEADER = "Mcp-Session-Id"
internal const val MCP_MAX_BODY_BYTES = 16L * 1024 * 1024

/** SDK 0.14 的 mcpStreamableHttp 快捷入口不暴露请求上限，直接配置同一个有状态传输层。 */
internal fun Application.installMcpHttp(createServer: () -> Server) {
    install(ContentNegotiation) { json(McpJson) }
    install(SSE)
    val sessions = ConcurrentHashMap<String, StreamableHttpServerTransport>()
    val config = StreamableHttpServerTransport.Configuration(
        enableJsonResponse = true,
        maxRequestBodySize = MCP_MAX_BODY_BYTES,
    )

    suspend fun ApplicationCall.existingSession(): StreamableHttpServerTransport? {
        val id = request.header(SESSION_HEADER)
        if (!id.isNullOrEmpty()) sessions[id]?.let { return it }
        val missing = id.isNullOrEmpty()
        respond(
            if (missing) HttpStatusCode.BadRequest else HttpStatusCode.NotFound,
            JSONRPCError(null, RPCError(RPCError.ErrorCode.CONNECTION_CLOSED,
                if (missing) "No valid session ID provided" else "Session not found"))
        )
        return null
    }

    routing {
        route("/mcp") {
            // SSE 提交响应头前回显已建立的会话 ID。
            intercept(ApplicationCallPipeline.Plugins) {
                if (context.request.httpMethod == HttpMethod.Get) {
                    val id = context.request.header(SESSION_HEADER)
                    if (id != null && sessions.containsKey(id)) context.response.header(SESSION_HEADER, id)
                }
            }
            sse { call.existingSession()?.handleRequest(this, call) }
            delete { call.existingSession()?.handleRequest(null, call) }
            post {
                if (call.request.header(SESSION_HEADER) != null) {
                    call.existingSession()?.handleRequest(null, call)
                    return@post
                }
                val transport = StreamableHttpServerTransport(config)
                transport.setOnSessionInitialized { sessions[it] = transport }
                transport.setOnSessionClosed { sessions.remove(it) }
                val server = createServer()
                server.onClose { transport.sessionId?.let { sessions.remove(it) } }
                server.createSession(transport)
                try {
                    transport.handleRequest(null, call)
                } finally {
                    if (transport.sessionId == null) server.close()
                }
            }
        }
    }
}
