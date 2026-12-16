package com.example.mcp

import com.example.data.ProjectEntity
import com.example.dsl.CursorStyle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.net.Socket
import java.nio.charset.StandardCharsets

class McpServerTest {

    // =========================================================================
    // 1. McpJson Parsing, Serialization & Base64 Tests
    // =========================================================================

    @Test
    fun `McpJson parses primitives, objects and arrays accurately`() {
        val rawJson = """
            {
                "method": "tools/call",
                "params": {
                    "name": "validate_script",
                    "arguments": {
                        "script": "@canvas 1920x1080\n@scene s1\n  draw icon:rocket",
                        "strict": true,
                        "retries": 3,
                        "tag": null
                    }
                },
                "id": 42
            }
        """.trimIndent()

        val parsed = McpJson.parseObject(rawJson)
        assertNotNull(parsed)
        val root = parsed!!

        assertEquals("tools/call", root.str("method"))
        assertEquals(42L, root.longVal("id"))

        val params = root.objVal("params")
        assertNotNull(params)
        assertEquals("validate_script", params!!.str("name"))

        val args = params.objVal("arguments")
        assertNotNull(args)
        assertTrue(args!!.boolVal("strict") ?: false)
        assertEquals(3, args.intVal("retries") ?: 0)
        assertNull(args.str("tag"))
    }

    @Test
    fun `McpJson serializes objects into valid json strings`() {
        val obj = McpJson.obj(
            "jsonrpc" to "2.0",
            "id" to 1L,
            "result" to McpJson.obj(
                "success" to true,
                "count" to 25,
                "tags" to listOf("video", "whiteboard")
            )
        )

        val serialized = McpJson.stringify(obj)
        assertTrue(serialized.contains("\"jsonrpc\":\"2.0\""))
        assertTrue(serialized.contains("\"success\":true"))
        assertTrue(serialized.contains("\"count\":25"))
        assertTrue(serialized.contains("[\"video\",\"whiteboard\"]"))

        // Round-trip parse check
        val reparsed = McpJson.parseObject(serialized)
        assertNotNull(reparsed)
        assertEquals("2.0", reparsed!!.str("jsonrpc"))
        assertEquals(1L, reparsed.longVal("id"))
        val result = reparsed.objVal("result")
        assertNotNull(result)
        assertTrue(result!!.boolVal("success") ?: false)
        assertEquals(2, result.listVal("tags")?.size)
    }

    @Test
    fun `McpJson encodes binary payloads to Base64 accurately`() {
        val originalText = "ScribeForge MCP Agent Protocol v1.0 - Whiteboard Animation DSL"
        val bytes = originalText.toByteArray(Charsets.UTF_8)
        val encoded = McpJson.encodeBase64(bytes)
        assertTrue(encoded.isNotEmpty())
        assertEquals(0, encoded.length % 4)
    }

    // =========================================================================
    // 2. McpScriptHelper DSL Manipulations
    // =========================================================================

    @Test
    fun `buildDefaultScript produces valid compilation script with headers`() {
        val script = McpScriptHelper.buildDefaultScript(
            aspectRatio = "16:9",
            fps = 30,
            theme = "whiteboard_modern",
            hand = "marker",
            font = "sans",
            sceneId = "intro"
        )

        assertTrue(script.contains("@canvas 1920x1080"))
        assertTrue(script.contains("@fps 30"))
        assertTrue(script.contains("@scene intro"))
    }

    @Test
    fun `splitScenes and reassemble preserves scene structures`() {
        val original = """
            @canvas 1920x1080
            @fps 30
            @theme whiteboard_modern

            @scene scene_1 | title:"Introduction"
              draw text:"Hello World" at (960, 540) in 1.0s

            @scene scene_2 | title:"Deep Dive" | dur:3.0s
              draw icon:cloud at (500, 500) in 1.2s
        """.trimIndent()

        val parsedSplit = McpScriptHelper.splitScenes(original)
        assertEquals(2, parsedSplit.scenes.size)
        assertEquals("scene_1", parsedSplit.scenes[0].id)
        assertEquals("scene_2", parsedSplit.scenes[1].id)

        val reassembled = McpScriptHelper.reassemble(parsedSplit)
        assertTrue(reassembled.contains("@scene scene_1"))
        assertTrue(reassembled.contains("@scene scene_2"))
        assertTrue(reassembled.contains("@theme whiteboard_modern"))
    }

