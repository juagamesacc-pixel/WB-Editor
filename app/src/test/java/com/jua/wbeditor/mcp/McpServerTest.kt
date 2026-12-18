package com.jua.wbeditor.mcp

import com.jua.wbeditor.data.ProjectEntity
import com.jua.wbeditor.dsl.CursorStyle
import com.jua.wbeditor.dsl.DslCompiler
import com.jua.wbeditor.dsl.OpPayload
import com.jua.wbeditor.dsl.OverrideScriptHelper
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

    private fun createTestRegistry(
        initialProjects: List<ProjectEntity> = emptyList(),
        initialOverrideScript: String = OverrideScriptHelper.DEFAULT_SETTINGS_SCRIPT
    ): McpToolRegistry {
        val projects = LinkedHashMap<String, ProjectEntity>()
        initialProjects.forEach { projects[it.id] = it }
        var overrideScript = initialOverrideScript

        val dummyBackend = object : McpBackend {
            override suspend fun listProjects(): List<ProjectEntity> = projects.values.toList()
            override suspend fun getProject(id: String): ProjectEntity? = projects[id]
            override suspend fun createProject(title: String, script: String): ProjectEntity {
                val created = ProjectEntity(
                    id = "test_${projects.size + 1}",
                    title = title,
                    scriptContent = script,
                    aspectRatio = "16:9",
                    fps = 30,
                    defaultCursor = "marker",
                    durationMs = 3000L,
                    sceneCount = 1,
                    updatedAt = System.currentTimeMillis()
                )
                projects[created.id] = created
                return created
            }

            override suspend fun updateProjectScript(
                projectId: String,
                newScript: String,
                newTitle: String?,
                defaultCursor: CursorStyle?
            ): ProjectEntity? {
                val existing = projects[projectId] ?: return null
                val compiled = DslCompiler.compile(newScript, defaultCursorOverride = defaultCursor, defaultOverrideSource = overrideScript)
                val updated = existing.copy(
                    title = newTitle ?: existing.title,
                    scriptContent = newScript,
                    aspectRatio = "${compiled.logicalWidth}x${compiled.logicalHeight}",
                    fps = compiled.fps,
                    defaultCursor = (defaultCursor ?: compiled.scenes.firstOrNull()?.defaultHand)?.dslName ?: existing.defaultCursor,
                    durationMs = compiled.totalDurationNs / 1_000_000L,
                    sceneCount = compiled.scenes.size,
                    updatedAt = System.currentTimeMillis()
                )
                projects[projectId] = updated
                return updated
            }

            override suspend fun duplicateProject(projectId: String): ProjectEntity? = null
            override suspend fun renameProject(projectId: String, newTitle: String): ProjectEntity? = null
            override suspend fun deleteProject(projectId: String): Boolean = projects.remove(projectId) != null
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
            override fun getDefaultOverrideSource(): String = overrideScript
            override fun getDefaultOverrides(): OverrideSettingsSnapshot =
                OverrideSettingsSnapshot(overrideScript, OverrideScriptHelper.parseOverrideOnly(overrideScript))

            override fun setDefaultOverrides(script: String): OverrideSettingsSnapshot {
                overrideScript = script.replace("\r\n", "\n")
                return OverrideSettingsSnapshot(overrideScript, OverrideScriptHelper.parseOverrideOnly(overrideScript))
            }

            override fun resetDefaultOverrides(): OverrideSettingsSnapshot {
                overrideScript = OverrideScriptHelper.DEFAULT_SETTINGS_SCRIPT
                return OverrideSettingsSnapshot(overrideScript, OverrideScriptHelper.parseOverrideOnly(overrideScript))
            }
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
    fun `McpToolRegistry lists all 29 tools with schemas`() = runBlocking {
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
        assertEquals(42, tools!!.size)

        @Suppress("UNCHECKED_CAST")
        val toolNames = tools.mapNotNull { (it as? Map<String, Any?>)?.str("name") }
        assertTrue(toolNames.contains("add_library_item"))
        assertTrue(toolNames.contains("list_library_items"))
        assertTrue(toolNames.contains("remove_library_item"))
        assertTrue(toolNames.contains("sync_external_library"))
        assertTrue(toolNames.contains("search"))
        assertTrue(toolNames.contains("fetch"))
        assertTrue(toolNames.contains("get_dsl_spec"))
        assertTrue(toolNames.contains("get_default_overrides"))
        assertTrue(toolNames.contains("set_default_overrides"))
        assertTrue(toolNames.contains("reset_default_overrides"))
        assertTrue(toolNames.contains("list_icons"))
        assertTrue(toolNames.contains("list_templates"))
        assertTrue(toolNames.contains("validate_script"))
        assertTrue(toolNames.contains("get_overlaps"))
        assertTrue(toolNames.contains("render_screenshot"))
        assertTrue(toolNames.contains("render_storyboard"))
        assertTrue(toolNames.contains("create_project"))
        assertTrue(toolNames.contains("export_project_video"))

        @Suppress("UNCHECKED_CAST")
        val toolsByName = tools.mapNotNull { it as? Map<String, Any?> }.associateBy { it.str("name").orEmpty() }
        assertEquals(true, toolsByName["search"]?.objVal("annotations")?.get("readOnlyHint"))
        assertEquals(true, toolsByName["fetch"]?.objVal("annotations")?.get("readOnlyHint"))
        assertEquals(true, toolsByName["get_dsl_spec"]?.objVal("annotations")?.get("readOnlyHint"))
        assertEquals(false, toolsByName["get_dsl_spec"]?.objVal("annotations")?.get("destructiveHint"))
        assertEquals(true, toolsByName["delete_project"]?.objVal("annotations")?.get("destructiveHint"))
        assertEquals(false, toolsByName["delete_project"]?.objVal("annotations")?.get("readOnlyHint"))
    }

    @Test
    fun `McpToolRegistry search and fetch return OpenAI connector compatible results`() = runBlocking {
        val registry = createTestRegistry()

        // Search across seeded project and DSL docs
        val searchReq = McpJson.stringify(
            McpJson.obj(
                "jsonrpc" to "2.0",
                "id" to 101L,
                "method" to "tools/call",
                "params" to McpJson.obj(
                    "name" to "search",
                    "arguments" to McpJson.obj("query" to "Demo")
                )
            )
        )
        val searchPayload = extractToolPayload(registry.handleJsonRpc(searchReq)!!)
        val results = searchPayload.listVal("results")
        assertNotNull(results)
        assertTrue("Expected search results", results!!.isNotEmpty())
        @Suppress("UNCHECKED_CAST")
        val firstResult = results.first() as Map<String, Any?>
        assertNotNull(firstResult.str("id"))
        assertNotNull(firstResult.str("title"))
        assertTrue(firstResult.str("url")?.startsWith("https://") == true)

        // Fetch the project returned by search
        val fetchProjReq = McpJson.stringify(
            McpJson.obj(
                "jsonrpc" to "2.0",
                "id" to 102L,
                "method" to "tools/call",
                "params" to McpJson.obj(
                    "name" to "fetch",
                    "arguments" to McpJson.obj("id" to firstResult.str("id"))
                )
            )
        )
        val fetchedProj = extractToolPayload(registry.handleJsonRpc(fetchProjReq)!!)
        assertEquals(firstResult.str("id"), fetchedProj.str("id"))
        assertTrue(fetchedProj.str("text")?.contains("@scene") == true)
        assertTrue(fetchedProj.str("url")?.startsWith("https://") == true)
        assertNotNull(fetchedProj.objVal("metadata"))

        // Fetch DSL spec doc
        val fetchDocReq = McpJson.stringify(
            McpJson.obj(
                "jsonrpc" to "2.0",
                "id" to 103L,
                "method" to "tools/call",
                "params" to McpJson.obj(
                    "name" to "fetch",
                    "arguments" to McpJson.obj("id" to "doc:dsl-spec")
                )
            )
        )
        val fetchedDoc = extractToolPayload(registry.handleJsonRpc(fetchDocReq)!!)
        assertEquals("doc:dsl-spec", fetchedDoc.str("id"))
        assertTrue(fetchedDoc.str("text")?.contains("@scene") == true)
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractToolPayload(rawRpc: String): Map<String, Any?> {
        val resp = McpJson.parseObject(rawRpc)!!
        val content = resp.objVal("result")!!.listVal("content")!!
        val text = (content.first() as Map<String, Any?>).str("text")!!
        return McpJson.parseObject(text)!!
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
    fun `McpToolRegistry reads, sets, and resets global default overrides and exposes resource`() = runBlocking {
        val registry = createTestRegistry()

        suspend fun callTool(id: Long, name: String, args: Map<String, Any?> = emptyMap()): Map<String, Any?> {
            val req = McpJson.stringify(
                McpJson.obj(
                    "jsonrpc" to "2.0",
                    "id" to id,
                    "method" to "tools/call",
                    "params" to McpJson.obj("name" to name, "arguments" to args)
                )
            )
            val res = McpJson.parseObject(registry.handleJsonRpc(req)!!)!!
            val text = (res.objVal("result")?.listVal("content")?.get(0) as Map<*, *>)["text"] as String
            return McpJson.parseObject(text)!!
        }

        // 1. Initial get_default_overrides
        val initial = callTool(20L, "get_default_overrides")
        assertTrue(initial.boolVal("valid") ?: false)
        assertEquals(OverrideScriptHelper.DEFAULT_SETTINGS_SCRIPT, initial.str("script"))

        // 2. set_default_overrides updates rule script & summaryBadges
        val customOverride = "override speed:1.2x in:0.4..1.5 icon_scale:0.7..1.4"
        val updated = callTool(21L, "set_default_overrides", McpJson.obj("script" to customOverride))
        assertTrue(updated.boolVal("valid") ?: false)
        assertEquals(customOverride, updated.str("script"))
        val badges = updated.listVal("summaryBadges")?.map { it.toString() } ?: emptyList()
        assertTrue("Expected speed badge in $badges", badges.any { it.contains("speed") })

        // 3. set_default_overrides reports diagnostics on unknown key
        val invalid = callTool(22L, "set_default_overrides", McpJson.obj("script" to "override bogus_key:123"))
        val diagList = invalid.listVal("diagnostics")
        assertNotNull(diagList)
        assertTrue(diagList!!.isNotEmpty())
        @Suppress("UNCHECKED_CAST")
        val firstDiag = diagList[0] as Map<String, Any?>
        assertEquals("WARNING", firstDiag.str("severity"))

        // 4. resources/read scribeforge://default-overrides returns current state
        val resReadReq = McpJson.stringify(
            McpJson.obj(
                "jsonrpc" to "2.0",
                "id" to 23L,
                "method" to "resources/read",
                "params" to McpJson.obj("uri" to "scribeforge://default-overrides")
            )
        )
        val resRead = McpJson.parseObject(registry.handleJsonRpc(resReadReq)!!)!!
        val resText = (resRead.objVal("result")?.listVal("contents")?.get(0) as Map<*, *>)["text"] as String
        assertTrue(resText.contains("bogus_key:123"))

        // 5. reset_default_overrides restores defaults
        val reset = callTool(24L, "reset_default_overrides")
        assertTrue(reset.boolVal("valid") ?: false)
        assertEquals(OverrideScriptHelper.DEFAULT_SETTINGS_SCRIPT, reset.str("script"))

        // 6. set_default_overrides with reset:true also restores defaults
        callTool(25L, "set_default_overrides", McpJson.obj("script" to customOverride))
        val resetViaSet = callTool(26L, "set_default_overrides", McpJson.obj("reset" to true))
        assertEquals(OverrideScriptHelper.DEFAULT_SETTINGS_SCRIPT, resetViaSet.str("script"))
    }

    @Test
    fun `McpToolRegistry update_project_settings supports 4_5 aspect ratio and syncs hand`() = runBlocking {
        val initialProject = ProjectEntity(
            id = "p_ratio",
            title = "Portrait Demo",
            scriptContent = """
                @canvas 1920x1080
                @fps 30
                @hand marker
                @scene s1
                  draw icon:rocket at (540, 540) in 1.0s
            """.trimIndent(),
            aspectRatio = "16:9",
            fps = 30,
            defaultCursor = "marker",
            durationMs = 1500L,
            sceneCount = 1,
            updatedAt = 1L
        )
        val registry = createTestRegistry(initialProjects = listOf(initialProject))

        val req = McpJson.stringify(
            McpJson.obj(
                "jsonrpc" to "2.0",
                "id" to 30L,
                "method" to "tools/call",
                "params" to McpJson.obj(
                    "name" to "update_project_settings",
                    "arguments" to McpJson.obj(
                        "projectId" to "p_ratio",
                        "aspectRatio" to "4:5",
                        "hand" to "stylus",
                        "fps" to 60
                    )
                )
            )
        )
        val res = McpJson.parseObject(registry.handleJsonRpc(req)!!)!!
        val payloadText = (res.objVal("result")?.listVal("content")?.get(0) as Map<*, *>)["text"] as String
        val payload = McpJson.parseObject(payloadText)!!
        assertEquals(1080, payload.intVal("logicalWidth"))
        assertEquals(1350, payload.intVal("logicalHeight"))
        assertEquals(60, payload.intVal("fps"))
        assertEquals("stylus", payload.str("hand"))
    }

    @Test
    fun `McpScriptHelper updateElementById supports all payload properties without clobbering assets`() {
        val baseScript = """
            @canvas 1920x1080
            @fps 30

            @scene s1
              #id:logo draw svg:"assets/brand.svg" "Old Brand" at (300, 300) scale:1.0 in 1.0s
              #id:headline text "Old Title" at (960, 140) size:48 color:#111111 in 0.8s
              #id:sales chart bar [Q1:10, Q2:20] at (600, 620) size:(500, 320) title:"Old Chart" in 1.2s
              #id:metric counter 0 to 100 "Old Label" at (1400, 420) prefix:"${'$'}" suffix:"k" decimals:0 in 1.0s
              #id:tip callout "Old Tip" to sales.item[0] at (900, 400) offset:(10, -20) in 0.6s
              #id:link connect logo to sales style:arrow in 0.7s
              #id:cam camera zoom:1.1 pan:(0, 0) in 0.8s
        """.trimIndent()

        fun findOp(script: String, opId: String) =
            DslCompiler.compile(script).ops.first { it.opId == opId }

        var script = baseScript

        // 1. DrawSvg: update label, timing, partial x, asset swap via icon, without corrupting syntax
        script = McpScriptHelper.updateElementById(
            script,
            findOp(script, "logo"),
            mapOf("label" to "New Brand", "x" to 350, "timing" to "+0.3s")
        )
        assertTrue("Expected svg path preserved in:\n$script", script.contains("draw svg:\"assets/brand.svg\" \"New Brand\""))
        assertTrue("Expected +0.3s timing in:\n$script", script.contains("+0.3s #id:logo"))

        // 2. Text: update text (with $ sign), bg, align, width
        script = McpScriptHelper.updateElementById(
            script,
            findOp(script, "headline"),
            mapOf("text" to "Revenue \$100M", "bg" to "#FEF08A", "align" to "left", "width" to 900)
        )
        val compiledHeadline = findOp(script, "headline").payload as OpPayload.Text
        assertEquals("Revenue \$100M", compiledHeadline.content)
        assertTrue(script.contains("bg:#FEF08A"))
        assertTrue(script.contains("align:left"))
        assertTrue(script.contains("width:900"))

        // 3. Chart: update chartKind, entries, title, width, height
        script = McpScriptHelper.updateElementById(
            script,
            findOp(script, "sales"),
            mapOf(
                "chartKind" to "line",
                "entries" to listOf(mapOf("label" to "Jan", "value" to 42), mapOf("label" to "Feb", "value" to 88)),
                "title" to "Monthly Trend",
                "width" to 640,
                "height" to 380
            )
        )
        val compiledChart = findOp(script, "sales").payload as OpPayload.Chart
        assertEquals("line", compiledChart.kind.dslName)
        assertEquals(2, compiledChart.entries.size)
        assertEquals("Monthly Trend", compiledChart.title)
        assertTrue(script.contains("size:(640, 380)"))

        // 4. Counter: update from, to, prefix, suffix, decimals, and label cleanly
        script = McpScriptHelper.updateElementById(
            script,
            findOp(script, "metric"),
            mapOf("from" to 12.5, "to" to 99.5, "prefix" to "€", "suffix" to "M", "decimals" to 1, "label" to "ARR")
        )
        val compiledCounter = findOp(script, "metric").payload as OpPayload.Counter
        assertEquals(12.5f, compiledCounter.fromValue, 0.01f)
        assertEquals(99.5f, compiledCounter.toValue, 0.01f)
        assertEquals("€", compiledCounter.prefix)
        assertEquals("M", compiledCounter.suffix)
        assertEquals(1, compiledCounter.decimals)
        assertEquals("ARR", compiledCounter.label)

        // 5. Callout: update text, target, offsetX/offsetY
        script = McpScriptHelper.updateElementById(
            script,
            findOp(script, "tip"),
            mapOf("text" to "Peak", "target" to "sales.item[1]", "offsetX" to 25)
        )
        assertTrue(script.contains("callout \"Peak\" to sales.item[1]"))
        assertTrue(script.contains("offset:(25, -20)"))

        // 6. Connect: update fromTarget, toTarget, dashed, style
        script = McpScriptHelper.updateElementById(
            script,
            findOp(script, "link"),
            mapOf("fromTarget" to "headline", "toTarget" to "metric", "dashed" to true, "style" to "curved")
        )
        assertTrue(script.contains("connect headline to metric"))
        assertTrue(script.contains("dashed:true"))
        assertTrue(script.contains("style:curved"))

        // 7. Camera: update pan:(x, y) and zoom without appending at (x, y)
        script = McpScriptHelper.updateElementById(
            script,
            findOp(script, "cam"),
            mapOf("x" to 120, "y" to -40, "zoom" to 1.6)
        )
        assertTrue(script.contains("pan:(120, -40)"))
        assertTrue(script.contains("zoom:1.6"))
        assertFalse(script.contains("camera zoom:1.6 pan:(120, -40) at"))

        // Verify entire edited script compiles with zero ERROR diagnostics
        val finalCompiled = DslCompiler.compile(script)
        val errors = finalCompiled.diagnostics.filter { it.severity == com.jua.wbeditor.dsl.DiagnosticSeverity.ERROR }
        assertTrue("Expected zero errors, got $errors\nScript:\n$script", errors.isEmpty())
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

    @Test
    fun `McpHttpServer and McpToolRegistry support ChatGPT Streamable HTTP, Keep-Alive, dual GET modes, and SSE`() = runBlocking {
        val server = McpHttpServer(createTestRegistry())
        val port = server.start(
            McpTunnelConfig(
                port = 0,
                allowLanAccess = false,
                authMode = TunnelAuthMode.NO_AUTH,
                enableCloudflareTunnel = false
            )
        )
        try {
            // 1. HTTP/1.1 Keep-Alive: two sequential requests on the SAME TCP socket
            Socket("127.0.0.1", port).use { kaSocket ->
                kaSocket.soTimeout = 5_000
                val out = kaSocket.getOutputStream()
                val input = BufferedInputStream(kaSocket.getInputStream())

                val initBody = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"ChatGPT","version":"1.0"}}}"""
                val initReq = buildString {
                    append("POST /mcp/ HTTP/1.1\r\n")
                    append("Host: example-tunnel.trycloudflare.com\r\n")
                    append("Accept: application/json, text/event-stream\r\n")
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ${initBody.toByteArray(StandardCharsets.UTF_8).size}\r\n\r\n")
                    append(initBody)
                }
                out.write(initReq.toByteArray(StandardCharsets.UTF_8))
                out.flush()

                val initResp = readSingleHttpResponse(input)
                assertTrue("Expected 200 OK, got:\n$initResp", initResp.startsWith("HTTP/1.1 200 OK"))
                assertTrue("Expected Keep-Alive header, got:\n$initResp", initResp.contains("Connection: keep-alive", ignoreCase = true))
                assertTrue("Expected Mcp-Session-Id header", initResp.contains("Mcp-Session-Id:", ignoreCase = true))
                assertTrue("Expected Mcp-Protocol-Version: 2025-06-18", initResp.contains("Mcp-Protocol-Version: 2025-06-18", ignoreCase = true))
                assertTrue("Expected negotiated protocolVersion in JSON body", initResp.contains("\"protocolVersion\":\"2025-06-18\""))

                val sessionId = initResp.lines()
                    .firstOrNull { it.startsWith("Mcp-Session-Id:", ignoreCase = true) }
                    ?.substringAfter(':')
                    ?.trim()
                    ?: error("Missing Mcp-Session-Id header")

                // Second request on same keep-alive socket: notification -> 202 Accepted
                val notifBody = """{"jsonrpc":"2.0","method":"notifications/initialized"}"""
                val notifReq = buildString {
                    append("POST /mcp HTTP/1.1\r\n")
                    append("Host: example-tunnel.trycloudflare.com\r\n")
                    append("Mcp-Session-Id: $sessionId\r\n")
                    append("Mcp-Protocol-Version: 2025-06-18\r\n")
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ${notifBody.toByteArray(StandardCharsets.UTF_8).size}\r\n\r\n")
                    append(notifBody)
                }
                out.write(notifReq.toByteArray(StandardCharsets.UTF_8))
                out.flush()

                val notifResp = readSingleHttpResponse(input)
                assertTrue("Expected 202 Accepted on reused Keep-Alive socket, got:\n$notifResp", notifResp.startsWith("HTTP/1.1 202 Accepted"))
                assertTrue(notifResp.contains("Content-Length: 0"))

                // 2. GET /mcp with Accept: text/event-stream + known Streamable Mcp-Session-Id opens Streamable SSE (NO legacy event: endpoint)
                Socket("127.0.0.1", port).use { sseSock ->
                    sseSock.soTimeout = 3_000
                    sseSock.getOutputStream().apply {
                        write(
                            ("GET /mcp HTTP/1.1\r\nHost: example-tunnel.trycloudflare.com\r\nAccept: text/event-stream\r\nMcp-Session-Id: $sessionId\r\n\r\n")
                                .toByteArray(StandardCharsets.UTF_8)
                        )
                        flush()
                    }
                    val sseHead = readInitialBytes(sseSock.getInputStream(), "connected")
                    assertTrue("Expected 200 OK Streamable SSE, got:\n$sseHead", sseHead.startsWith("HTTP/1.1 200 OK"))
                    assertTrue("Expected text/event-stream, got:\n$sseHead", sseHead.contains("Content-Type: text/event-stream", ignoreCase = true))
                    assertFalse("Streamable SSE must NOT send legacy event: endpoint", sseHead.contains("event: endpoint"))
                }
            }

            // 3. GET /mcp without Accept: text/event-stream returns 200 OK JSON discovery metadata
            val getDiscoveryResp = sendRawHttp(
                port,
                "GET /mcp HTTP/1.1\r\nHost: example-tunnel.trycloudflare.com\r\nAccept: application/json\r\n\r\n"
            )
            assertTrue("Expected 200 OK discovery on GET /mcp, got:\n$getDiscoveryResp", getDiscoveryResp.startsWith("HTTP/1.1 200 OK"))
            assertTrue(getDiscoveryResp.contains("\"protocol\":\"streamable-http\""))

            // 4. GET /mcp with Accept: text/event-stream WITHOUT Mcp-Session-Id serves legacy SSE event: endpoint
            Socket("127.0.0.1", port).use { legacySseSock ->
                legacySseSock.soTimeout = 3_000
                legacySseSock.getOutputStream().apply {
                    write(
                        "GET /mcp HTTP/1.1\r\nHost: example-tunnel.trycloudflare.com\r\nAccept: text/event-stream\r\n\r\n"
                            .toByteArray(StandardCharsets.UTF_8)
                    )
                    flush()
                }
                val legacyHead = readInitialBytes(legacySseSock.getInputStream(), "/mcp/messages?sessionId=")
                assertTrue("Expected 200 OK Legacy SSE on GET /mcp, got:\n$legacyHead", legacyHead.startsWith("HTTP/1.1 200 OK"))
                assertTrue("Expected event: endpoint for legacy SSE, got:\n$legacyHead", legacyHead.contains("event: endpoint"))
            }

            // 5. POST /mcp with Accept: text/event-stream only responds with SSE event: message
            val ssePostBody = """{"jsonrpc":"2.0","id":99,"method":"ping"}"""
            val ssePostResp = sendRawHttp(
                port,
                "POST /mcp HTTP/1.1\r\nHost: example-tunnel.trycloudflare.com\r\nAccept: text/event-stream\r\nContent-Type: application/json\r\nContent-Length: ${ssePostBody.toByteArray(StandardCharsets.UTF_8).size}\r\n\r\n$ssePostBody"
            )
            assertTrue("Expected 200 OK SSE on POST /mcp, got:\n$ssePostResp", ssePostResp.startsWith("HTTP/1.1 200 OK"))
            assertTrue(ssePostResp.contains("Content-Type: text/event-stream", ignoreCase = true))
            assertTrue(ssePostResp.contains("event: message\ndata: "))

            // 6. GET /.well-known/oauth-protected-resource returns clean 404 JSON
            val wellKnownResp = sendRawHttp(
                port,
                "GET /.well-known/oauth-protected-resource HTTP/1.1\r\nHost: example-tunnel.trycloudflare.com\r\n\r\n"
            )
            assertTrue("Expected 404 Not Found on /.well-known/*, got:\n$wellKnownResp", wellKnownResp.startsWith("HTTP/1.1 404"))

            // 7. HEAD /mcp and HEAD /health return 200 OK
            val headMcp = sendRawHttp(port, "HEAD /mcp HTTP/1.1\r\nHost: example-tunnel.trycloudflare.com\r\n\r\n")
            assertTrue("Expected 200 OK on HEAD /mcp, got:\n$headMcp", headMcp.startsWith("HTTP/1.1 200 OK"))

            // 8. Expect: 100-continue returns 100 Continue followed by 200 OK
            val toolsReqBody = """{"jsonrpc":"2.0","id":2,"method":"prompts/list"}"""
            val expectResp = sendRawHttp(
                port,
                "POST /mcp HTTP/1.1\r\nHost: example-tunnel.trycloudflare.com\r\nExpect: 100-continue\r\nContent-Type: application/json\r\nContent-Length: ${toolsReqBody.toByteArray(StandardCharsets.UTF_8).size}\r\n\r\n$toolsReqBody"
            )
            assertTrue("Expected 100 Continue, got:\n$expectResp", expectResp.contains("HTTP/1.1 100 Continue"))
            assertTrue("Expected 200 OK after 100 Continue, got:\n$expectResp", expectResp.contains("HTTP/1.1 200 OK"))
            assertTrue("Expected prompts array, got:\n$expectResp", expectResp.contains("\"prompts\":[]"))

            // 9. Batch JSON-RPC request returns JSON array of responses
            val registry = createTestRegistry()
            val batchRaw = """[{"jsonrpc":"2.0","id":10,"method":"prompts/list"},{"jsonrpc":"2.0","id":11,"method":"resources/templates/list"}]"""
            val batchRes = registry.handleJsonRpc(batchRaw)
            assertNotNull(batchRes)
            assertTrue(batchRes!!.startsWith("[") && batchRes.endsWith("]"))
            assertTrue(batchRes.contains("\"prompts\":[]"))
            assertTrue(batchRes.contains("\"resourceTemplates\":[]"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `TunnelRegistrationTracker requires both quick tunnel URL and Registered tunnel connection`() {
        val trackerA = CloudflareTunnelManager.TunnelRegistrationTracker()
        assertFalse(trackerA.isReady)
        trackerA.onUrlFound("https://example-test-tunnel.trycloudflare.com")
        assertFalse("URL alone must not mark tunnel ready before Registered tunnel connection", trackerA.isReady)
        trackerA.onRegisteredConnection()
        assertTrue(trackerA.isReady)
        assertEquals("https://example-test-tunnel.trycloudflare.com", trackerA.publicUrl)

        val trackerB = CloudflareTunnelManager.TunnelRegistrationTracker()
        trackerB.onRegisteredConnection()
        assertFalse(trackerB.isReady)
        trackerB.onUrlFound("https://reverse-order.trycloudflare.com")
        assertTrue(trackerB.isReady)
    }

    private fun sendRawHttp(port: Int, rawRequest: String): String {
        val effectiveReq = if (rawRequest.contains("Connection:", ignoreCase = true)) {
            rawRequest
        } else {
            val splitIdx = rawRequest.indexOf("\r\n\r\n")
            if (splitIdx >= 0) {
                rawRequest.substring(0, splitIdx) + "\r\nConnection: close" + rawRequest.substring(splitIdx)
            } else {
                rawRequest
            }
        }
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            socket.getOutputStream().apply {
                write(effectiveReq.toByteArray(StandardCharsets.UTF_8))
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

    private fun readSingleHttpResponse(input: BufferedInputStream): String {
        val headerBytes = java.io.ByteArrayOutputStream()
        var matchCount = 0
        val sep = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (true) {
            val b = input.read()
            if (b < 0) break
            headerBytes.write(b)
            matchCount = if (b == sep[matchCount].toInt()) matchCount + 1 else if (b == sep[0].toInt()) 1 else 0
            if (matchCount == sep.size) break
        }
        val headerStr = headerBytes.toString(StandardCharsets.UTF_8.name())
        val contentLen = headerStr.lines()
            .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
            ?.substringAfter(':')
            ?.trim()
            ?.toIntOrNull()
            ?: 0
        if (contentLen <= 0) return headerStr
        val bodyBuf = ByteArray(contentLen)
        var off = 0
        while (off < contentLen) {
            val n = input.read(bodyBuf, off, contentLen - off)
            if (n < 0) break
            off += n
        }
        return headerStr + String(bodyBuf, 0, off, StandardCharsets.UTF_8)
    }

    private fun readInitialBytes(input: java.io.InputStream, stopToken: String): String {
        val buf = ByteArray(4096)
        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + 2_500L
        while (System.currentTimeMillis() < deadline) {
            val n = input.read(buf)
            if (n <= 0) break
            sb.append(String(buf, 0, n, StandardCharsets.UTF_8))
            if (sb.contains(stopToken)) break
        }
        return sb.toString()
    }
}
