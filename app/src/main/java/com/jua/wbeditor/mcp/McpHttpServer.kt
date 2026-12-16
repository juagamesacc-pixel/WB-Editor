package com.jua.wbeditor.mcp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Lightweight, zero-dependency HTTP/1.1 server implementing:
 *  - MCP Streamable HTTP (`POST /mcp`, `GET /mcp`, `DELETE /mcp`)
 *  - Legacy HTTP+SSE compatibility (`GET /sse` / `GET /mcp` SSE -> `POST /mcp/messages?sessionId=...`)
 *  - Direct canvas screenshot endpoint (`GET /screenshot?projectId=...&timeMs=...`)
 *  - Health probe (`GET /health`)
 *
 * Enforces constant-time Bearer token authentication when `authMode == TOKEN_AUTH`,
 * and avoids wildcard CORS on authenticated configurations.
 */
class McpHttpServer(
    private val toolRegistry: McpToolRegistry
) {
    private val executor = ThreadPoolExecutor(
        4,
        24,
        60L,
        TimeUnit.SECONDS,
        SynchronousQueue()
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sseClients = ConcurrentHashMap<String, SseClient>()
    private val streamableSessions = ConcurrentHashMap.newKeySet<String>()
    private val rateWindows = ConcurrentHashMap<String, RateBucket>()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptJob: Job? = null

    @Volatile
    var config: McpTunnelConfig = McpTunnelConfig()
        private set

    fun start(newConfig: McpTunnelConfig): Int {
        stop()
        config = newConfig
        val bindAddr = if (newConfig.allowLanAccess) {
            InetAddress.getByName("0.0.0.0")
        } else {
            InetAddress.getByName("127.0.0.1")
        }
        val socket = try {
            ServerSocket(newConfig.port, 50, bindAddr)
        } catch (_: Exception) {
            ServerSocket(0, 50, bindAddr)
        }
        serverSocket = socket
        val boundPort = socket.localPort

        acceptJob = scope.launch {
            while (isActive && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    try {
                        executor.execute { handleClient(client) }
                    } catch (_: RejectedExecutionException) {
                        McpStateBus.appendLog("MCP server busy (503) — thread pool saturated")
                        try {
                            val out = client.getOutputStream()
                            sendJson(out, 503, "Service Unavailable", McpJson.stringify(McpJson.obj("error" to "Server busy")), null, closeConnection = true)
                        } catch (_: Exception) {}
                        try { client.close() } catch (_: Exception) {}
                    }
                } catch (_: Exception) {
                    if (socket.isClosed) break
                }
            }
        }
        McpStateBus.appendLog("MCP server listening on ${bindAddr.hostAddress}:$boundPort (${newConfig.authMode.name})")
        return boundPort
    }

    fun updateSecurityConfig(newConfig: McpTunnelConfig) {
        config = newConfig
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        sseClients.values.forEach { it.close() }
        sseClients.clear()
        streamableSessions.clear()
        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        serverSocket = null
    }

    fun shutdown() {
        stop()
        scope.cancel()
        executor.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        var output: OutputStream? = null
        var handledAnyRequest = false
        try {
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream())
            val out = socket.getOutputStream()
            output = out
            val clientIp = socket.inetAddress?.hostAddress ?: "unknown"

            while (!socket.isClosed) {
                socket.soTimeout = 30_000
                val request = try {
                    readHttpRequest(input, out)
                } catch (_: java.net.SocketTimeoutException) {
                    if (!handledAnyRequest) {
                        McpStateBus.appendLog("MCP client $clientIp timed out before sending request")
                    }
                    break
                } ?: break
                handledAnyRequest = true
                socket.soTimeout = 90_000

                val rawPathOnly = normalizeRequestPath(request.target)
                val pathOnly = rawPathOnly.trimEnd('/').ifEmpty { "/" }
                val query = parseQuery(request.target.substringAfter('?', ""))
                val origin = request.headers["origin"]
                val connHeader = request.headers["connection"].orEmpty().lowercase(Locale.US)
                val clientWantsClose = connHeader.contains("close") ||
                    (request.httpVersion == "HTTP/1.0" && !connHeader.contains("keep-alive"))

                if (!checkRateLimit(clientIp, isAuthFailure = false)) {
                    McpStateBus.appendLog("MCP ${request.method} $pathOnly -> 429 (rate limit)")
                    sendJson(out, 429, "Too Many Requests", McpJson.stringify(McpJson.obj("error" to "Rate limit exceeded")), origin, closeConnection = true)
                    break
                }

                if (request.method == "OPTIONS") {
                    McpStateBus.appendLog("MCP OPTIONS $pathOnly -> 204")
                    sendOptionsPreflight(out, origin, closeConnection = clientWantsClose)
                    if (clientWantsClose) break else continue
                }

                if (pathOnly == "/health") {
                    McpStateBus.appendLog("MCP ${request.method} /health -> 200")
                    if (request.method == "HEAD") {
                        sendResponse(out, 200, "OK", "application/json; charset=utf-8", ByteArray(0), origin, closeConnection = clientWantsClose)
                    } else {
                        val body = McpJson.stringify(
                            McpJson.obj(
                                "status" to "ok",
                                "server" to "WB Editor MCP",
                                "authRequired" to (config.authMode == TunnelAuthMode.TOKEN_AUTH)
                            )
                        )
                        sendJson(out, 200, "OK", body, origin, closeConnection = clientWantsClose)
                    }
                    if (clientWantsClose) break else continue
                }

                if (pathOnly == "/" && (request.method == "GET" || request.method == "HEAD")) {
                    val accept = request.headers["accept"].orEmpty()
                    if (request.method == "HEAD") {
                        McpStateBus.appendLog("MCP HEAD / -> 200")
                        sendResponse(out, 200, "OK", "application/json; charset=utf-8", ByteArray(0), origin, closeConnection = clientWantsClose)
                        if (clientWantsClose) break else continue
                    }
                    if (!accept.contains("text/event-stream", ignoreCase = true)) {
                        McpStateBus.appendLog("MCP GET / -> 200")
                        val info = McpJson.stringify(
                            McpJson.obj(
                                "name" to "WB Editor MCP Server",
                                "mcpEndpoint" to "/mcp",
                                "sseEndpoint" to "/sse",
                                "screenshotEndpoint" to "/screenshot?projectId=<id>&timeMs=0",
                                "exportEndpoint" to "/export/<jobId>.mp4",
                                "authRequired" to (config.authMode == TunnelAuthMode.TOKEN_AUTH)
                            )
                        )
                        sendJson(out, 200, "OK", info, origin, closeConnection = clientWantsClose)
                        if (clientWantsClose) break else continue
                    }
                }

                if (pathOnly.startsWith("/.well-known/")) {
                    McpStateBus.appendLog("MCP ${request.method} $pathOnly -> 404 (no OAuth metadata)")
                    sendJson(
                        out, 404, "Not Found",
                        McpJson.stringify(McpJson.obj("error" to "OAuth discovery not configured")),
                        origin,
                        closeConnection = clientWantsClose
                    )
                    if (clientWantsClose) break else continue
                }

                if (!isAuthorized(request.headers)) {
                    if (!checkRateLimit(clientIp, isAuthFailure = true)) {
                        McpStateBus.appendLog("MCP ${request.method} $pathOnly -> 429 (auth rate limit)")
                        sendJson(out, 429, "Too Many Requests", McpJson.stringify(McpJson.obj("error" to "Too many unauthorized attempts")), origin, closeConnection = true)
                        break
                    }
                    McpStateBus.appendLog("MCP ${request.method} $pathOnly -> 401 (unauthorized)")
                    val err = McpJson.stringify(McpJson.obj("error" to "Unauthorized: missing or invalid Bearer token"))
                    sendResponse(
                        output = out,
                        status = 401,
                        reason = "Unauthorized",
                        contentType = "application/json; charset=utf-8",
                        body = err.toByteArray(StandardCharsets.UTF_8),
                        origin = origin,
                        extraHeaders = mapOf("WWW-Authenticate" to "Bearer realm=\"WB Editor MCP\""),
                        closeConnection = clientWantsClose
                    )
                    if (clientWantsClose) break else continue
                }

                when {
                    pathOnly == "/mcp" && request.method == "POST" -> {
                        val sessionId = request.headers["mcp-session-id"]?.takeIf { it.isNotBlank() }
                            ?: UUID.randomUUID().toString()
                        streamableSessions.add(sessionId)
                        if (streamableSessions.size > 512) streamableSessions.clear()
                        val reqProto = request.headers["mcp-protocol-version"]?.takeIf { it.isNotBlank() }
                        val accept = request.headers["accept"].orEmpty()
                        val responseJson = runBlocking { withTimeout(90_000L) { toolRegistry.handleJsonRpc(request.bodyText) } }
                        val extraHeaders = LinkedHashMap<String, String>().apply {
                            put("Mcp-Session-Id", sessionId)
                            val negotiated = extractProtocolVersion(responseJson) ?: reqProto
                            if (!negotiated.isNullOrBlank()) {
                                put("Mcp-Protocol-Version", negotiated)
                            }
                        }
                        if (responseJson == null) {
                            McpStateBus.appendLog("MCP POST /mcp -> 202")
                            sendResponse(
                                out, 202, "Accepted", null, ByteArray(0), origin,
                                extraHeaders = extraHeaders,
                                closeConnection = clientWantsClose
                            )
                        } else if (!accept.contains("application/json", ignoreCase = true) &&
                            accept.contains("text/event-stream", ignoreCase = true)
                        ) {
                            val ssePayload = "event: message\ndata: $responseJson\n\n"
                            McpStateBus.appendLog("MCP POST /mcp -> 200 SSE (${responseJson.length}B)")
                            sendResponse(
                                out, 200, "OK", "text/event-stream; charset=utf-8",
                                ssePayload.toByteArray(StandardCharsets.UTF_8), origin,
                                extraHeaders = extraHeaders,
                                closeConnection = clientWantsClose
                            )
                        } else {
                            McpStateBus.appendLog("MCP POST /mcp -> 200 (${responseJson.length}B)")
                            sendResponse(
                                out, 200, "OK", "application/json; charset=utf-8",
                                responseJson.toByteArray(StandardCharsets.UTF_8), origin,
                                extraHeaders = extraHeaders,
                                closeConnection = clientWantsClose
                            )
                        }
                    }

                    pathOnly == "/mcp" && request.method == "HEAD" -> {
                        McpStateBus.appendLog("MCP HEAD /mcp -> 200")
                        sendResponse(
                            out, 200, "OK", "application/json; charset=utf-8", ByteArray(0), origin,
                            extraHeaders = mapOf("Allow" to "GET, POST, DELETE, HEAD, OPTIONS"),
                            closeConnection = clientWantsClose
                        )
                    }

                    pathOnly == "/mcp" && request.method == "GET" -> {
                        val accept = request.headers["accept"].orEmpty()
                        val sid = request.headers["mcp-session-id"]?.takeIf { it.isNotBlank() }
                        if (accept.contains("text/event-stream", ignoreCase = true)) {
                            socket.soTimeout = 0
                            if (sid != null && streamableSessions.contains(sid)) {
                                // Streamable HTTP GET SSE channel (no legacy event:endpoint frame)
                                McpStateBus.appendLog("MCP GET /mcp -> 200 (Streamable SSE)")
                                streamStreamableSseSession(socket, out, origin, sid)
                            } else {
                                // Legacy HTTP+SSE compatibility when client points directly at /mcp
                                McpStateBus.appendLog("MCP GET /mcp -> 200 (Legacy SSE)")
                                streamSseSession(socket, out, origin)
                            }
                            return // SSE owns socket lifecycle
                        } else {
                            McpStateBus.appendLog("MCP GET /mcp -> 200 (discovery)")
                            val discovery = McpJson.stringify(
                                McpJson.obj(
                                    "name" to "ScribeForge MCP Server",
                                    "endpoint" to "/mcp",
                                    "sseEndpoint" to "/sse",
                                    "protocol" to "streamable-http",
                                    "protocolVersion" to "2025-06-18"
                                )
                            )
                            sendJson(out, 200, "OK", discovery, origin, closeConnection = clientWantsClose)
                        }
                    }

                    pathOnly == "/sse" && request.method == "GET" -> {
                        McpStateBus.appendLog("MCP GET /sse -> 200 (legacy SSE stream)")
                        socket.soTimeout = 0
                        streamSseSession(socket, out, origin)
                        return // streamSseSession owns socket lifecycle
                    }

                    pathOnly == "/mcp/messages" && request.method == "POST" -> {
                        val sessionId = query["sessionId"] ?: ""
                        val responseJson = runBlocking { withTimeout(90_000L) { toolRegistry.handleJsonRpc(request.bodyText) } }
                        val sse = sseClients[sessionId]
                        if (sse != null && responseJson != null) {
                            sse.sendEvent("message", responseJson)
                            McpStateBus.appendLog("MCP POST /mcp/messages -> 202 (SSE)")
                            sendJson(out, 202, "Accepted", McpJson.stringify(McpJson.obj("accepted" to true)), origin, closeConnection = clientWantsClose)
                        } else if (responseJson != null) {
                            McpStateBus.appendLog("MCP POST /mcp/messages -> 200")
                            sendJson(out, 200, "OK", responseJson, origin, closeConnection = clientWantsClose)
                        } else {
                            McpStateBus.appendLog("MCP POST /mcp/messages -> 202")
                            sendResponse(out, 202, "Accepted", null, ByteArray(0), origin, closeConnection = clientWantsClose)
                        }
                    }

                    pathOnly == "/mcp" && request.method == "DELETE" -> {
                        val sid = request.headers["mcp-session-id"]
                        if (sid != null) {
                            sseClients.remove(sid)?.close()
                            streamableSessions.remove(sid)
                        }
                        McpStateBus.appendLog("MCP DELETE /mcp -> 200")
                        sendJson(out, 200, "OK", McpJson.stringify(McpJson.obj("closed" to true)), origin, closeConnection = clientWantsClose)
                    }

                    pathOnly == "/screenshot" && request.method == "GET" -> {
                        McpStateBus.appendLog("MCP GET /screenshot -> 200")
                        handleDirectScreenshot(out, query, origin, closeConnection = clientWantsClose)
                    }

                    pathOnly.startsWith("/export/") && pathOnly.endsWith(".mp4") && request.method == "GET" -> {
                        val rawId = pathOnly.removePrefix("/export/").removeSuffix(".mp4")
                        val jobId = if (rawId == "latest" || rawId.isBlank()) null else rawId
                        val result = toolRegistry.readExportVideoBytes(jobId)
                        if (result == null) {
                            McpStateBus.appendLog("MCP GET $pathOnly -> 404")
                            sendJson(out, 404, "Not Found", McpJson.stringify(McpJson.obj("error" to "Export not found for jobId=${jobId ?: "latest"}")), origin, closeConnection = clientWantsClose)
                        } else {
                            val (fileName, bytes) = result
                            McpStateBus.appendLog("MCP GET $pathOnly -> 200 (${bytes.size} bytes)")
                            sendResponse(
                                output = out,
                                status = 200,
                                reason = "OK",
                                contentType = "video/mp4",
                                body = bytes,
                                origin = origin,
                                extraHeaders = mapOf("Content-Disposition" to "attachment; filename=\"$fileName\""),
                                closeConnection = clientWantsClose
                            )
                        }
                    }

                    else -> {
                        McpStateBus.appendLog("MCP ${request.method} $pathOnly -> 404")
                        sendJson(out, 404, "Not Found", McpJson.stringify(McpJson.obj("error" to "Route not found: $pathOnly")), origin, closeConnection = clientWantsClose)
                    }
                }

                if (clientWantsClose) break
            }
        } catch (_: PayloadTooLargeException) {
            McpStateBus.appendLog("MCP request -> 413 (payload too large)")
            try {
                output?.let { sendJson(it, 413, "Payload Too Large", McpJson.stringify(McpJson.obj("error" to "Request exceeds 4 MB limit")), null, closeConnection = true) }
            } catch (_: Exception) {}
        } catch (e: Exception) {
            McpStateBus.appendLog("MCP HTTP error: ${e.javaClass.simpleName}: ${e.message ?: "malformed frame"}")
            try {
                output?.let { sendJson(it, 400, "Bad Request", McpJson.stringify(McpJson.obj("error" to (e.message ?: "Bad Request"))), null, closeConnection = true) }
            } catch (_: Exception) {}
        } finally {
            runCatching { if (!socket.isClosed) socket.shutdownOutput() }
            runCatching { if (!socket.isClosed) socket.close() }
        }
    }

    private fun normalizeRequestPath(target: String): String {
        val noQuery = target.substringBefore('?')
        if (noQuery.startsWith("http://", ignoreCase = true) || noQuery.startsWith("https://", ignoreCase = true)) {
            val afterScheme = noQuery.substringAfter("://")
            val slash = afterScheme.indexOf('/')
            return if (slash >= 0) afterScheme.substring(slash) else "/"
        }
        return noQuery
    }

    private fun extractProtocolVersion(responseJson: String?): String? {
        if (responseJson.isNullOrBlank() || !responseJson.contains("\"protocolVersion\"")) return null
        return runCatching {
            McpJson.parseObject(responseJson)?.objVal("result")?.str("protocolVersion")
        }.getOrNull()
    }

    private fun handleDirectScreenshot(
        output: OutputStream,
        query: Map<String, String>,
        origin: String?,
        closeConnection: Boolean = true
    ) {
        val pid = query["projectId"]
        if (pid.isNullOrBlank()) {
            sendJson(output, 400, "Bad Request", McpJson.stringify(McpJson.obj("error" to "Missing projectId")), origin, closeConnection = closeConnection)
            return
        }
        val args = McpJson.obj(
            "projectId" to pid,
            "timeMs" to query["timeMs"]?.toLongOrNull(),
            "timeSec" to query["timeSec"]?.toFloatOrNull(),
            "sceneId" to query["sceneId"],
            "sceneProgress" to query["sceneProgress"]?.toFloatOrNull(),
            "width" to query["width"]?.toIntOrNull(),
            "height" to query["height"]?.toIntOrNull(),
            "showOpBounds" to (query["showOpBounds"]?.equals("true", ignoreCase = true) ?: false),
            "format" to (query["format"] ?: "png")
        )
        val rpc = McpJson.stringify(
            McpJson.obj(
                "jsonrpc" to "2.0",
                "id" to 1,
                "method" to "tools/call",
                "params" to McpJson.obj("name" to "render_screenshot", "arguments" to args)
            )
        )
        val resRaw = runBlocking { withTimeout(90_000L) { toolRegistry.handleJsonRpc(rpc) } } ?: "{}"
        val parsed = McpJson.parseObject(resRaw)
        val content = parsed?.objVal("result")?.listVal("content")
        @Suppress("UNCHECKED_CAST")
        val first = content?.firstOrNull() as? Map<String, Any?>
        val b64 = first?.str("data")
        val mime = first?.str("mimeType") ?: "image/png"
        if (b64 == null) {
            sendJson(output, 404, "Not Found", resRaw, origin, closeConnection = closeConnection)
            return
        }
        val imgBytes = decodeBase64(b64)
        sendResponse(output, 200, "OK", mime, imgBytes, origin, closeConnection = closeConnection)
    }

    private fun streamStreamableSseSession(
        socket: Socket,
        output: OutputStream,
        origin: String?,
        sessionId: String
    ) {
        val headers = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/event-stream; charset=utf-8\r\n")
            append("Cache-Control: no-cache, no-transform\r\n")
            append("Connection: keep-alive\r\n")
            append("Mcp-Session-Id: $sessionId\r\n")
            appendCorsHeaders(this, origin)
            append("\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.UTF_8))
        output.flush()

        val client = SseClient(sessionId, socket, output)
        sseClients[sessionId] = client
        try {
            client.sendComment("streamable-http connected")
            runBlocking {
                while (isActive && !socket.isClosed) {
                    delay(15_000L)
                    if (!client.sendComment("keepalive")) break
                }
            }
        } catch (_: Exception) {
        } finally {
            sseClients.remove(sessionId)
            client.close()
        }
    }

    private fun streamSseSession(socket: Socket, output: OutputStream, origin: String?) {
        val sessionId = UUID.randomUUID().toString()
        val headers = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/event-stream; charset=utf-8\r\n")
            append("Cache-Control: no-cache, no-transform\r\n")
            append("Connection: keep-alive\r\n")
            append("Mcp-Session-Id: $sessionId\r\n")
            appendCorsHeaders(this, origin)
            append("\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.UTF_8))
        output.flush()

        val client = SseClient(sessionId, socket, output)
        sseClients[sessionId] = client
        try {
            client.sendEvent("endpoint", "/mcp/messages?sessionId=$sessionId")
            runBlocking {
                while (isActive && !socket.isClosed) {
                    delay(15_000L)
                    if (!client.sendComment("keepalive")) break
                }
            }
        } catch (_: Exception) {
        } finally {
            sseClients.remove(sessionId)
            client.close()
        }
    }

    private fun isAuthorized(headers: Map<String, String>): Boolean {
        if (config.authMode == TunnelAuthMode.NO_AUTH) return true
        val expected = config.authToken.trim()
        if (expected.isEmpty()) return false
        val authHeader = headers["authorization"]?.trim().orEmpty()
        val bearer = if (authHeader.startsWith("Bearer ", ignoreCase = true)) {
            authHeader.substring(7).trim()
        } else {
            headers["x-api-key"]?.trim().orEmpty()
        }
        if (bearer.isEmpty()) return false
        return MessageDigest.isEqual(
            bearer.toByteArray(StandardCharsets.UTF_8),
            expected.toByteArray(StandardCharsets.UTF_8)
        )
    }

    private fun sendOptionsPreflight(output: OutputStream, origin: String?, closeConnection: Boolean = true) {
        val resp = buildString {
            append("HTTP/1.1 204 No Content\r\n")
            append("Content-Length: 0\r\n")
            append("Connection: ").append(if (closeConnection) "close" else "keep-alive").append("\r\n")
            append("Access-Control-Allow-Methods: GET, POST, DELETE, HEAD, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Content-Type, Authorization, X-API-Key, Mcp-Session-Id, Mcp-Protocol-Version, Last-Event-ID, Accept\r\n")
            append("Access-Control-Expose-Headers: Mcp-Session-Id, Mcp-Protocol-Version\r\n")
            appendCorsHeaders(this, origin)
            append("\r\n")
        }
        output.write(resp.toByteArray(StandardCharsets.UTF_8))
        output.flush()
    }

    private fun sendJson(
        output: OutputStream,
        status: Int,
        reason: String,
        json: String,
        origin: String?,
        closeConnection: Boolean = true
    ) {
        sendResponse(
            output = output,
            status = status,
            reason = reason,
            contentType = "application/json; charset=utf-8",
            body = json.toByteArray(StandardCharsets.UTF_8),
            origin = origin,
            closeConnection = closeConnection
        )
    }

    private fun sendResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String?,
        body: ByteArray,
        origin: String?,
        extraHeaders: Map<String, String> = emptyMap(),
        closeConnection: Boolean = true
    ) {
        val header = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            if (!contentType.isNullOrBlank()) {
                append("Content-Type: $contentType\r\n")
            }
            append("Content-Length: ${body.size}\r\n")
            if (closeConnection) {
                append("Connection: close\r\n")
            } else {
                append("Connection: keep-alive\r\n")
                append("Keep-Alive: timeout=30, max=100\r\n")
            }
            append("Cache-Control: no-store\r\n")
            appendCorsHeaders(this, origin)
            for ((k, v) in extraHeaders) {
                append("$k: $v\r\n")
            }
            append("\r\n")
        }
        output.write(header.toByteArray(StandardCharsets.UTF_8))
        if (body.isNotEmpty()) output.write(body)
        output.flush()
    }

    private fun appendCorsHeaders(sb: StringBuilder, origin: String?) {
        if (origin.isNullOrBlank()) return
        if (isSafeLocalOrigin(origin) || origin.startsWith("https://", ignoreCase = true)) {
            sb.append("Access-Control-Allow-Origin: $origin\r\n")
            sb.append("Vary: Origin\r\n")
        }
    }

    private fun isSafeLocalOrigin(origin: String): Boolean {
        val lower = origin.lowercase(Locale.US)
        return lower.startsWith("http://localhost") ||
            lower.startsWith("http://127.0.0.1") ||
            lower.startsWith("https://localhost")
    }

    private class PayloadTooLargeException : IllegalStateException("Body exceeds 4 MB limit")

    private class RateBucket {
        var reqWindowStartMs = System.currentTimeMillis()
        var reqCount = 0
        var failWindowStartMs = System.currentTimeMillis()
        var failCount = 0
    }

    private fun checkRateLimit(clientIp: String, isAuthFailure: Boolean): Boolean {
        if (rateWindows.size > 512) rateWindows.clear()
        val bucket = rateWindows.getOrPut(clientIp) { RateBucket() }
        val now = System.currentTimeMillis()
        synchronized(bucket) {
            if (isAuthFailure) {
                if (now - bucket.failWindowStartMs > 30_000L) {
                    bucket.failWindowStartMs = now
                    bucket.failCount = 0
                }
                bucket.failCount++
                return bucket.failCount <= 20
            } else {
                if (now - bucket.reqWindowStartMs > 10_000L) {
                    bucket.reqWindowStartMs = now
                    bucket.reqCount = 0
                }
                bucket.reqCount++
                return bucket.reqCount <= 120
            }
        }
    }

    private data class HttpRequest(
        val method: String,
        val target: String,
        val httpVersion: String,
        val headers: Map<String, String>,
        val bodyText: String
    )

    private fun readHttpRequest(input: BufferedInputStream, output: OutputStream): HttpRequest? {
        var requestLine: String?
        while (true) {
            requestLine = readLineCrLf(input) ?: return null
            if (requestLine.isNotEmpty()) break
        }
        val parts = requestLine!!.split(' ')
        if (parts.size < 2) return null
        val method = parts[0].uppercase(Locale.US)
        val target = parts[1]
        val httpVersion = parts.getOrElse(2) { "HTTP/1.1" }.uppercase(Locale.US)

        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readLineCrLf(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase(Locale.US)
                val valStr = line.substring(colon + 1).trim()
                val existing = headers[key]
                headers[key] = if (existing != null && key != "authorization" && key != "content-length" && key != "host") {
                    "$existing, $valStr"
                } else {
                    valStr
                }
            }
        }

        val maxBytes = 4 * 1024 * 1024
        val transferEncoding = headers["transfer-encoding"].orEmpty()
        val isChunked = transferEncoding.contains("chunked", ignoreCase = true)
        val rawLen = if (isChunked) 0L else (headers["content-length"]?.toLongOrNull() ?: 0L)
        if (!isChunked && rawLen > maxBytes) throw PayloadTooLargeException()

        if (headers["expect"]?.contains("100-continue", ignoreCase = true) == true) {
            output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
            output.flush()
        }

        val bodyBytes = if (isChunked) {
            readChunkedBody(input, maxBytes)
        } else {
            val contentLen = rawLen.toInt().coerceAtLeast(0)
            if (contentLen > 0) readExactBytes(input, contentLen) else ByteArray(0)
        }
        return HttpRequest(method, target, httpVersion, headers, String(bodyBytes, StandardCharsets.UTF_8))
    }

    private fun readChunkedBody(input: BufferedInputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLineCrLf(input) ?: throw EOFException("Unexpected EOF in chunked body")
            val chunkSize = sizeLine.substringBefore(';').trim().toIntOrNull(16)
                ?: throw IllegalStateException("Invalid chunk size")
            if (chunkSize == 0) {
                while (true) {
                    val trailer = readLineCrLf(input) ?: break
                    if (trailer.isEmpty()) break
                }
                break
            }
            if (out.size() + chunkSize > maxBytes) throw PayloadTooLargeException()
            out.write(readExactBytes(input, chunkSize))
            readLineCrLf(input)
        }
        return out.toByteArray()
    }

    private fun readLineCrLf(input: InputStream): String? {
        val baos = ByteArrayOutputStream()
        var prevCr = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (baos.size() == 0) null else baos.toString(StandardCharsets.UTF_8.name())
            if (b == '\n'.code) {
                val bytes = baos.toByteArray()
                val len = if (prevCr && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, StandardCharsets.UTF_8)
            }
            prevCr = (b == '\r'.code)
            baos.write(b)
            if (baos.size() > 16 * 1024) throw IllegalStateException("Header too long")
        }
    }

    private fun readExactBytes(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            val n = input.read(buf, off, count - off)
            if (n < 0) throw EOFException("Unexpected EOF")
            off += n
        }
        return buf
    }

    private fun parseQuery(qs: String): Map<String, String> {
        if (qs.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in qs.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val k = if (eq >= 0) pair.substring(0, eq) else pair
            val v = if (eq >= 0) pair.substring(eq + 1) else ""
            map[urlDecode(k)] = urlDecode(v)
        }
        return map
    }

    private fun urlDecode(s: String): String =
        try { URLDecoder.decode(s, "UTF-8") } catch (_: Exception) { s }

    private fun decodeBase64(b64: String): ByteArray {
        val clean = b64.trim()
        val rev = IntArray(256) { -1 }
        val table = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        table.forEachIndexed { idx, c -> rev[c.code] = idx }
        val out = ByteArrayOutputStream((clean.length * 3) / 4)
        var acc = 0
        var bits = 0
        for (c in clean) {
            if (c == '=') break
            val v = if (c.code < 256) rev[c.code] else -1
            if (v < 0) continue
            acc = (acc shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((acc ushr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    private class SseClient(
        val id: String,
        private val socket: Socket,
        private val output: OutputStream
    ) {
        @Synchronized
        fun sendEvent(event: String, data: String): Boolean = try {
            val msg = "event: $event\ndata: $data\n\n"
            output.write(msg.toByteArray(StandardCharsets.UTF_8))
            output.flush()
            true
        } catch (_: Exception) {
            false
        }

        @Synchronized
        fun sendComment(text: String): Boolean = try {
            output.write(": $text\n\n".toByteArray(StandardCharsets.UTF_8))
            output.flush()
            true
        } catch (_: Exception) {
            false
        }

        fun close() {
            try { socket.close() } catch (_: Exception) {}
        }
    }
}