    @Test
    fun `splitScenes and reassemble preserves trailing override footer lines`() {
        val scriptWithOverride = """
            @canvas 1920x1080
            @fps 30

            @scene s1
              draw icon:rocket at (400, 400) in 1.0s

            @scene s2
              draw text:"Hello" at (500, 500) in 0.8s

            override icon_scale:0.6..1.8 font_size:24..56 speed:1.2x
        """.trimIndent()

        val parsedSplit = McpScriptHelper.splitScenes(scriptWithOverride)
        assertEquals(2, parsedSplit.scenes.size)
        assertEquals(1, parsedSplit.footerLines.size)
        assertTrue(parsedSplit.footerLines[0].startsWith("override icon_scale:"))

        val withScene3 = McpScriptHelper.addScene(scriptWithOverride, "s3", "#FFF")
        val reSplit = McpScriptHelper.splitScenes(withScene3)
        assertEquals(3, reSplit.scenes.size)
        // Trailing override must remain at the very end of the file
        val lines = withScene3.trim().lines()
        assertTrue("Last non-empty line must be override: ${lines.last()}", lines.last().startsWith("override icon_scale:"))
    }

    @Test
    fun `updateSettings updates canvas, fps, and theme cleanly`() {
        val original = """
            @canvas 1280x720
            @fps 24
            @theme chalkboard

            @scene s1
              draw icon:bulb at (640, 360) in 1.0s
        """.trimIndent()

        val patched = McpScriptHelper.updateSettings(
            script = original,
            width = 1920,
            height = 1080,
            fps = 60,
            theme = "blueprint",
            hand = "pen",
            font = "JetBrainsMono"
        )

        assertTrue(patched.contains("@canvas 1920x1080"))
        assertTrue(patched.contains("@fps 60"))
        assertTrue(patched.contains("@theme blueprint"))
        assertTrue(patched.contains("@hand pen"))
        assertTrue(patched.contains("@font JetBrainsMono"))
        assertFalse(patched.contains("@canvas 1280x720"))
    }

    @Test
    fun `addScene and appendStatementToScene properly inject content`() {
        val baseScript = """
            @canvas 1920x1080
            @fps 30

            @scene s1
              draw icon:rocket at (400, 400) in 1.0s
        """.trimIndent()

        val withScene2 = McpScriptHelper.addScene(
            script = baseScript,
            sceneId = "s2",
            bg = "#F0F4F8"
        )

        assertTrue(withScene2.contains("@scene s2 | bg:#F0F4F8"))

        val statementRes = McpScriptHelper.buildElementStatement(
            mapOf(
                "type" to "chart",
                "id" to "chart_1",
                "chartType" to "bar",
                "data" to "Q1:12, Q2:24, Q3:48",
                "x" to 960,
                "y" to 540,
                "durationSec" to 1.5
            )
        )
        assertTrue(statementRes.isSuccess)
        val statement = statementRes.getOrThrow()

        val appendRes = McpScriptHelper.appendStatementToScene(withScene2, "s2", statement)
        assertTrue(appendRes.isSuccess)
        val withChart = appendRes.getOrThrow()
        assertTrue(withChart.contains("chart bar [Q1:12, Q2:24, Q3:48]"))
    }

    @Test
    fun `patchLines applies 1-based replacement chunk`() {
        val original = """
            line 1
            line 2 - old
            line 3 - old
            line 4
        """.trimIndent()

        val patchRes = McpScriptHelper.patchLines(
            script = original,
            startLine = 2,
            endLine = 3,
            newText = "line 2 & 3 - new"
        )
        assertTrue(patchRes.isSuccess)
        val patched = patchRes.getOrThrow()

        val lines = patched.lines()
        assertEquals(3, lines.size)
        assertEquals("line 1", lines[0])
        assertEquals("line 2 & 3 - new", lines[1])
        assertEquals("line 4", lines[2])
    }

    // =========================================================================
    // 3. McpToolRegistry JSON-RPC 2.0 Dispatch & Tool Execution
    // =========================================================================

    private fun createTestRegistry(): McpToolRegistry {
        val dummyBackend = object : McpBackend {
            override suspend fun listProjects(): List<ProjectEntity> = emptyList()
            override suspend fun getProject(id: String): ProjectEntity? = null
            override suspend fun createProject(title: String, script: String): ProjectEntity =
                ProjectEntity(
                    id = "test_1",
                    title = title,
                    scriptContent = script,
                    aspectRatio = "16:9",
                    fps = 30,
                    defaultCursor = "marker",
                    durationMs = 3000L,
                    sceneCount = 1,
                    updatedAt = System.currentTimeMillis()
                )
            override suspend fun updateProjectScript(projectId: String, newScript: String, newTitle: String?): ProjectEntity? = null
            override suspend fun duplicateProject(projectId: String): ProjectEntity? = null
            override suspend fun renameProject(projectId: String, newTitle: String): ProjectEntity? = null
            override suspend fun deleteProject(projectId: String): Boolean = true
            override suspend fun listProjectAssets(projectId: String): Map<String, List<String>> = emptyMap()
            override suspend fun renderScreenshot(
                projectId: String,
                scriptSource: String,
                timeMs: Long?,
                sceneId: String?,
                sceneProgress: Float?,
                width: Int?,
                height: Int?,
                showOpBounds: Boolean,
                format: String,
                defaultCursor: CursorStyle?
            ): ScreenshotRenderResult = ScreenshotRenderResult(
                base64Data = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
                mimeType = "image/png",
                widthPx = 1920,
                heightPx = 1080,
                timeMs = 0L,
                totalDurationMs = 3000L,
                activeSceneId = "s1",
                activeSceneIndex = 0,
                visibleOps = emptyList()
            )
            override suspend fun startExport(
                projectId: String,
                resolution: String,
                fps: Int,
                includeAudio: Boolean,
                sceneIndex: Int?
            ): Map<String, Any?> = McpJson.obj("started" to true)
            override fun getExportStatus(): Map<String, Any?> = McpJson.obj("status" to "idle")
        }
        return McpToolRegistry(dummyBackend)
    }

    @Test
    fun `McpToolRegistry handles initialize method per MCP protocol`() = runBlocking {
        val registry = createTestRegistry()

        val reqJson = McpJson.stringify(
            McpJson.obj(
                "jsonrpc" to "2.0",
                "id" to 1L,
                "method" to "initialize",
                "params" to McpJson.obj("protocolVersion" to "2024-11-05")
            )
        )

        val rawResponse = registry.handleJsonRpc(reqJson)
        assertNotNull(rawResponse)
        val response = McpJson.parseObject(rawResponse!!)
        assertNotNull(response)

        assertEquals("2.0", response!!.str("jsonrpc"))
        assertEquals(1L, response.longVal("id"))

        val result = response.objVal("result")
        assertNotNull(result)
        assertEquals("2024-11-05", result!!.str("protocolVersion"))
        val serverInfo = result.objVal("serverInfo")
        assertNotNull(serverInfo)
        assertTrue(serverInfo!!.str("name")?.contains("ScribeForge") == true)
        val instructions = result.str("instructions") ?: ""
        assertTrue(instructions.contains("get_overlaps"))
        assertTrue(instructions.contains("culpritSegments"))
    }

    @Test
    fun `McpToolRegistry lists all 26 tools with schemas`() = runBlocking {
        val registry = createTestRegistry()

        val reqJson = McpJson.stringify(
            McpJson.obj(
                "jsonrpc" to "2.0",
                "id" to 2L,
                "method" to "tools/list"
            )
        )

        val rawResponse = registry.handleJsonRpc(reqJson)
        assertNotNull(rawResponse)
        val response = McpJson.parseObject(rawResponse!!)
        assertNotNull(response)

        val result = response!!.objVal("result")
        assertNotNull(result)

        val tools = result!!.listVal("tools")
        assertNotNull(tools)
        assertEquals(26, tools!!.size)

        @Suppress("UNCHECKED_CAST")
        val toolNames = tools.mapNotNull { (it as? Map<String, Any?>)?.str("name") }
        assertTrue(toolNames.contains("get_dsl_spec"))
        assertTrue(toolNames.contains("list_icons"))
        assertTrue(toolNames.contains("list_templates"))
        assertTrue(toolNames.contains("validate_script"))
        assertTrue(toolNames.contains("get_overlaps"))
        assertTrue(toolNames.contains("render_screenshot"))
        assertTrue(toolNames.contains("render_storyboard"))
        assertTrue(toolNames.contains("create_project"))
        assertTrue(toolNames.contains("export_project_video"))
    }

    @Test
    fun `McpToolRegistry executes get_dsl_spec and validate_script tools`() = runBlocking {
        val registry = createTestRegistry()

        // 1. Test get_dsl_spec tool
        val specReqJson = McpJson.stringify(
            McpJson.obj(
                "jsonrpc" to "2.0",
                "id" to 3L,
                "method" to "tools/call",
                "params" to McpJson.obj(
                    "name" to "get_dsl_spec",
                    "arguments" to emptyMap<String, Any?>()
                )
            )
        )

        val rawSpecRes = registry.handleJsonRpc(specReqJson)
        assertNotNull(rawSpecRes)
        val specRes = McpJson.parseObject(rawSpecRes!!)
        assertNotNull(specRes)
        val specResult = specRes!!.objVal("result")
        assertNotNull(specResult)
        val contentList = specResult!!.listVal("content")
        assertNotNull(contentList)
        @Suppress("UNCHECKED_CAST")
        val firstItem = contentList!![0] as Map<String, Any?>
        val specText = firstItem.str("text") ?: ""
        assertTrue(specText.contains("ScribeForge"))
        assertTrue(specText.contains("@canvas"))
        assertTrue(specText.contains("workflow"))
        assertTrue(specText.contains("get_overlaps"))

        // 2. Test validate_script tool on a valid script
        val validScript = """
            @canvas 1920x1080
            @fps 30
            @scene s1
              #id:hero draw icon:rocket at (500, 500) in 1.0s
        """.trimIndent()

        val validateReqJson = McpJson.stringify(
            McpJson.obj(
                "jsonrpc" to "2.0",
                "id" to 4L,
                "method" to "tools/call",
                "params" to McpJson.obj(
                    "name" to "validate_script",
                    "arguments" to McpJson.obj("script" to validScript)
                )
            )
        )

        val rawValRes = registry.handleJsonRpc(validateReqJson)
        assertNotNull(rawValRes)
        val validateRes = McpJson.parseObject(rawValRes!!)
        assertNotNull(validateRes)
        val valResultText = (validateRes!!.objVal("result")?.listVal("content")?.get(0) as? Map<String, Any?>)?.str("text")
        assertNotNull(valResultText)
        val valJson = McpJson.parseObject(valResultText!!)
        assertNotNull(valJson)
        assertTrue(valJson!!.boolVal("valid") ?: false)
        assertEquals(1, valJson.intVal("sceneCount") ?: 0)
        assertEquals(1, valJson.intVal("opCount") ?: 0)
        assertEquals(0, valJson.intVal("overlapCount") ?: -1)
    }

    @Test
    fun `McpToolRegistry get_overlaps exposes overlapping lines and culpritSegments`() = runBlocking {
        val registry = createTestRegistry()
        val collidingScript = """
            @canvas 1920x1080
            @scene transformer
              #id:net draw icon:cpu "NEURAL NETWORK" at (1100, 540) scale:2.1 in 1.0s
              text "Multiple layers progressively transform information." at (1100, 740) size:36 in 0.8s
        """.trimIndent()

        val reqJson = McpJson.stringify(
            McpJson.obj(
                "jsonrpc" to "2.0",
                "id" to 15L,
                "method" to "tools/call",
                "params" to McpJson.obj(
                    "name" to "get_overlaps",
                    "arguments" to McpJson.obj("script" to collidingScript)
                )
            )
        )

        val rawRes = registry.handleJsonRpc(reqJson)
        assertNotNull(rawRes)
        val res = McpJson.parseObject(rawRes!!)
        val text = (res?.objVal("result")?.listVal("content")?.get(0) as? Map<*, *>)?.get("text") as? String
        assertNotNull(text)
        val payload = McpJson.parseObject(text!!)
        assertNotNull(payload)
        assertTrue(payload!!.boolVal("hasOverlaps") ?: false)
        assertEquals(2, payload.intVal("overlapCount") ?: 0)

        val overlaps = payload.listVal("overlaps")
        assertNotNull(overlaps)
        assertEquals(2, overlaps!!.size)
        @Suppress("UNCHECKED_CAST")
        val firstOverlap = overlaps[0] as Map<String, Any?>
        assertEquals(3, firstOverlap.intVal("line"))
        val culprits = firstOverlap.listVal("culpritSegments")
        assertNotNull(culprits)
        assertTrue(culprits!!.isNotEmpty())
        @Suppress("UNCHECKED_CAST")
        val snippets = culprits.mapNotNull { (it as? Map<String, Any?>)?.str("snippet") }
        assertTrue("Expected at (...) culprit, got $snippets", snippets.any { it.contains("at (1100, 540)") })
        assertTrue("Expected scale:2.1 culprit, got $snippets", snippets.any { it.contains("scale:2.1") })
    }

    @Test
    fun `McpToolRegistry returns standard JSON-RPC error for unknown method`() = runBlocking {
        val registry = createTestRegistry()

        val reqJson = McpJson.stringify(
            McpJson.obj(
                "jsonrpc" to "2.0",
                "id" to 99L,
                "method" to "unknown/method"
            )
        )

        val rawRes = registry.handleJsonRpc(reqJson)
        assertNotNull(rawRes)
        val res = McpJson.parseObject(rawRes!!)
        assertNotNull(res)
        val error = res!!.objVal("error")
        assertNotNull(error)
        assertEquals(-32601L, error!!.longVal("code"))
        assertTrue(error.str("message")?.contains("Method not found") == true)
    }

    @Test
    fun `McpHttpServer enforces Bearer auth, chunked body decoding, 413 payload cap, and safe CORS`() {
        val server = McpHttpServer(createTestRegistry())
        val port = server.start(
            McpTunnelConfig(
                port = 0,
                allowLanAccess = false,
                authMode = TunnelAuthMode.TOKEN_AUTH,
                authToken = "sf_test_token_123",
                enableCloudflareTunnel = false
            )
        )
        try {
            // 1. Unauthenticated POST /mcp returns 401
            val unauthResp = sendRawHttp(
                port,
                "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nContent-Length: 2\r\n\r\n{}"
            )
            assertTrue("Expected 401, got: $unauthResp", unauthResp.startsWith("HTTP/1.1 401"))

            // 2. Chunked POST /mcp with Bearer token decodes body and returns 200
            val rpcBody = """{"jsonrpc":"2.0","id":7,"method":"initialize"}"""
            val hexLen = Integer.toHexString(rpcBody.toByteArray(StandardCharsets.UTF_8).size)
            val chunkedReq = buildString {
                append("POST /mcp HTTP/1.1\r\n")
                append("Host: 127.0.0.1:$port\r\n")
                append("Authorization: Bearer sf_test_token_123\r\n")
                append("Origin: http://127.0.0.1:3000\r\n")
                append("Transfer-Encoding: chunked\r\n\r\n")
                append("$hexLen\r\n$rpcBody\r\n0\r\n\r\n")
            }
            val chunkedResp = sendRawHttp(port, chunkedReq)
            assertTrue("Expected 200, got: $chunkedResp", chunkedResp.startsWith("HTTP/1.1 200"))
            assertTrue(chunkedResp.contains("Access-Control-Allow-Origin: http://127.0.0.1:3000"))
            assertFalse(chunkedResp.contains("Access-Control-Allow-Origin: *"))
            assertTrue(chunkedResp.contains("2024-11-05"))

            // 3. Oversized Content-Length (> 4 MB) returns 413 Payload Too Large
            val tooBigResp = sendRawHttp(
                port,
                "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nAuthorization: Bearer sf_test_token_123\r\nContent-Length: 5000000\r\n\r\n"
            )
            assertTrue("Expected 413, got: $tooBigResp", tooBigResp.startsWith("HTTP/1.1 413"))
        } finally {
            server.shutdown()
        }
    }

    private fun sendRawHttp(port: Int, rawRequest: String): String {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            socket.getOutputStream().apply {
                write(rawRequest.toByteArray(StandardCharsets.UTF_8))
                flush()
            }
            val input = BufferedInputStream(socket.getInputStream())
            val buf = ByteArray(16 * 1024)
            val total = StringBuilder()
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total.append(String(buf, 0, n, StandardCharsets.UTF_8))
            }
            return total.toString()
        }
    }
}
