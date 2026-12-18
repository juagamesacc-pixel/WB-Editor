package com.jua.wbeditor.mcp

import android.content.Context
import com.jua.wbeditor.data.ProjectEntity
import com.jua.wbeditor.data.ProjectRepository
import com.jua.wbeditor.dsl.CompiledTimeline
import com.jua.wbeditor.dsl.CursorStyle
import com.jua.wbeditor.dsl.DslCompiler
import com.jua.wbeditor.dsl.LlmPromptSpec
import com.jua.wbeditor.dsl.OpPayload
import com.jua.wbeditor.dsl.OverlapIssue
import com.jua.wbeditor.dsl.StarterTemplate
import com.jua.wbeditor.dsl.TimelineOp
import com.jua.wbeditor.encoder.EncoderProfileSelector
import com.jua.wbeditor.encoder.ExportCodec
import com.jua.wbeditor.encoder.ExportForegroundService
import com.jua.wbeditor.encoder.ExportJobRequest
import com.jua.wbeditor.encoder.ExportResolution
import com.jua.wbeditor.encoder.ExportStateBus
import com.jua.wbeditor.encoder.ExportStatus
import com.jua.wbeditor.svg.BundledIconCatalog
import com.jua.wbeditor.svg.SvgAssetRepository
import java.util.Locale
import kotlin.math.roundToInt

data class OverrideSettingsSnapshot(
    val script: String,
    val parseResult: com.jua.wbeditor.dsl.OverrideParseResult
)

interface McpBackend {
    suspend fun listProjects(): List<ProjectEntity>
    suspend fun getProject(id: String): ProjectEntity?
    suspend fun createProject(title: String, script: String): ProjectEntity
    suspend fun updateProjectScript(
        projectId: String,
        newScript: String,
        newTitle: String? = null,
        defaultCursor: CursorStyle? = null
    ): ProjectEntity?
    suspend fun duplicateProject(projectId: String): ProjectEntity?
    suspend fun renameProject(projectId: String, newTitle: String): ProjectEntity?
    suspend fun deleteProject(projectId: String): Boolean
    suspend fun listProjectAssets(projectId: String): Map<String, List<String>>
    suspend fun renderScreenshot(
        projectId: String,
        scriptSource: String,
        timeMs: Long?,
        sceneId: String?,
        sceneProgress: Float?,
        width: Int?,
        height: Int?,
        showOpBounds: Boolean,
        format: String,
        defaultCursor: CursorStyle? = null
    ): ScreenshotRenderResult
    suspend fun startExport(
        projectId: String,
        resolution: String,
        fps: Int,
        includeAudio: Boolean,
        sceneIndex: Int?
    ): Map<String, Any?>
    fun getExportStatus(): Map<String, Any?>
    fun cancelExport(jobId: String? = null): Map<String, Any?> = McpJson.obj("cancelled" to false)
    fun readExportVideoBytes(jobId: String? = null): Pair<String, ByteArray>? = null
    suspend fun importAsset(projectId: String, kind: String, filename: String, bytes: ByteArray): Result<String> =
        Result.failure(UnsupportedOperationException("Asset import not supported"))
    suspend fun addLibraryItem(
        kind: String,
        name: String,
        category: String = "Custom",
        description: String = "",
        paths: List<String> = emptyList(),
        svgText: String? = null,
        bytes: ByteArray? = null,
        dsl: String? = null,
        sourcePath: String? = null
    ): Result<Map<String, Any?>> =
        Result.failure(UnsupportedOperationException("Persistent library not supported"))
    suspend fun listLibraryItems(): Map<String, Any?> = McpJson.obj(
        "publicPath" to "Documents/ScribeForge/Library",
        "icons" to emptyList<Any>(),
        "svgs" to emptyList<String>(),
        "images" to emptyList<String>(),
        "items" to emptyList<Any>(),
        "sfx" to emptyList<String>(),
        "audio" to emptyList<String>()
    )
    suspend fun removeLibraryItem(kind: String, name: String): Boolean = false
    suspend fun syncExternalLibrary(): Map<String, Any?> = McpJson.obj("synced" to false)
    suspend fun listDownloadsAudio(extensionFilter: String? = "mp3", query: String? = null): Map<String, Any?> = McpJson.obj(
        "permissionGranted" to false,
        "downloadsDir" to "",
        "count" to 0,
        "files" to emptyList<Any>()
    )
    suspend fun importDownloadsAudio(
        pathOrName: String,
        projectId: String? = null,
        saveToLibrary: String? = null,
        customName: String? = null
    ): Result<Map<String, Any?>> =
        Result.failure(UnsupportedOperationException("Downloads audio import not supported"))
    fun getDefaultOverrideSource(): String? = null
    fun getDefaultOverrides(): OverrideSettingsSnapshot? = null
    fun setDefaultOverrides(script: String): OverrideSettingsSnapshot? = null
    fun resetDefaultOverrides(): OverrideSettingsSnapshot? = null
}

class AndroidMcpBackend(
    private val context: Context,
    private val projectRepo: ProjectRepository,
    private val svgRepo: SvgAssetRepository,
    private val screenshotRenderer: ScreenshotRenderer,
    val overrideSettingsRepo: com.jua.wbeditor.data.OverrideSettingsRepository? = null,
    val persistentLibrary: com.jua.wbeditor.svg.PersistentAssetLibrary? = null
) : McpBackend {
    override fun getDefaultOverrideSource(): String? = overrideSettingsRepo?.currentScript()

    override fun getDefaultOverrides(): OverrideSettingsSnapshot? =
        overrideSettingsRepo?.let { OverrideSettingsSnapshot(it.currentScript(), it.parsedResult.value) }

    override fun setDefaultOverrides(script: String): OverrideSettingsSnapshot? =
        overrideSettingsRepo?.let {
            val parsed = it.saveScript(script)
            OverrideSettingsSnapshot(it.currentScript(), parsed)
        }

    override fun resetDefaultOverrides(): OverrideSettingsSnapshot? =
        overrideSettingsRepo?.let {
            val def = it.resetToDefault()
            OverrideSettingsSnapshot(def, it.parsedResult.value)
        }

    override suspend fun listProjects(): List<ProjectEntity> {
        projectRepo.ensureSeeded()
        return projectRepo.getAllProjectsOnce()
    }

    override suspend fun getProject(id: String): ProjectEntity? = projectRepo.getProject(id)

    override suspend fun createProject(title: String, script: String): ProjectEntity =
        projectRepo.createCustomProject(title, script)

    override suspend fun updateProjectScript(
        projectId: String,
        newScript: String,
        newTitle: String?,
        defaultCursor: CursorStyle?
    ): ProjectEntity? = projectRepo.updateScriptFromAgent(projectId, newScript, newTitle, defaultCursor)

    override suspend fun duplicateProject(projectId: String): ProjectEntity? {
        val src = projectRepo.getProject(projectId) ?: return null
        return projectRepo.duplicateProject(src)
    }

    override suspend fun renameProject(projectId: String, newTitle: String): ProjectEntity? {
        val src = projectRepo.getProject(projectId) ?: return null
        projectRepo.renameProject(src, newTitle)
        return projectRepo.getProject(projectId)
    }

    override suspend fun deleteProject(projectId: String): Boolean {
        projectRepo.getProject(projectId) ?: return false
        projectRepo.deleteProject(projectId)
        return true
    }

    override suspend fun listProjectAssets(projectId: String): Map<String, List<String>> = mapOf(
        "svgs" to svgRepo.listProjectSvgs(projectId),
        "images" to projectRepo.listProjectImages(projectId),
        "audio" to projectRepo.listProjectAudio(projectId)
    )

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
    ): ScreenshotRenderResult = screenshotRenderer.renderFrame(
        projectId = projectId,
        scriptSource = scriptSource,
        timeMs = timeMs,
        sceneId = sceneId,
        sceneProgress = sceneProgress,
        requestedWidth = width,
        requestedHeight = height,
        showOpBounds = showOpBounds,
        format = format,
        defaultCursorOverride = defaultCursor
    )

    override suspend fun startExport(
        projectId: String,
        resolution: String,
        fps: Int,
        includeAudio: Boolean,
        sceneIndex: Int?
    ): Map<String, Any?> {
        val project = projectRepo.getProject(projectId)
            ?: return McpJson.obj("started" to false, "error" to "Project '$projectId' not found")
        val compiled = DslCompiler.compile(project.scriptContent, defaultOverrideSource = getDefaultOverrideSource())
        val blockingErrors = compiled.diagnostics.filter { it.severity == com.jua.wbeditor.dsl.DiagnosticSeverity.ERROR }
        if (blockingErrors.isNotEmpty()) {
            return McpJson.obj(
                "started" to false,
                "error" to "Blocking DSL errors prevent export (${blockingErrors.size} error(s)). Fix errors and re-validate first.",
                "blockingErrors" to blockingErrors.map {
                    McpJson.obj(
                        "line" to it.line,
                        "code" to it.code,
                        "message" to it.message,
                        "suggestedFix" to it.suggestedFix
                    )
                }
            )
        }
        val resEnum = when (resolution.lowercase(Locale.US)) {
            "720", "720p", "hd" -> ExportResolution.HD_720
            "4k", "2160", "2160p", "uhd" -> ExportResolution.UHD_4K
            else -> ExportResolution.FHD_1080
        }
        val preset = EncoderProfileSelector.probePreset(
            res = resEnum,
            fps = fps.coerceIn(24, 60),
            codec = ExportCodec.AVC,
            logicalWidth = compiled.logicalWidth,
            logicalHeight = compiled.logicalHeight
        )
        if (!preset.supported) {
            return McpJson.obj("started" to false, "error" to (preset.supportNote ?: "Unsupported preset on this device"))
        }
        val validSceneIdx = sceneIndex?.takeIf { it in compiled.scenes.indices }
        val request = ExportJobRequest(
            projectId = project.id,
            projectTitle = project.title,
            scriptSource = project.scriptContent,
            preset = preset.copy(includeAudio = includeAudio, sceneIndexOnly = validSceneIdx),
            defaultCursor = project.defaultCursor,
            defaultOverrideSource = getDefaultOverrideSource()
        )
        ExportForegroundService.startExport(
            context = context,
            request = request
        )
        return McpJson.obj(
            "started" to true,
            "jobId" to request.jobId,
            "projectId" to project.id,
            "resolution" to preset.resolution.label,
            "fps" to preset.fps,
            "sceneIndex" to validSceneIdx
        )
    }

    override fun getExportStatus(): Map<String, Any?> = when (val st = ExportStateBus.state.value) {
        is ExportStatus.Idle -> McpJson.obj("status" to "idle")
        is ExportStatus.Running -> McpJson.obj(
            "status" to "running",
            "jobId" to st.jobId,
            "projectId" to st.projectId,
            "phase" to st.phase,
            "progress" to st.progress,
            "currentFrame" to st.currentFrame,
            "totalFrames" to st.totalFrames
        )
        is ExportStatus.Completed -> McpJson.obj(
            "status" to "completed",
            "jobId" to st.jobId,
            "projectId" to st.projectId,
            "displayName" to st.displayName,
            "mediaUri" to st.mediaUri.toString(),
            "downloadUrl" to "/export/${st.jobId.ifBlank { "latest" }}.mp4",
            "totalFrames" to st.totalFrames,
            "elapsedMs" to st.elapsedMs
        )
        is ExportStatus.Failed -> McpJson.obj(
            "status" to "failed",
            "jobId" to st.jobId,
            "projectId" to st.projectId,
            "message" to st.message
        )
    }

    override fun cancelExport(jobId: String?): Map<String, Any?> {
        val current = ExportStateBus.state.value
        if (current !is ExportStatus.Running) {
            return McpJson.obj("cancelled" to false, "reason" to "No export currently running")
        }
        if (jobId != null && current.jobId.isNotBlank() && current.jobId != jobId) {
            return McpJson.obj("cancelled" to false, "reason" to "Active jobId is '${current.jobId}', not '$jobId'")
        }
        ExportStateBus.requestCancel()
        val intent = android.content.Intent(context, ExportForegroundService::class.java).apply {
            action = ExportForegroundService.ACTION_CANCEL
        }
        context.startService(intent)
        return McpJson.obj("cancelled" to true, "jobId" to current.jobId, "projectId" to current.projectId)
    }

    override fun readExportVideoBytes(jobId: String?): Pair<String, ByteArray>? {
        val completed = if (!jobId.isNullOrBlank()) {
            ExportStateBus.getCompletedJob(jobId)
                ?: (ExportStateBus.state.value as? ExportStatus.Completed)?.takeIf { it.jobId == jobId }
        } else {
            ExportStateBus.state.value as? ExportStatus.Completed
        } ?: return null
        val bytes = context.contentResolver.openInputStream(completed.mediaUri)?.use { it.readBytes() }
            ?: return null
        return completed.displayName to bytes
    }

    override suspend fun importAsset(projectId: String, kind: String, filename: String, bytes: ByteArray): Result<String> {
        return when (kind.lowercase(Locale.US)) {
            "svg" -> projectRepo.importSvgBytes(projectId, bytes, filename)
            "image", "png", "jpg", "jpeg", "webp" -> projectRepo.importImageBytes(projectId, bytes, filename)
            "audio", "mp3", "wav", "m4a", "ogg" -> projectRepo.importAudioBytes(projectId, bytes, filename)
            else -> Result.failure(IllegalArgumentException("Unsupported asset kind '$kind'. Use svg, image, or audio."))
        }
    }

    override suspend fun addLibraryItem(
        kind: String,
        name: String,
        category: String,
        description: String,
        paths: List<String>,
        svgText: String?,
        bytes: ByteArray?,
        dsl: String?,
        sourcePath: String?
    ): Result<Map<String, Any?>> {
        val lib = persistentLibrary
            ?: return Result.failure(IllegalStateException("Persistent library unavailable"))
        val parsedKind = com.jua.wbeditor.svg.LibraryItemKind.parse(kind)
            ?: return Result.failure(IllegalArgumentException("Unsupported kind '$kind'. Use icon, svg, image, item, sfx, or audio."))
        return when (parsedKind) {
            com.jua.wbeditor.svg.LibraryItemKind.ICON -> {
                lib.addIcon(name, category, paths, svgText).map { icon ->
                    McpJson.obj(
                        "saved" to true,
                        "kind" to "icon",
                        "name" to icon.name,
                        "category" to icon.category,
                        "pathCount" to icon.paths.size,
                        "dslUsage" to "draw icon:${icon.name}",
                        "publicPath" to "${lib.publicRelativeRoot}/icons/${icon.name}.json"
                    )
                }
            }
            com.jua.wbeditor.svg.LibraryItemKind.SVG -> {
                val raw = bytes ?: svgText?.toByteArray(Charsets.UTF_8)
                    ?: return Result.failure(IllegalArgumentException("Provide 'svgText' or 'contentBase64' for svg"))
                lib.addSvg(name, raw).map { saved ->
                    McpJson.obj(
                        "saved" to true,
                        "kind" to "svg",
                        "filename" to saved,
                        "dslUsage" to "draw svg:\"$saved\"",
                        "publicPath" to "${lib.publicRelativeRoot}/svgs/$saved"
                    )
                }
            }
            com.jua.wbeditor.svg.LibraryItemKind.IMAGE -> {
                val raw = bytes
                    ?: return Result.failure(IllegalArgumentException("Provide 'contentBase64' for image"))
                lib.addImage(name, raw).map { saved ->
                    McpJson.obj(
                        "saved" to true,
                        "kind" to "image",
                        "filename" to saved,
                        "dslUsage" to "draw image:\"$saved\"",
                        "publicPath" to "${lib.publicRelativeRoot}/images/$saved"
                    )
                }
            }
            com.jua.wbeditor.svg.LibraryItemKind.ITEM -> {
                val snippet = dsl ?: return Result.failure(IllegalArgumentException("Provide 'dsl' snippet for item"))
                lib.addDslItem(name, category, description, snippet).map { item ->
                    McpJson.obj(
                        "saved" to true,
                        "kind" to "item",
                        "name" to item.name,
                        "category" to item.category,
                        "description" to item.description,
                        "publicPath" to "${lib.publicRelativeRoot}/items/${item.name}.json"
                    )
                }
            }
            com.jua.wbeditor.svg.LibraryItemKind.SFX -> {
                val resolved = resolveAudioBytesForLibrary(bytes, sourcePath, name)
                    .getOrElse { return Result.failure(it) }
                lib.addSfx(resolved.first, resolved.second).map { saved ->
                    McpJson.obj(
                        "saved" to true,
                        "kind" to "sfx",
                        "filename" to saved,
                        "dslUsage" to "sfx \"$saved\"",
                        "publicPath" to "${lib.publicRelativeRoot}/SFX/$saved"
                    )
                }
            }
            com.jua.wbeditor.svg.LibraryItemKind.AUDIO -> {
                val resolved = resolveAudioBytesForLibrary(bytes, sourcePath, name)
                    .getOrElse { return Result.failure(it) }
                lib.addAudio(resolved.first, resolved.second).map { saved ->
                    McpJson.obj(
                        "saved" to true,
                        "kind" to "audio",
                        "filename" to saved,
                        "dslUsage" to "@scene s1 | music:\"$saved\"",
                        "publicPath" to "${lib.publicRelativeRoot}/Audio/$saved"
                    )
                }
            }
        }
    }

    private fun resolveAudioBytesForLibrary(
        bytes: ByteArray?,
        sourcePath: String?,
        targetName: String
    ): Result<Pair<String, ByteArray>> {
        if (bytes != null) return Result.success(targetName to bytes)
        val src = sourcePath?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalArgumentException("Provide 'contentBase64' or 'sourcePath' (e.g. from list_downloads_audio)"))
        return com.jua.wbeditor.audio.DownloadsAudioScanner.readAudioBytes(context, src).map { (origName, data) ->
            val ext = origName.substringAfterLast('.', "mp3")
            val finalName = if (targetName.contains('.')) targetName else "$targetName.$ext"
            finalName to data
        }
    }

    override suspend fun listLibraryItems(): Map<String, Any?> {
        val lib = persistentLibrary
        val customIcons = BundledIconCatalog.customIconsList()
        return McpJson.obj(
            "publicPath" to (lib?.publicRelativeRoot ?: "Documents/ScribeForge/Library"),
            "linkedFolderUri" to lib?.linkedTreeUri()?.toString(),
            "icons" to customIcons.map { McpJson.obj("name" to it.name, "category" to it.category, "dsl" to "draw icon:${it.name}") },
            "svgs" to (lib?.listLibrarySvgs() ?: emptyList()),
            "images" to (lib?.listLibraryImages() ?: emptyList()),
            "items" to (lib?.listCustomItems()?.map {
                McpJson.obj("name" to it.name, "category" to it.category, "description" to it.description, "dsl" to it.dsl)
            } ?: emptyList()),
            "sfx" to (lib?.listLibrarySfx() ?: emptyList()),
            "audio" to (lib?.listLibraryAudio() ?: emptyList())
        )
    }

    override suspend fun listDownloadsAudio(extensionFilter: String?, query: String?): Map<String, Any?> {
        val permitted = com.jua.wbeditor.audio.DownloadsAudioScanner.hasAudioReadPermission(context)
        val entries = com.jua.wbeditor.audio.DownloadsAudioScanner.listDownloadsAudio(context, extensionFilter, query)
        return McpJson.obj(
            "permissionGranted" to permitted,
            "downloadsDir" to com.jua.wbeditor.audio.DownloadsAudioScanner.downloadsDirectory().absolutePath,
            "count" to entries.size,
            "files" to entries.map { e ->
                McpJson.obj(
                    "name" to e.name,
                    "path" to e.path,
                    "uri" to e.uri,
                    "sizeBytes" to e.sizeBytes,
                    "durationMs" to e.durationMs,
                    "mimeType" to e.mimeType,
                    "musicDsl" to "music:\"${e.path}\"",
                    "sfxDsl" to "sfx \"${e.path}\""
                )
            }
        )
    }

    override suspend fun importDownloadsAudio(
        pathOrName: String,
        projectId: String?,
        saveToLibrary: String?,
        customName: String?
    ): Result<Map<String, Any?>> {
        val (origName, data) = com.jua.wbeditor.audio.DownloadsAudioScanner.readAudioBytes(context, pathOrName)
            .getOrElse { return Result.failure(it) }
        val targetName = customName?.takeIf { it.isNotBlank() }?.let {
            if (it.contains('.')) it else "$it.${origName.substringAfterLast('.', "mp3")}"
        } ?: origName

        var projectSaved: String? = null
        if (!projectId.isNullOrBlank()) {
            projectSaved = projectRepo.importAudioBytes(projectId, data, targetName)
                .getOrElse { return Result.failure(it) }
        }

        var librarySaved: String? = null
        var libraryPath: String? = null
        val lib = persistentLibrary
        if (lib != null && !saveToLibrary.isNullOrBlank()) {
            when (saveToLibrary.trim().lowercase(Locale.US)) {
                "sfx" -> {
                    librarySaved = lib.addSfx(targetName, data).getOrElse { return Result.failure(it) }
                    libraryPath = "${lib.publicRelativeRoot}/SFX/$librarySaved"
                }
                "audio", "music" -> {
                    librarySaved = lib.addAudio(targetName, data).getOrElse { return Result.failure(it) }
                    libraryPath = "${lib.publicRelativeRoot}/Audio/$librarySaved"
                }
                else -> return Result.failure(IllegalArgumentException("saveToLibrary must be 'sfx' or 'audio'"))
            }
        }

        return Result.success(
            McpJson.obj(
                "imported" to true,
                "filename" to (librarySaved ?: projectSaved ?: targetName),
                "projectId" to projectId,
                "projectAsset" to projectSaved,
                "librarySaved" to librarySaved,
                "libraryPath" to libraryPath,
                "dslMusicUsage" to "@scene s1 | music:\"${librarySaved ?: projectSaved ?: targetName}\"",
                "dslSfxUsage" to "sfx \"${librarySaved ?: projectSaved ?: targetName}\""
            )
        )
    }

    override suspend fun removeLibraryItem(kind: String, name: String): Boolean {
        val lib = persistentLibrary ?: return false
        val parsed = com.jua.wbeditor.svg.LibraryItemKind.parse(kind) ?: return false
        return lib.removeItem(parsed, name)
    }

    override suspend fun syncExternalLibrary(): Map<String, Any?> {
        val lib = persistentLibrary ?: return McpJson.obj("synced" to false)
        val summary = lib.syncFromExternal()
        return McpJson.obj(
            "synced" to true,
            "iconsCount" to summary.iconsCount,
            "svgsCount" to summary.svgsCount,
            "imagesCount" to summary.imagesCount,
            "itemsCount" to summary.itemsCount,
            "sfxCount" to summary.sfxCount,
            "audioCount" to summary.audioCount,
            "restoredFromExternal" to summary.restoredFromExternal,
            "publicPath" to summary.publicPath,
            "linkedFolderUri" to summary.linkedFolderUri
        )
    }
}

class McpToolRegistry(private val backend: McpBackend) {

    private val scriptUndoHistory = java.util.concurrent.ConcurrentHashMap<String, ArrayDeque<String>>()

    fun readExportVideoBytes(jobId: String?): Pair<String, ByteArray>? = backend.readExportVideoBytes(jobId)

    private fun sha256(text: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun pushUndo(projectId: String, previousScript: String) {
        val stack = scriptUndoHistory.getOrPut(projectId) { ArrayDeque() }
        synchronized(stack) {
            if (stack.lastOrNull() != previousScript) {
                stack.addLast(previousScript)
                while (stack.size > 20) stack.removeFirst()
            }
        }
    }

    private fun popUndo(projectId: String): String? {
        val stack = scriptUndoHistory[projectId] ?: return null
        return synchronized(stack) {
            if (stack.isEmpty()) null else stack.removeLast()
        }
    }

    private fun compileScript(script: String, cursor: CursorStyle? = null): CompiledTimeline =
        DslCompiler.compile(
            source = script,
            defaultCursorOverride = cursor,
            defaultOverrideSource = backend.getDefaultOverrideSource()
        )

    suspend fun handleJsonRpc(rawBody: String): String? {
        val parsed = runCatching { McpJson.parse(rawBody) }.getOrNull()
            ?: return jsonRpcError(null, -32700, "Parse error: invalid JSON")
        return when (parsed) {
            is Map<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                handleSingleJsonRpc(parsed as Map<String, Any?>)
            }
            is List<*> -> {
                if (parsed.isEmpty()) {
                    return jsonRpcError(null, -32600, "Invalid Request: empty batch")
                }
                val responses = ArrayList<String>(parsed.size)
                for (item in parsed) {
                    if (item is Map<*, *>) {
                        @Suppress("UNCHECKED_CAST")
                        handleSingleJsonRpc(item as Map<String, Any?>)?.let { responses.add(it) }
                    } else {
                        responses.add(jsonRpcError(null, -32600, "Invalid Request: expected JSON object"))
                    }
                }
                if (responses.isEmpty()) null else "[${responses.joinToString(",")}]"
            }
            else -> jsonRpcError(null, -32700, "Parse error: expected JSON object or array")
        }
    }

    private suspend fun handleSingleJsonRpc(req: Map<String, Any?>): String? {
        val id = req["id"]
        val method = req.str("method")
            ?: return jsonRpcError(id, -32600, "Invalid Request: missing 'method'")
        val params = req.objVal("params") ?: emptyMap()

        if (method.startsWith("notifications/")) {
            return if (id != null) jsonRpcResult(id, emptyMap<String, Any?>()) else null
        }

        return try {
            val result: Any = when (method) {
                "initialize" -> {
                    val requestedVersion = params.str("protocolVersion")?.trim()
                    val negotiatedVersion = when {
                        requestedVersion in SUPPORTED_PROTOCOL_VERSIONS -> requestedVersion!!
                        requestedVersion != null && (requestedVersion.startsWith("2025-") || requestedVersion.startsWith("2026-")) -> requestedVersion
                        else -> "2024-11-05"
                    }
                    McpJson.obj(
                        "protocolVersion" to negotiatedVersion,
                        "capabilities" to McpJson.obj(
                            "tools" to McpJson.obj("listChanged" to false),
                            "resources" to McpJson.obj("listChanged" to false),
                            "prompts" to McpJson.obj("listChanged" to false),
                            "logging" to McpJson.obj()
                        ),
                        "serverInfo" to McpJson.obj(
                            "name" to "ScribeForge MCP",
                            "version" to "1.0.0"
                        ),
                        "instructions" to "ScribeForge creates animated whiteboard & infographic videos from .sf scripts. Follow this workflow: 1) Call get_dsl_spec and list_icons (or list_templates) to inspect valid .sf syntax and icon names. 2) Write/edit the script with create_project, set_script, add_scene, add_element, or patch_script_lines. 3) Check overlaps/overlapCount (via get_overlaps, validate_script, or project responses) and inspect each entry's culpritSegments (exact snippet, columns, and reason); resolve overlaps by adjusting at (x, y), scale:, size:, or using erase. 4) Visually inspect key timestamps with render_screenshot or render_storyboard (showOpBounds:true) to verify spacing and caption clearance. 5) Call export_project_video + get_export_status when finished."
                    )
                }
                "ping" -> emptyMap<String, Any?>()
                "logging/setLevel" -> emptyMap<String, Any?>()
                "tools/list" -> McpJson.obj("tools" to toolDefinitions())
                "tools/call" -> {
                    val name = params.str("name")
                        ?: return jsonRpcError(id, -32602, "Missing tool 'name'")
                    val args = params.objVal("arguments") ?: emptyMap()
                    McpStateBus.update {
                        it.copy(requestCount = it.requestCount + 1, lastToolCall = name)
                    }
                    dispatchTool(name, args)
                }
                "prompts/list" -> McpJson.obj("prompts" to emptyList<Any>())
                "resources/templates/list" -> McpJson.obj("resourceTemplates" to emptyList<Any>())
                "resources/list" -> McpJson.obj(
                    "resources" to listOf(
                        resourceDesc("scribeforge://dsl-spec", "ScribeForge DSL Spec", "Compact .sf syntax, headers, SFX, transitions, and chart types", "text/markdown"),
                        resourceDesc("scribeforge://icons", "Bundled Vector Icons", "All built-in drawable vector icons by category", "application/json"),
                        resourceDesc("scribeforge://templates", "Starter Video Templates", "Ready-to-use explainer templates", "application/json"),
                        resourceDesc("scribeforge://projects", "Projects Index", "Current studio projects summary", "application/json"),
                        resourceDesc("scribeforge://default-overrides", "Global Default Overrides", "Global override rules and min/max bounds applied across all projects", "application/json")
                    )
                )
                "resources/read" -> {
                    val uri = params.str("uri") ?: return jsonRpcError(id, -32602, "Missing resource 'uri'")
                    readResource(uri)
                }
                else -> return jsonRpcError(id, -32601, "Method not found: $method")
            }
            if (id == null) null else jsonRpcResult(id, result)
        } catch (e: Exception) {
            if (id == null) null else jsonRpcError(id, -32603, e.message ?: "Internal server error")
        }
    }

    private suspend fun readResource(uri: String): Map<String, Any?> {
        val (mime, text) = when (uri) {
            "scribeforge://dsl-spec" -> "text/markdown" to LlmPromptSpec.buildCompactSpec(BundledIconCatalog.iconNames, emptyList())
            "scribeforge://icons" -> "application/json" to McpJson.stringify(
                BundledIconCatalog.icons.map { McpJson.obj("name" to it.name, "category" to it.category) }
            )
            "scribeforge://templates" -> "application/json" to McpJson.stringify(
                LlmPromptSpec.starterTemplates.map { templateToJson(it, includeScript = true) }
            )
            "scribeforge://projects" -> "application/json" to McpJson.stringify(
                backend.listProjects().map { projectSummaryJson(it) }
            )
            "scribeforge://default-overrides" -> {
                val snap = backend.getDefaultOverrides() ?: run {
                    val raw = backend.getDefaultOverrideSource() ?: com.jua.wbeditor.dsl.OverrideScriptHelper.DEFAULT_SETTINGS_SCRIPT
                    OverrideSettingsSnapshot(raw, com.jua.wbeditor.dsl.OverrideScriptHelper.parseOverrideOnly(raw))
                }
                "application/json" to McpJson.stringify(defaultOverridesJson(snap))
            }
            else -> throw IllegalArgumentException("Unknown resource URI: $uri")
        }
        return McpJson.obj(
            "contents" to listOf(
                McpJson.obj("uri" to uri, "mimeType" to mime, "text" to text)
            )
        )
    }

    private suspend fun dispatchTool(name: String, args: Map<String, Any?>): Map<String, Any?> {
        return when (name) {
            "search" -> handleSearch(args.rawStr("query").orEmpty())
            "fetch" -> handleFetch(args.str("id") ?: return toolError("Missing 'id'"))

            "get_dsl_spec" -> textToolResult(
                McpJson.obj(
                    "spec" to LlmPromptSpec.buildCompactSpec(BundledIconCatalog.iconNames, emptyList()),
                    "workflow" to listOf(
                        "1. Read get_dsl_spec and list_icons (or list_templates) before writing .sf code.",
                        "2. Build or edit the script via create_project, set_script, add_scene, add_element, or patch_script_lines.",
                        "3. Run get_overlaps or inspect the 'overlaps' array on validate_script / mutation responses; fix every item's culpritSegments (adjust coordinates at (x,y), reduce scale:/size:, use row/col layout, or erase earlier elements).",
                        "4. Add an 'override <key:min..max|fixed> ...' directive at the end of the script to enforce universal bounds (icon_scale, font_size, counter_size, speed, duration, move, zoom, theme, color, etc.).",
                        "5. Visually verify composition with render_screenshot or render_storyboard (showOpBounds:true).",
                        "6. Export final MP4 via export_project_video and poll get_export_status."
                    ),
                    "overrideGuide" to "Universal override directive: place 'override <key:val|min..max> ...' anywhere or at the bottom of the script to override/clamp icon_scale, icon_size, font_size, counter_size, size, stroke, chart_scale, chart_size, speed, duration, in, move, zoom, theme, bg, color, accent, font, hand, anim, ease, sfx, sfx_volume, write_volume, transition_volume, camera_volume, erase_volume, outline. Manage global defaults across all projects via get_default_overrides, set_default_overrides, and reset_default_overrides.",
                    "defaultOverrides" to (backend.getDefaultOverrideSource() ?: ""),
                    "defaultOverrideBadges" to (backend.getDefaultOverrides()?.parseResult?.summaryBadges ?: emptyList<String>()),
                    "overlapCheckHint" to "Every compile/edit tool returns overlapCount and overlaps[].culpritSegments showing the exact offending tokens (at (x,y), scale:, or colliding caption).",
                    "themes" to listOf(
                        "whiteboard_modern", "warm_paper", "dark_slate", "notebook_paper", "notebook_dark",
                        "chalkboard", "blueprint", "kraft_paper", "midnight_oled",
                        "pastel_kids", "bold_comic", "minimal_corporate", "cyber_neon", "sepia_vintage", "mint_studio",
                        "clinical_lab", "nature_doc"
                    ),
                    "fonts" to listOf("sans", "serif", "mono", "hand", "condensed"),
                    "hands" to com.jua.wbeditor.dsl.CursorStyle.entries.map { it.dslName },
                    "charts" to com.jua.wbeditor.dsl.ChartKind.entries.map { it.dslName },
                    "shapes" to com.jua.wbeditor.dsl.ShapeKind.entries.map { it.dslName },
                    "textStyles" to com.jua.wbeditor.dsl.TextAnimStyle.entries.map { it.dslName },
                    "transitions" to com.jua.wbeditor.dsl.TransitionKind.entries.map { it.dslName },
                    "sfx" to com.jua.wbeditor.dsl.SfxKind.entries.map { it.dslName },
                    "easings" to com.jua.wbeditor.dsl.EasingType.entries.map { it.dslName },
                    "boardPatterns" to com.jua.wbeditor.dsl.BoardPattern.entries.map { it.dslName }
                )
            )

            "get_default_overrides" -> {
                val snap = backend.getDefaultOverrides()
                    ?: return toolError("Global override settings are not available on this backend")
                textToolResult(defaultOverridesJson(snap))
            }

            "set_default_overrides" -> {
                val snap = if (args.boolVal("reset") == true) {
                    backend.resetDefaultOverrides()
                } else {
                    val script = args.rawStr("script") ?: return toolError("Missing 'script' (or pass reset:true)")
                    backend.setDefaultOverrides(script)
                } ?: return toolError("Global override settings are not available on this backend")
                textToolResult(defaultOverridesJson(snap))
            }

            "reset_default_overrides" -> {
                val snap = backend.resetDefaultOverrides()
                    ?: return toolError("Global override settings are not available on this backend")
                textToolResult(defaultOverridesJson(snap))
            }

            "list_icons" -> {
                val category = args.str("category")
                val query = args.str("query")
                val customNames = BundledIconCatalog.customIconsList().map { it.name.lowercase(Locale.US) }.toSet()
                val filtered = BundledIconCatalog.allIcons().filter { icon ->
                    (category == null || icon.category.equals(category, ignoreCase = true)) &&
                        (query == null || icon.name.contains(query, true) || icon.category.contains(query, true))
                }
                textToolResult(
                    McpJson.obj(
                        "categories" to BundledIconCatalog.categories,
                        "count" to filtered.size,
                        "customCount" to customNames.size,
                        "icons" to filtered.map {
                            McpJson.obj(
                                "name" to it.name,
                                "category" to it.category,
                                "source" to if (it.name.lowercase(Locale.US) in customNames) "custom" else "bundled"
                            )
                        }
                    )
                )
            }

            "list_shapes" -> {
                val query = args.str("query")
                val allShapes = com.jua.wbeditor.dsl.ShapeKind.entries.filter { shape ->
                    query == null || shape.dslName.contains(query, true)
                }
                textToolResult(
                    McpJson.obj(
                        "count" to allShapes.size,
                        "shapes" to allShapes.map { it.dslName }
                    )
                )
            }

            "list_templates" -> {
                val includeScript = args.boolVal("includeScript") ?: true
                textToolResult(
                    McpJson.obj(
                        "templates" to LlmPromptSpec.starterTemplates.map { templateToJson(it, includeScript) }
                    )
                )
            }

            "list_projects" -> {
                val projects = backend.listProjects()
                textToolResult(
                    McpJson.obj(
                        "count" to projects.size,
                        "projects" to projects.map { projectSummaryJson(it) }
                    )
                )
            }

            "get_project" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val project = backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                val compiled = compileScript(project.scriptContent)
                textToolResult(compiledProjectDetailJson(project, compiled, includeScript = true))
            }

            "create_project" -> {
                val title = args.str("title") ?: "AI Explainer Video"
                val templateId = args.str("templateId")
                val rawScript = args.rawStr("script")?.takeIf { it.isNotBlank() }
                val script = when {
                    rawScript != null -> rawScript
                    templateId != null -> LlmPromptSpec.starterTemplates.firstOrNull { it.id == templateId }?.script
                        ?: return toolError("Template '$templateId' not found")
                    else -> McpScriptHelper.buildDefaultScript(
                        aspectRatio = args.str("aspectRatio") ?: "16:9",
                        fps = args.intVal("fps") ?: 30,
                        theme = args.str("theme") ?: "whiteboard_modern",
                        hand = args.str("hand") ?: "marker",
                        font = args.str("font") ?: "sans",
                        sceneId = args.str("sceneId") ?: "intro",
                        bg = args.str("bg")
                    )
                }
                val created = backend.createProject(title, script)
                val compiled = compileScript(created.scriptContent)
                textToolResult(compiledProjectDetailJson(created, compiled, includeScript = true))
            }

            "duplicate_project" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val copy = backend.duplicateProject(pid) ?: return toolError("Project '$pid' not found")
                textToolResult(projectSummaryJson(copy))
            }

            "rename_project" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val newTitle = args.str("title") ?: return toolError("Missing 'title'")
                val updated = backend.renameProject(pid, newTitle) ?: return toolError("Project '$pid' not found")
                textToolResult(projectSummaryJson(updated))
            }

            "delete_project" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val deleted = backend.deleteProject(pid)
                if (!deleted) return toolError("Project '$pid' not found")
                textToolResult(McpJson.obj("deleted" to true, "projectId" to pid))
            }

            "validate_script" -> {
                val script = args.rawStr("script") ?: return toolError("Missing 'script'")
                val compiled = compileScript(script)
                textToolResult(
                    McpJson.obj(
                        "valid" to compiled.diagnostics.none { it.severity.name == "ERROR" },
                        "scriptHash" to sha256(script),
                        "logicalWidth" to compiled.logicalWidth,
                        "logicalHeight" to compiled.logicalHeight,
                        "fps" to compiled.fps,
                        "totalDurationMs" to compiled.totalDurationNs / 1_000_000L,
                        "sceneCount" to compiled.scenes.size,
                        "opCount" to compiled.ops.size,
                        "overlapCount" to compiled.overlaps.size,
                        "preflight" to preflightReportJson(compiled),
                        "overlaps" to compiled.overlaps.map { overlapToJson(it, compiled.ops) },
                        "diagnostics" to compiled.diagnostics.map { diagToJson(it) }
                    )
                )
            }

            "get_overlaps" -> {
                val pid = args.str("projectId")
                val rawScript = args.rawStr("script")
                val scriptToCheck = when {
                    rawScript != null -> rawScript
                    pid != null -> backend.getProject(pid)?.scriptContent
                        ?: return toolError("Project '$pid' not found")
                    else -> return toolError("Provide either 'projectId' or 'script'")
                }
                val compiled = compileScript(scriptToCheck)
                val overlapsJson = compiled.overlaps.map { overlapToJson(it, compiled.ops) }
                textToolResult(
                    McpJson.obj(
                        "projectId" to pid,
                        "valid" to compiled.diagnostics.none { it.severity.name == "ERROR" },
                        "overlapCount" to compiled.overlaps.size,
                        "hasOverlaps" to compiled.overlaps.isNotEmpty(),
                        "workflowTip" to if (compiled.overlaps.isEmpty()) {
                            "No spatial overlaps detected. Proceed to render_screenshot or render_storyboard for visual inspection."
                        } else {
                            "Inspect culpritSegments on each overlap entry and adjust at (x,y), scale:/size:, row/col layout, or insert 'erase <opId>' before placing the colliding element."
                        },
                        "overlaps" to overlapsJson
                    )
                )
            }

            "set_script" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val script = args.rawStr("script") ?: return toolError("Missing 'script'")
                val expectedHash = args.str("expectedHash")
                val existing = backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                if (expectedHash != null && sha256(existing.scriptContent) != expectedHash) {
                    return toolError("Script conflict: expectedHash '$expectedHash' does not match current scriptHash '${sha256(existing.scriptContent)}'")
                }
                pushUndo(pid, existing.scriptContent)
                val newTitle = args.str("title")
                val updated = backend.updateProjectScript(pid, script, newTitle)
                    ?: return toolError("Project '$pid' not found")
                val compiled = compileScript(updated.scriptContent)
                textToolResult(compiledProjectDetailJson(updated, compiled, includeScript = false))
            }

            "patch_script_lines" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val expectedHash = args.str("expectedHash")
                val project = backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                if (expectedHash != null && sha256(project.scriptContent) != expectedHash) {
                    return toolError("Script conflict: expectedHash '$expectedHash' does not match current scriptHash '${sha256(project.scriptContent)}'")
                }
                val patched = McpScriptHelper.patchLines(
                    script = project.scriptContent,
                    search = args.rawStr("search"),
                    replace = args.rawStr("replace"),
                    startLine = args.intVal("startLine"),
                    endLine = args.intVal("endLine"),
                    newText = args.rawStr("newText")
                ).getOrElse { return toolError(it.message ?: "Patch failed") }
                pushUndo(pid, project.scriptContent)
                val updated = backend.updateProjectScript(pid, patched) ?: return toolError("Update failed")
                val compiled = compileScript(updated.scriptContent)
                textToolResult(compiledProjectDetailJson(updated, compiled, includeScript = false))
            }

            "update_project_settings" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val project = backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                val (w, h) = when (args.str("aspectRatio")?.trim()) {
                    "16:9" -> 1920 to 1080
                    "9:16" -> 1080 to 1920
                    "1:1" -> 1080 to 1080
                    "4:5" -> 1080 to 1350
                    else -> args.intVal("width") to args.intVal("height")
                }
                val handArg = args.str("hand")
                val updatedScript = McpScriptHelper.updateSettings(
                    script = project.scriptContent,
                    width = w,
                    height = h,
                    fps = args.intVal("fps"),
                    theme = args.str("theme"),
                    hand = handArg,
                    font = args.str("font")
                )
                val updated = backend.updateProjectScript(
                    projectId = pid,
                    newScript = updatedScript,
                    newTitle = args.str("title"),
                    defaultCursor = handArg?.let { CursorStyle.fromDsl(it) }
                ) ?: return toolError("Update failed")
                val compiled = compileScript(updated.scriptContent, CursorStyle.fromDsl(updated.defaultCursor))
                textToolResult(compiledProjectDetailJson(updated, compiled, includeScript = false))
            }

            "list_scenes" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val project = backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                val compiled = compileScript(project.scriptContent)
                textToolResult(
                    McpJson.obj(
                        "projectId" to pid,
                        "totalDurationMs" to compiled.totalDurationNs / 1_000_000L,
                        "scenes" to compiled.scenes.map { sc ->
                            McpJson.obj(
                                "index" to sc.index,
                                "id" to sc.id,
                                "startMs" to sc.startNs / 1_000_000L,
                                "endMs" to sc.endNs / 1_000_000L,
                                "durationMs" to (sc.endNs - sc.startNs) / 1_000_000L,
                                "bgColor" to String.format("#%06X", sc.bgColorArgb and 0xFFFFFF),
                                "transition" to sc.transitionKind.dslName,
                                "music" to sc.musicPath,
                                "ops" to compiled.opsForScene(sc.index).map { opToJson(it) }
                            )
                        }
                    )
                )
            }

            "add_scene" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val project = backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                val sceneId = args.str("sceneId") ?: "scene_${project.sceneCount + 1}"
                val stmts = args.listVal("statements")?.mapNotNull { it?.toString() } ?: emptyList()
                val updatedScript = McpScriptHelper.addScene(
                    script = project.scriptContent,
                    sceneId = sceneId,
                    bg = args.str("bg"),
                    music = args.str("music"),
                    musicVolume = args.floatVal("musicVolume") ?: args.floatVal("music_volume"),
                    pattern = args.str("pattern"),
                    grain = args.floatVal("grain"),
                    vignette = args.floatVal("vignette"),
                    voiceFile = args.str("voiceFile") ?: args.str("voice_file"),
                    voiceVolume = args.floatVal("voiceVolume") ?: args.floatVal("voice_volume"),
                    sfx = args.str("sfx"),
                    sfxVolume = args.floatVal("sfxVolume") ?: args.floatVal("sfx_volume"),
                    statements = stmts,
                    transition = args.str("transition"),
                    insertAtIndex = args.intVal("insertAtIndex")
                )
                val updated = backend.updateProjectScript(pid, updatedScript) ?: return toolError("Save failed")
                val compiled = compileScript(updated.scriptContent)
                textToolResult(compiledProjectDetailJson(updated, compiled, includeScript = false))
            }

            "update_scene" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val project = backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                val selector = args.str("sceneId") ?: args.intVal("sceneIndex")?.toString()
                    ?: return toolError("Provide 'sceneId' or 'sceneIndex'")
                val stmts = args.listVal("statements")?.mapNotNull { it?.toString() }
                val updatedScript = McpScriptHelper.updateScene(
                    script = project.scriptContent,
                    sceneSelector = selector,
                    newBg = args.str("bg"),
                    newMusic = args.rawStr("music"),
                    newMusicVolume = args.floatVal("musicVolume") ?: args.floatVal("music_volume"),
                    newPattern = args.str("pattern"),
                    newGrain = args.floatVal("grain"),
                    newVignette = args.floatVal("vignette"),
                    newVoiceFile = args.rawStr("voiceFile") ?: args.rawStr("voice_file"),
                    newVoiceVolume = args.floatVal("voiceVolume") ?: args.floatVal("voice_volume"),
                    newSfx = args.str("sfx"),
                    newSfxVolume = args.floatVal("sfxVolume") ?: args.floatVal("sfx_volume"),
                    replaceStatements = stmts,
                    deleteScene = args.boolVal("delete") ?: false
                ).getOrElse { return toolError(it.message ?: "Scene update failed") }
                val updated = backend.updateProjectScript(pid, updatedScript) ?: return toolError("Save failed")
                val compiled = compileScript(updated.scriptContent)
                textToolResult(compiledProjectDetailJson(updated, compiled, includeScript = false))
            }

            "reorder_scenes" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val project = backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                val order = args.listVal("sceneOrder")?.mapNotNull { it?.toString() }
                    ?: return toolError("Missing 'sceneOrder' array of scene IDs")
                val updatedScript = McpScriptHelper.reorderScenes(project.scriptContent, order)
                    .getOrElse { return toolError(it.message ?: "Reorder failed") }
                val updated = backend.updateProjectScript(pid, updatedScript) ?: return toolError("Save failed")
                val compiled = compileScript(updated.scriptContent)
                textToolResult(compiledProjectDetailJson(updated, compiled, includeScript = false))
            }

            "add_element" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val project = backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                val statement = args.str("dslLine") ?: McpScriptHelper.buildElementStatement(args)
                    .getOrElse { return toolError(it.message ?: "Invalid element arguments") }
                val sceneSelector = args.str("sceneId") ?: args.intVal("sceneIndex")?.toString()
                val updatedScript = McpScriptHelper.appendStatementToScene(
                    script = project.scriptContent,
                    sceneSelector = sceneSelector,
                    statementDsl = statement,
                    beforeTransition = args.boolVal("beforeTransition") ?: true
                ).getOrElse { return toolError(it.message ?: "Failed inserting element") }
                val updated = backend.updateProjectScript(pid, updatedScript) ?: return toolError("Save failed")
                val compiled = compileScript(updated.scriptContent)
                textToolResult(
                    McpJson.obj(
                        "insertedDsl" to statement,
                        "project" to compiledProjectDetailJson(updated, compiled, includeScript = false)
                    )
                )
            }

            "update_element" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val opId = args.str("opId") ?: return toolError("Missing 'opId'")
                val project = backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                val preCompiled = compileScript(project.scriptContent)
                val targetOp = preCompiled.ops.firstOrNull { it.opId.equals(opId, ignoreCase = true) }
                    ?: return toolError("Element '$opId' not found in project")
                val patched = McpScriptHelper.updateElementById(project.scriptContent, targetOp, args)
                val updated = backend.updateProjectScript(pid, patched) ?: return toolError("Save failed")
                val compiled = compileScript(updated.scriptContent)
                textToolResult(compiledProjectDetailJson(updated, compiled, includeScript = false))
            }

            "delete_element" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val opId = args.str("opId") ?: return toolError("Missing 'opId'")
                val project = backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                val preCompiled = compileScript(project.scriptContent)
                val targetOp = preCompiled.ops.firstOrNull { it.opId.equals(opId, ignoreCase = true) }
                    ?: return toolError("Element '$opId' not found in project")
                val patched = DslCompiler.deleteStatementInScript(project.scriptContent, targetOp)
                val updated = backend.updateProjectScript(pid, patched) ?: return toolError("Save failed")
                val compiled = compileScript(updated.scriptContent)
                textToolResult(compiledProjectDetailJson(updated, compiled, includeScript = false))
            }

            "list_project_assets" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                val assets = backend.listProjectAssets(pid)
                textToolResult(McpJson.obj("projectId" to pid, "assets" to assets, "bundledIconsCount" to BundledIconCatalog.icons.size))
            }

            "render_screenshot" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val project = backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                val timeMs = args.longVal("timeMs") ?: args.floatVal("timeSec")?.let { (it * 1000f).toLong() }
                val result = backend.renderScreenshot(
                    projectId = pid,
                    scriptSource = project.scriptContent,
                    timeMs = timeMs,
                    sceneId = args.str("sceneId"),
                    sceneProgress = args.floatVal("sceneProgress"),
                    width = args.intVal("width"),
                    height = args.intVal("height"),
                    showOpBounds = args.boolVal("showOpBounds") ?: false,
                    format = args.str("format") ?: "png",
                    defaultCursor = CursorStyle.fromDsl(project.defaultCursor)
                )
                McpJson.obj(
                    "content" to listOf(
                        McpJson.obj(
                            "type" to "image",
                            "data" to result.base64Data,
                            "mimeType" to result.mimeType
                        ),
                        McpJson.obj(
                            "type" to "text",
                            "text" to McpJson.stringify(
                                McpJson.obj(
                                    "projectId" to pid,
                                    "timeMs" to result.timeMs,
                                    "totalDurationMs" to result.totalDurationMs,
                                    "activeSceneId" to result.activeSceneId,
                                    "activeSceneIndex" to result.activeSceneIndex,
                                    "imageSize" to "${result.widthPx}x${result.heightPx}",
                                    "visibleOps" to result.visibleOps
                                )
                            )
                        )
                    )
                )
            }

            "render_storyboard" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val project = backend.getProject(pid) ?: return toolError("Project '$pid' not found")
                val compiled = compileScript(project.scriptContent)
                val explicitTimes = args.listVal("timestampsSec")
                    ?.mapNotNull { (it as? Number)?.toFloat() }
                    ?.take(8)
                    ?.map { (it * 1000f).toLong().coerceAtLeast(0L) }
                val sampleTimesMs = if (!explicitTimes.isNullOrEmpty()) {
                    explicitTimes
                } else {
                    val count = (args.intVal("frameCount") ?: compiled.scenes.size.coerceIn(2, 6)).coerceIn(1, 8)
                    val totalMs = (compiled.totalDurationNs / 1_000_000L).coerceAtLeast(100L)
                    (0 until count).map { idx ->
                        val frac = if (count == 1) 0.8f else (idx + 0.8f) / count.toFloat()
                        (totalMs * frac).toLong().coerceIn(0L, totalMs - 10L)
                    }
                }
                val showBounds = args.boolVal("showOpBounds") ?: false
                val reqW = args.intVal("width") ?: 640
                val content = mutableListOf<Map<String, Any?>>()
                val summary = mutableListOf<Map<String, Any?>>()
                val projectCursor = CursorStyle.fromDsl(project.defaultCursor)
                for (tMs in sampleTimesMs) {
                    val shot = backend.renderScreenshot(
                        projectId = pid,
                        scriptSource = project.scriptContent,
                        timeMs = tMs,
                        sceneId = null,
                        sceneProgress = null,
                        width = reqW,
                        height = null,
                        showOpBounds = showBounds,
                        format = args.str("format") ?: "jpeg",
                        defaultCursor = projectCursor
                    )
                    content.add(McpJson.obj("type" to "image", "data" to shot.base64Data, "mimeType" to shot.mimeType))
                    summary.add(
                        McpJson.obj(
                            "timeMs" to shot.timeMs,
                            "sceneId" to shot.activeSceneId,
                            "visibleOpCount" to shot.visibleOps.size
                        )
                    )
                }
                content.add(
                    McpJson.obj(
                        "type" to "text",
                        "text" to McpJson.stringify(McpJson.obj("projectId" to pid, "frames" to summary))
                    )
                )
                McpJson.obj("content" to content)
            }

            "export_project_video" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val res = args.str("resolution") ?: "1080p"
                val fps = args.intVal("fps") ?: 30
                val includeAudio = args.boolVal("includeAudio") ?: true
                val sceneIdx = args.intVal("sceneIndex")
                textToolResult(backend.startExport(pid, res, fps, includeAudio, sceneIdx))
            }

            "get_export_status" -> textToolResult(backend.getExportStatus())

            "cancel_export" -> textToolResult(backend.cancelExport(args.str("jobId")))

            "undo_script" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val prev = popUndo(pid) ?: return toolError("No undo history available for project '$pid'")
                val updated = backend.updateProjectScript(pid, prev) ?: return toolError("Project '$pid' not found")
                val compiled = compileScript(updated.scriptContent)
                textToolResult(compiledProjectDetailJson(updated, compiled, includeScript = false))
            }

            "import_asset" -> {
                val pid = args.str("projectId") ?: return toolError("Missing 'projectId'")
                val kind = args.str("kind") ?: return toolError("Missing 'kind' (svg | image | audio)")
                val filename = args.str("filename") ?: return toolError("Missing 'filename'")
                val svgText = args.rawStr("svgText")
                val b64 = args.rawStr("contentBase64")
                val bytes = when {
                    svgText != null && kind.equals("svg", ignoreCase = true) -> svgText.toByteArray(Charsets.UTF_8)
                    b64 != null -> try {
                        android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                    } catch (_: Exception) {
                        return toolError("Invalid base64 in 'contentBase64'")
                    }
                    else -> return toolError("Provide 'contentBase64' (or 'svgText' for SVG)")
                }
                val savedName = backend.importAsset(pid, kind, filename, bytes)
                    .getOrElse { return toolError(it.message ?: "Asset import failed") }
                textToolResult(
                    McpJson.obj(
                        "imported" to true,
                        "projectId" to pid,
                        "kind" to kind,
                        "filename" to savedName
                    )
                )
            }

            "add_library_item" -> {
                val kind = args.str("kind") ?: return toolError("Missing 'kind' (icon | svg | image | item | sfx | audio)")
                val name = args.str("name") ?: return toolError("Missing 'name'")
                val category = args.str("category") ?: "Custom"
                val description = args.rawStr("description") ?: ""
                val paths = args.listVal("paths")?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }.orEmpty()
                val svgText = args.rawStr("svgText")
                val dsl = args.rawStr("dsl")
                val sourcePath = args.rawStr("sourcePath")
                val b64 = args.rawStr("contentBase64")
                val bytes = b64?.let {
                    try {
                        android.util.Base64.decode(it, android.util.Base64.DEFAULT)
                    } catch (_: Exception) {
                        return toolError("Invalid base64 in 'contentBase64'")
                    }
                }
                val result = backend.addLibraryItem(kind, name, category, description, paths, svgText, bytes, dsl, sourcePath)
                    .getOrElse { return toolError(it.message ?: "Failed saving library item") }
                textToolResult(result)
            }

            "list_library_items" -> textToolResult(backend.listLibraryItems())

            "remove_library_item" -> {
                val kind = args.str("kind") ?: return toolError("Missing 'kind' (icon | svg | image | item | sfx | audio)")
                val name = args.str("name") ?: return toolError("Missing 'name'")
                val removed = backend.removeLibraryItem(kind, name)
                textToolResult(McpJson.obj("removed" to removed, "kind" to kind, "name" to name))
            }

            "sync_external_library" -> textToolResult(backend.syncExternalLibrary())

            "list_downloads_audio" -> {
                val ext = args.str("extension") ?: "mp3"
                val query = args.str("query")
                textToolResult(backend.listDownloadsAudio(ext, query))
            }

            "import_downloads_audio" -> {
                val pathOrName = args.str("pathOrName") ?: return toolError("Missing 'pathOrName'")
                val projectId = args.str("projectId")
                val saveToLibrary = args.str("saveToLibrary")
                val customName = args.str("name")
                val result = backend.importDownloadsAudio(pathOrName, projectId, saveToLibrary, customName)
                    .getOrElse { return toolError(it.message ?: "Failed importing audio from Downloads") }
                textToolResult(result)
            }

            "get_capabilities" -> textToolResult(
                McpJson.obj(
                    "app" to "WB Editor",
                    "package" to "com.jua.wbeditor",
                    "themes" to listOf(
                        "whiteboard_modern", "warm_paper", "dark_slate", "notebook_paper", "notebook_dark",
                        "chalkboard", "blueprint", "kraft_paper", "midnight_oled",
                        "pastel_kids", "bold_comic", "minimal_corporate", "cyber_neon", "sepia_vintage", "mint_studio",
                        "clinical_lab", "nature_doc"
                    ),
                    "fonts" to listOf("sans", "serif", "mono", "hand", "condensed"),
                    "hands" to com.jua.wbeditor.dsl.CursorStyle.entries.map { it.dslName },
                    "transitions" to com.jua.wbeditor.dsl.TransitionKind.entries.map { it.dslName },
                    "charts" to com.jua.wbeditor.dsl.ChartKind.entries.map { it.dslName },
                    "shapes" to com.jua.wbeditor.dsl.ShapeKind.entries.map { it.dslName },
                    "materials" to com.jua.wbeditor.dsl.MaterialKind.entries.map { it.dslName },
                    "shadows" to com.jua.wbeditor.dsl.ShadowStyle.entries.map { it.dslName },
                    "boardPatterns" to com.jua.wbeditor.dsl.BoardPattern.entries.map { it.dslName },
                    "elementKinds" to listOf(
                        "text", "draw_icon", "draw_svg", "draw_image", "draw_shape",
                        "shape", "card", "formula", "animate",
                        "sticky_note", "checklist", "bullet_list", "numbered_list",
                        "number_line", "venn", "flowchart",
                        "dna_strand", "punnett_square", "ph_scale", "periodic_tile", "reaction_equation", "legend",
                        "chart", "counter", "callout", "connect", "camera",
                        "erase", "sfx", "wait", "transition"
                    ),
                    "easing" to com.jua.wbeditor.dsl.EasingType.entries.map { it.dslName },
                    "sfx" to com.jua.wbeditor.dsl.SfxKind.entries.map { it.dslName },
                    "aspectRatios" to listOf("16:9", "9:16", "1:1", "4:5"),
                    "exportResolutions" to listOf("720p", "1080p", "4k"),
                    "limits" to McpJson.obj(
                        "fpsMin" to 15,
                        "fpsMax" to 60,
                        "zoomMin" to 0.4,
                        "zoomMax" to 4.0,
                        "scaleMin" to 0.2,
                        "scaleMax" to 5.0
                    ),
                    "bundledIconCount" to BundledIconCatalog.icons.size,
                    "customIconCount" to BundledIconCatalog.customIconsList().size,
                    "bundledIcons" to BundledIconCatalog.iconNames,
                    "bundledIconCategories" to BundledIconCatalog.categories,
                    "audioControls" to listOf("sfx", "sfx_volume", "write_volume", "transition_volume", "camera_volume", "erase_volume", "music", "music_volume", "voice_file", "voice_volume"),
                    "downloadsAudioSupported" to true,
                    "persistentLibraryKinds" to listOf("icon", "svg", "image", "item", "sfx", "audio")
                )
            )

            else -> toolError("Unknown tool: '$name'")
        }
    }

    private suspend fun handleSearch(rawQuery: String): Map<String, Any?> {
        val q = rawQuery.trim()
        val baseUrl = McpStateBus.state.value.tunnelPublicUrl?.trimEnd('/') ?: "https://scribeforge.local"
        val results = mutableListOf<Map<String, Any?>>()

        val projects = backend.listProjects()
        for (p in projects) {
            if (q.isEmpty() || q == "*" || p.title.contains(q, true) || p.id.contains(q, true) || p.scriptContent.contains(q, true)) {
                results.add(
                    McpJson.obj(
                        "id" to "project:${p.id}",
                        "title" to "${p.title} (ScribeForge Project)",
                        "url" to "$baseUrl/projects/${p.id}"
                    )
                )
            }
        }

        for (t in LlmPromptSpec.starterTemplates) {
            if (q.isEmpty() || q == "*" || t.title.contains(q, true) || t.subtitle.contains(q, true) || t.id.contains(q, true) || t.script.contains(q, true)) {
                results.add(
                    McpJson.obj(
                        "id" to "template:${t.id}",
                        "title" to "${t.title} (Starter Template)",
                        "url" to "$baseUrl/templates/${t.id}"
                    )
                )
            }
        }

        if (q.isEmpty() || q == "*" ||
            listOf("dsl", "spec", "syntax", "script", "chart", "scene", "override", "animation", "scribeforge").any { q.contains(it, true) || it.contains(q, true) }
        ) {
            results.add(
                McpJson.obj(
                    "id" to "doc:dsl-spec",
                    "title" to "ScribeForge .sf DSL Specification",
                    "url" to "$baseUrl/docs/dsl-spec"
                )
            )
            results.add(
                McpJson.obj(
                    "id" to "doc:default-overrides",
                    "title" to "ScribeForge Global Default Overrides",
                    "url" to "$baseUrl/docs/default-overrides"
                )
            )
        }

        if (q.isNotEmpty() && q != "*") {
            BundledIconCatalog.icons
                .filter { it.name.contains(q, true) || it.category.contains(q, true) }
                .take(10)
                .forEach { icon ->
                    results.add(
                        McpJson.obj(
                            "id" to "icon:${icon.name}",
                            "title" to "Icon: ${icon.name} (${icon.category})",
                            "url" to "$baseUrl/icons/${icon.name}"
                        )
                    )
                }
        }

        if (results.isEmpty()) {
            results.add(
                McpJson.obj(
                    "id" to "doc:dsl-spec",
                    "title" to "ScribeForge .sf DSL Specification",
                    "url" to "$baseUrl/docs/dsl-spec"
                )
            )
            projects.take(5).forEach { p ->
                results.add(
                    McpJson.obj(
                        "id" to "project:${p.id}",
                        "title" to "${p.title} (ScribeForge Project)",
                        "url" to "$baseUrl/projects/${p.id}"
                    )
                )
            }
        }

        return textToolResult(McpJson.obj("results" to results.take(20)))
    }

    private suspend fun handleFetch(rawId: String): Map<String, Any?> {
        val baseUrl = McpStateBus.state.value.tunnelPublicUrl?.trimEnd('/') ?: "https://scribeforge.local"
        val cleanId = rawId.trim()
        val normalized = when {
            cleanId.contains("/projects/") -> "project:" + cleanId.substringAfter("/projects/").substringBefore('?')
            cleanId.contains("/templates/") -> "template:" + cleanId.substringAfter("/templates/").substringBefore('?')
            cleanId.contains("/docs/") -> "doc:" + cleanId.substringAfter("/docs/").substringBefore('?')
            cleanId.contains("/icons/") -> "icon:" + cleanId.substringAfter("/icons/").substringBefore('?')
            else -> cleanId
        }

        when {
            normalized == "doc:dsl-spec" -> {
                val spec = LlmPromptSpec.buildCompactSpec(BundledIconCatalog.iconNames, emptyList())
                return textToolResult(
                    McpJson.obj(
                        "id" to "doc:dsl-spec",
                        "title" to "ScribeForge .sf DSL Specification",
                        "text" to spec,
                        "url" to "$baseUrl/docs/dsl-spec",
                        "metadata" to McpJson.obj("type" to "documentation", "iconCount" to BundledIconCatalog.icons.size)
                    )
                )
            }
            normalized == "doc:default-overrides" -> {
                val snap = backend.getDefaultOverrides() ?: run {
                    val raw = backend.getDefaultOverrideSource() ?: com.jua.wbeditor.dsl.OverrideScriptHelper.DEFAULT_SETTINGS_SCRIPT
                    OverrideSettingsSnapshot(raw, com.jua.wbeditor.dsl.OverrideScriptHelper.parseOverrideOnly(raw))
                }
                return textToolResult(
                    McpJson.obj(
                        "id" to "doc:default-overrides",
                        "title" to "ScribeForge Global Default Overrides",
                        "text" to snap.script,
                        "url" to "$baseUrl/docs/default-overrides",
                        "metadata" to McpJson.obj("badges" to snap.parseResult.summaryBadges)
                    )
                )
            }
            normalized.startsWith("template:") -> {
                val tid = normalized.removePrefix("template:")
                val tpl = LlmPromptSpec.starterTemplates.firstOrNull { it.id == tid }
                    ?: return toolError("Template '$tid' not found")
                return textToolResult(
                    McpJson.obj(
                        "id" to "template:${tpl.id}",
                        "title" to "${tpl.title} (Starter Template)",
                        "text" to "${tpl.subtitle}\nAspect Ratio: ${tpl.aspectRatio}\n\n${tpl.script}",
                        "url" to "$baseUrl/templates/${tpl.id}",
                        "metadata" to McpJson.obj("aspectRatio" to tpl.aspectRatio, "templateId" to tpl.id)
                    )
                )
            }
            normalized.startsWith("icon:") -> {
                val iconName = normalized.removePrefix("icon:")
                val icon = BundledIconCatalog.icons.firstOrNull { it.name.equals(iconName, ignoreCase = true) }
                    ?: return toolError("Icon '$iconName' not found")
                return textToolResult(
                    McpJson.obj(
                        "id" to "icon:${icon.name}",
                        "title" to "Icon: ${icon.name} (${icon.category})",
                        "text" to "Bundled vector icon '${icon.name}' in category '${icon.category}'.\nDSL usage:\ndraw icon:${icon.name} at (960, 540) scale:1.2 label \"${icon.name}\"",
                        "url" to "$baseUrl/icons/${icon.name}",
                        "metadata" to McpJson.obj("category" to icon.category, "name" to icon.name)
                    )
                )
            }
            else -> {
                val pid = normalized.removePrefix("project:")
                val project = backend.getProject(pid)
                    ?: return toolError("Document '$cleanId' not found")
                val compiled = compileScript(project.scriptContent)
                return textToolResult(
                    McpJson.obj(
                        "id" to "project:${project.id}",
                        "title" to project.title,
                        "text" to project.scriptContent,
                        "url" to "$baseUrl/projects/${project.id}",
                        "metadata" to McpJson.obj(
                            "projectId" to project.id,
                            "aspectRatio" to project.aspectRatio,
                            "fps" to project.fps,
                            "sceneCount" to compiled.scenes.size,
                            "totalDurationMs" to compiled.totalDurationNs / 1_000_000L,
                            "overlapCount" to compiled.overlaps.size
                        )
                    )
                )
            }
        }
    }

    private fun textToolResult(payload: Any): Map<String, Any?> = McpJson.obj(
        "content" to listOf(
            McpJson.obj("type" to "text", "text" to McpJson.stringify(payload))
        )
    )

    private fun toolError(message: String): Map<String, Any?> = McpJson.obj(
        "isError" to true,
        "content" to listOf(
            McpJson.obj("type" to "text", "text" to McpJson.stringify(McpJson.obj("error" to message)))
        )
    )

    private fun projectSummaryJson(p: ProjectEntity): Map<String, Any?> = McpJson.obj(
        "id" to p.id,
        "title" to p.title,
        "aspectRatio" to p.aspectRatio,
        "fps" to p.fps,
        "durationMs" to p.durationMs,
        "sceneCount" to p.sceneCount,
        "updatedAt" to p.updatedAt
    )

    private fun compiledProjectDetailJson(
        p: ProjectEntity,
        c: CompiledTimeline,
        includeScript: Boolean
    ): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        map["id"] = p.id
        map["title"] = p.title
        map["scriptHash"] = sha256(p.scriptContent)
        map["logicalWidth"] = c.logicalWidth
        map["logicalHeight"] = c.logicalHeight
        map["fps"] = c.fps
        map["theme"] = c.themeName
        map["font"] = c.fontName
        map["hand"] = c.scenes.firstOrNull()?.defaultHand?.dslName ?: p.defaultCursor
        map["totalDurationMs"] = c.totalDurationNs / 1_000_000L
        map["scenes"] = c.scenes.map { sc ->
            McpJson.obj(
                "index" to sc.index,
                "id" to sc.id,
                "startMs" to sc.startNs / 1_000_000L,
                "endMs" to sc.endNs / 1_000_000L,
                "transition" to sc.transitionKind.dslName,
                "music" to sc.musicPath
            )
        }
        map["ops"] = c.ops.map { opToJson(it) }
        map["overlapCount"] = c.overlaps.size
        map["preflight"] = preflightReportJson(c)
        map["overlaps"] = c.overlaps.map { overlapToJson(it, c.ops) }
        map["activeOverrides"] = c.overrideSpec.summaryBadges()
        map["diagnostics"] = c.diagnostics.map { diagToJson(it) }
        if (includeScript) map["script"] = p.scriptContent
        return map
    }

    private fun preflightReportJson(c: CompiledTimeline): Map<String, Any?> {
        val errors = c.diagnostics.count { it.severity == com.jua.wbeditor.dsl.DiagnosticSeverity.ERROR }
        val warnings = c.diagnostics.count { it.severity == com.jua.wbeditor.dsl.DiagnosticSeverity.WARNING }
        val offCanvasCount = c.diagnostics.count { it.code == "OFF_CANVAS" || it.code == "SAFE_ZONE_MARGIN" }
        val smallTextCount = c.diagnostics.count { it.code == "SMALL_FONT_SIZE" }
        val contrastIssues = c.diagnostics.count { it.code == "LOW_CONTRAST" }
        val wordCount = c.ops.sumOf { op ->
            when (val pl = op.payload) {
                is OpPayload.Text -> pl.content.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
                is OpPayload.Callout -> pl.content.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
                else -> 0
            }
        }
        val estimatedReadingSec = ((wordCount / 2.5) * 10.0).roundToInt() / 10.0
        return McpJson.obj(
            "readyForExport" to (errors == 0),
            "errorCount" to errors,
            "warningCount" to warnings,
            "overlapCount" to c.overlaps.size,
            "offCanvasCount" to offCanvasCount,
            "smallTextCount" to smallTextCount,
            "contrastIssues" to contrastIssues,
            "wordCount" to wordCount,
            "estimatedReadingSec" to estimatedReadingSec,
            "totalDurationSec" to ((c.totalDurationNs / 1_000_000_000.0) * 10.0).roundToInt() / 10.0
        )
    }

    private fun defaultOverridesJson(snap: OverrideSettingsSnapshot): Map<String, Any?> = McpJson.obj(
        "valid" to snap.parseResult.diagnostics.none { it.severity == com.jua.wbeditor.dsl.DiagnosticSeverity.ERROR },
        "script" to snap.script,
        "summaryBadges" to snap.parseResult.summaryBadges,
        "diagnostics" to snap.parseResult.diagnostics.map { diagToJson(it) },
        "defaultScript" to com.jua.wbeditor.dsl.OverrideScriptHelper.DEFAULT_SETTINGS_SCRIPT
    )

    private fun opToJson(op: TimelineOp): Map<String, Any?> = McpJson.obj(
        "opId" to op.opId,
        "sceneIndex" to op.sceneIndex,
        "line" to op.line,
        "startMs" to op.startNs / 1_000_000L,
        "endMs" to op.endNs / 1_000_000L,
        "cx" to op.bounds.cx.roundToInt(),
        "cy" to op.bounds.cy.roundToInt(),
        "width" to op.bounds.width.roundToInt(),
        "height" to op.bounds.height.roundToInt(),
        "kind" to when (val pl = op.payload) {
            is OpPayload.DrawSvg -> "draw_svg"
            is OpPayload.DrawImage -> "draw_image"
            is OpPayload.Chart -> "chart_${pl.kind.dslName}"
            is OpPayload.Counter -> "counter"
            is OpPayload.Text -> "text"
            is OpPayload.Callout -> "callout"
            is OpPayload.Connect -> "connect"
            is OpPayload.Erase -> "erase"
            is OpPayload.Camera -> "camera"
            is OpPayload.Card -> "card"
            is OpPayload.Shape -> "shape_${pl.kind.dslName}"
            is OpPayload.Formula -> "formula"
            is OpPayload.Animate -> "animate"
            else -> "other"
        }
    )

    private fun diagToJson(d: com.jua.wbeditor.dsl.Diagnostic): Map<String, Any?> = McpJson.obj(
        "line" to d.line,
        "severity" to d.severity.name,
        "code" to d.code,
        "message" to d.message,
        "hint" to d.hint,
        "suggestedFix" to d.suggestedFix
    )

    private fun overlapToJson(issue: OverlapIssue, ops: List<TimelineOp>): Map<String, Any?> {
        val opBounds = ops.firstOrNull { it.opId == issue.opId && it.line == issue.line }?.bounds
        val boundsMap = opBounds?.let {
            McpJson.obj(
                "cx" to it.cx.roundToInt(),
                "cy" to it.cy.roundToInt(),
                "width" to it.width.roundToInt(),
                "height" to it.height.roundToInt()
            )
        }
        return McpJson.obj(
            "line" to issue.line,
            "sceneIndex" to issue.sceneIndex,
            "sceneId" to issue.sceneId,
            "opId" to issue.opId,
            "startMs" to issue.startNs / 1_000_000L,
            "overlappingWithLines" to issue.overlappingWithLines,
            "summary" to issue.summary,
            "lineCode" to issue.lineCode,
            "bounds" to boundsMap,
            "culpritSegments" to issue.causeSpans.map { span ->
                McpJson.obj(
                    "snippet" to span.snippet,
                    "startCol" to span.startCol,
                    "endCol" to span.endCol,
                    "lineOffsetStart" to span.lineOffsetStart,
                    "lineOffsetEnd" to span.lineOffsetEnd,
                    "reason" to span.reason
                )
            }
        )
    }

    private fun templateToJson(t: StarterTemplate, includeScript: Boolean): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m["id"] = t.id
        m["title"] = t.title
        m["subtitle"] = t.subtitle
        m["aspectRatio"] = t.aspectRatio
        if (includeScript) m["script"] = t.script
        return m
    }

    private fun resourceDesc(uri: String, name: String, desc: String, mime: String) = McpJson.obj(
        "uri" to uri, "name" to name, "description" to desc, "mimeType" to mime
    )

    private fun jsonRpcResult(id: Any?, result: Any): String = McpJson.stringify(
        McpJson.obj("jsonrpc" to "2.0", "id" to id, "result" to result)
    )

    private fun jsonRpcError(id: Any?, code: Int, message: String): String = McpJson.stringify(
        McpJson.obj("jsonrpc" to "2.0", "id" to id, "error" to McpJson.obj("code" to code, "message" to message))
    )

    private fun toolDefinitions(): List<Map<String, Any?>> = listOf(
        toolDef("search", "Search ScribeForge projects, starter templates, bundled icons, and .sf DSL documentation.", mapOf(
            "query" to prop("string", "Search query string")
        ), listOf("query"), readOnly = true, idempotent = true),
        toolDef("fetch", "Fetch the full script, documentation, or asset details for a result ID returned by search.", mapOf(
            "id" to prop("string", "Document ID from search results (e.g. project:<id>, template:<id>, doc:dsl-spec, icon:<name>)")
        ), listOf("id"), readOnly = true, idempotent = true),
        toolDef("get_dsl_spec", "Get the compact ScribeForge .sf script specification, themes, fonts, charts, SFX, transitions, and current global overrides.", emptyMap(), readOnly = true, idempotent = true),
        toolDef("get_default_overrides", "Get the global default 'override' rules script, parsed summaryBadges, and diagnostics applied across all projects.", emptyMap(), readOnly = true, idempotent = true),
        toolDef("set_default_overrides", "Update and persist the global default 'override' rules applied across all projects (or pass reset:true to restore defaults).", mapOf(
            "script" to prop("string", "Override settings script (e.g. 'override icon_scale:0.6..1.8 font_size:28..72 speed:0.8..1.5')"),
            "reset" to prop("boolean", "Set true to reset global overrides back to factory defaults")
        ), idempotent = true),
        toolDef("reset_default_overrides", "Reset the global default 'override' rules back to factory defaults.", emptyMap(), idempotent = true),
        toolDef("list_icons", "List bundled vector icons available for draw icon:<name>.", mapOf(
            "category" to prop("string", "Optional category filter"),
            "query" to prop("string", "Optional keyword filter")
        ), readOnly = true, idempotent = true),
        toolDef("list_shapes", "List all supported vector shape kinds for shape <kind>.", mapOf(
            "query" to prop("string", "Optional keyword filter")
        ), readOnly = true, idempotent = true),
        toolDef("list_templates", "List starter whiteboard & infographic templates.", mapOf(
            "includeScript" to prop("boolean", "Include full DSL script (default true)")
        ), readOnly = true, idempotent = true),
        toolDef("list_projects", "List all ScribeForge video projects stored on the device.", emptyMap(), readOnly = true, idempotent = true),
        toolDef("get_project", "Get a project's full script, compiled scenes, elements with #opId & coordinates, and diagnostics.", mapOf(
            "projectId" to prop("string", "Project ID")
        ), listOf("projectId"), readOnly = true, idempotent = true),
        toolDef("create_project", "Create a new explainer video project from scratch, from a starter template, or with a full .sf script.", mapOf(
            "title" to prop("string", "Project title"),
            "script" to prop("string", "Optional full .sf DSL script"),
            "templateId" to prop("string", "Optional starter template ID"),
            "aspectRatio" to prop("string", "16:9, 9:16, 1:1, or 4:5 (default 16:9)"),
            "theme" to prop("string", "whiteboard_modern | warm_paper | dark_slate | notebook_paper | notebook_dark | chalkboard | blueprint | kraft_paper | midnight_oled | pastel_kids | bold_comic | minimal_corporate | cyber_neon | sepia_vintage | mint_studio | clinical_lab | nature_doc"),
            "font" to prop("string", "sans | serif | mono | hand | condensed"),
            "hand" to prop("string", "marker | stylus | pencil | pen | chalk | brush | finger | none"),
            "fps" to prop("integer", "Frame rate 15..60 (default 30)"),
            "sceneId" to prop("string", "Initial scene ID (default intro)"),
            "bg" to prop("string", "Initial background hex color")
        ), listOf("title")),
        toolDef("duplicate_project", "Duplicate an existing project and its assets.", mapOf("projectId" to prop("string", "Source project ID")), listOf("projectId")),
        toolDef("rename_project", "Rename an existing project.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "title" to prop("string", "New project title")
        ), listOf("projectId", "title"), idempotent = true),
        toolDef("delete_project", "Delete a project by ID.", mapOf("projectId" to prop("string", "Project ID")), listOf("projectId"), destructive = true, idempotent = true),
        toolDef("validate_script", "Dry-run compile a .sf script without saving, returning scenes, duration, diagnostics, and spatial overlaps with culpritSegments.", mapOf(
            "script" to prop("string", "Full .sf DSL source")
        ), listOf("script"), readOnly = true, idempotent = true),
        toolDef("get_overlaps", "Inspect all spatially overlapping elements across scenes for a projectId or raw script, highlighting exact culpritSegments (coordinates, scale/size, or colliding captions) on each line.", mapOf(
            "projectId" to prop("string", "Project ID to inspect (optional if 'script' is provided)"),
            "script" to prop("string", "Optional raw .sf DSL source to check without saving")
        ), readOnly = true, idempotent = true),
        toolDef("set_script", "Replace a project's full .sf script, recompile immediately, and sync live to the Studio canvas.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "script" to prop("string", "Complete .sf script"),
            "title" to prop("string", "Optional updated project title"),
            "expectedHash" to prop("string", "Optional scriptHash for optimistic concurrency control")
        ), listOf("projectId", "script"), idempotent = true),
        toolDef("patch_script_lines", "Make a targeted edit to a project's script via search/replace or line numbers.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "search" to prop("string", "Exact substring to replace"),
            "replace" to prop("string", "Replacement text"),
            "startLine" to prop("integer", "1-based start line"),
            "endLine" to prop("integer", "1-based end line"),
            "newText" to prop("string", "Replacement lines"),
            "expectedHash" to prop("string", "Optional scriptHash for optimistic concurrency control")
        ), listOf("projectId")),
        toolDef("update_project_settings", "Update global @canvas, @fps, @theme, @hand, or @font headers on a project.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "aspectRatio" to prop("string", "16:9, 9:16, 1:1, or 4:5"),
            "width" to prop("integer", "Custom logical canvas width"),
            "height" to prop("integer", "Custom logical canvas height"),
            "fps" to prop("integer", "Frames per second"),
            "theme" to prop("string", "whiteboard_modern | warm_paper | dark_slate | notebook_paper | notebook_dark | chalkboard | blueprint | kraft_paper | midnight_oled | clinical_lab | nature_doc"),
            "hand" to prop("string", "marker | stylus | none"),
            "font" to prop("string", "sans | serif | mono | hand | condensed"),
            "title" to prop("string", "Optional new title")
        ), listOf("projectId"), idempotent = true),
        toolDef("list_scenes", "List all scenes in a project with start/end times, transitions, music, and elements.", mapOf(
            "projectId" to prop("string", "Project ID")
        ), listOf("projectId"), readOnly = true, idempotent = true),
        toolDef("add_scene", "Append or insert a new @scene with optional surface settings, DSL statements, and end transition.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "sceneId" to prop("string", "Unique scene identifier"),
            "bg" to prop("string", "Background hex color e.g. #FAFAFA"),
            "music" to prop("string", "Optional imported audio filename, Library/Audio file, or Downloads path"),
            "musicVolume" to prop("number", "Background music gain/volume 0.0..2.0 (default 0.34)"),
            "pattern" to prop("string", "Board pattern: dots_dense | dots_subtle | grid | ruled | isometric | crosshair | none"),
            "grain" to prop("number", "Paper grain strength 0.0..1.0"),
            "vignette" to prop("number", "Radial edge vignette 0.0..1.0"),
            "voiceFile" to prop("string", "Optional imported WAV/MP3 narration asset filename or Downloads path"),
            "voiceVolume" to prop("number", "Narration voiceover gain/volume 0.0..2.0 (default 1.0)"),
            "sfx" to prop("string", "Scene default SFX kind or 'none' to disable"),
            "sfxVolume" to prop("number", "Scene default SFX gain/volume 0.0..2.0"),
            "statements" to prop("array", "Optional array of DSL command lines inside the scene"),
            "transition" to prop("string", "wipe_left | wipe_right | wipe_up | wipe_down | push_left | push_right | push_up | push_down | fade | zoom_out | zoom_in | iris | none"),
            "insertAtIndex" to prop("integer", "Optional 0-based insertion index")
        ), listOf("projectId", "sceneId")),
        toolDef("update_scene", "Modify a scene's background, surface pattern/grain/vignette, music/voiceFile, statements, or delete the scene.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "sceneId" to prop("string", "Scene ID"),
            "sceneIndex" to prop("integer", "Alternative 0-based scene index"),
            "bg" to prop("string", "New background hex color"),
            "music" to prop("string", "New music filename, Downloads path, or 'none' to remove"),
            "musicVolume" to prop("number", "Background music gain/volume 0.0..2.0"),
            "pattern" to prop("string", "Board pattern: dots_dense | dots_subtle | grid | ruled | isometric | crosshair | none"),
            "grain" to prop("number", "Paper grain strength 0.0..1.0"),
            "vignette" to prop("number", "Radial edge vignette 0.0..1.0"),
            "voiceFile" to prop("string", "Imported WAV/MP3 narration filename, Downloads path, or 'none' to remove"),
            "voiceVolume" to prop("number", "Narration voiceover gain/volume 0.0..2.0"),
            "sfx" to prop("string", "Scene default SFX kind or 'none' to disable"),
            "sfxVolume" to prop("number", "Scene default SFX gain/volume 0.0..2.0"),
            "statements" to prop("array", "Replace scene body statements"),
            "delete" to prop("boolean", "Set true to delete this scene")
        ), listOf("projectId"), destructive = true),
        toolDef("reorder_scenes", "Reorder scenes in a project by passing an ordered array of scene IDs.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "sceneOrder" to prop("array", "Ordered list of scene IDs")
        ), listOf("projectId", "sceneOrder"), idempotent = true),
        toolDef("add_element", "Add any animated element or whiteboard preset (text, draw_icon, draw_svg, draw_image, draw_shape, shape, card, formula, animate, sticky_note, checklist, bullet_list, numbered_list, number_line, venn, flowchart, dna_strand, punnett_square, ph_scale, periodic_tile, reaction_equation, legend, chart, counter, callout, connect, camera, erase, sfx, wait, transition) to a scene cleanly.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "sceneId" to prop("string", "Target scene ID (defaults to last scene)"),
            "sceneIndex" to prop("integer", "Alternative 0-based scene index"),
            "kind" to prop("string", "text | draw_icon | draw_svg | draw_image | draw_shape | shape | card | formula | animate | sticky_note | checklist | bullet_list | numbered_list | number_line | venn | flowchart | dna_strand | punnett_square | ph_scale | periodic_tile | reaction_equation | legend | chart | counter | callout | connect | camera | erase | sfx | wait | transition"),
            "dslLine" to prop("string", "Optional raw DSL statement instead of structured fields"),
            "id" to prop("string", "Optional #id tag for callout/connect/camera/animate/update"),
            "timing" to prop("string", "Optional timing prefix e.g. +0.3s or @1.5s"),
            "x" to prop("number", "Logical canvas X coordinate"),
            "y" to prop("number", "Logical canvas Y coordinate"),
            "text" to prop("string", "Text (supports **bold**, *italic*, `code`, ~~strike~~, __underline__, _{sub}, ^{sup}, [#color|text], [bg:#color|text]) or callout content"),
            "expr" to prop("string", "Formula expression e.g. '\\\\sum_{i=1}^n \\\\sqrt{x_i} = \\\\boxed{E}' for formula"),
            "halo" to prop("boolean", "Paper sticker halo outline for formula"),
            "body" to prop("string", "Shorthand body text inside a card"),
            "children" to prop("array", "Optional child DSL statements inside a card"),
            "items" to prop("array", "Optional string items for checklist, bullet_list, numbered_list, venn, flowchart, dna_strand, punnett_square, reaction_equation, or legend"),
            "icon" to prop("string", "Bundled icon name for draw_icon"),
            "svg" to prop("string", "Imported SVG filename for draw_svg"),
            "image" to prop("string", "Imported image filename for draw_image"),
            "shape" to prop("string", "Shape name: rect | circle | ellipse | pill | divider | orbital | brace | dot | triangle | diamond | hexagon | star | arrow_block | chevron | speech_bubble | thought_bubble | cloud | banner | cylinder | blob | number_line | wave | axis | arc | highlight_band | coordinate_plane | magnifier | resistor | capacitor | spring_coil | lens_convex | prism"),
            "direction" to prop("string", "Shape direction for brace/triangle/arrow_block: up | down | left | right"),
            "points" to prop("integer", "Number of points/sides for star/polygon (3..12)"),
            "cycles" to prop("number", "Wave cycles for wave shape (0.5..12)"),
            "start_angle" to prop("number", "Arc start angle in degrees"),
            "sweep" to prop("number", "Arc sweep angle in degrees (-360..360)"),
            "rings" to prop("integer", "Orbital ring count (1..8)"),
            "transparent" to prop("boolean", "Invisible container card for grouping & group animation"),
            "divider" to prop("boolean", "Show header divider inside card"),
            "label" to prop("string", "Caption below icon/counter/image or pill label on connect"),
            "chartKind" to prop("string", "bar | hbar | donut | pie | line | area | table | gauge | funnel | timeline | kpi | scatter | histogram | box_plot"),
            "entries" to prop("string", "Chart entries e.g. 'Q1:20, Q2:50, Q3:90' or array of {label,value}"),
            "title" to prop("string", "Chart or card title"),
            "from" to prop("number", "Counter start value"),
            "to" to prop("number", "Counter end value"),
            "dx" to prop("number", "Animate horizontal delta px"),
            "dy" to prop("number", "Animate vertical delta px"),
            "rotate" to prop("number", "Animate rotation angle in degrees"),
            "pulse" to prop("boolean", "Animate pulse scale wave"),
            "bob" to prop("boolean", "Animate gentle floating bob"),
            "spin" to prop("boolean", "Animate continuous spin"),
            "shake" to prop("boolean", "Animate dampened impact shake"),
            "prefix" to prop("string", "Counter prefix e.g. '$'"),
            "suffix" to prop("string", "Counter suffix e.g. '%'"),
            "decimals" to prop("integer", "Counter decimal places (0..4)"),
            "target" to prop("string", "Target #id or bars.item[2] for callout/camera/animate/erase"),
            "fromTarget" to prop("string", "Start #id for connect"),
            "toTarget" to prop("string", "End #id for connect"),
            "offsetX" to prop("integer", "Callout badge horizontal offset"),
            "offsetY" to prop("integer", "Callout badge vertical offset"),
            "dashed" to prop("boolean", "Dashed line for connect or shape"),
            "flow" to prop("boolean", "Animated marching dashes along connect line"),
            "route" to prop("string", "Connect routing: straight | elbow | curved | arc"),
            "arrows" to prop("string", "Connect arrowheads: end | start | both | none"),
            "head" to prop("string", "Connect arrowhead style: triangle | open | dot | diamond"),
            "color" to prop("string", "Primary hex color"),
            "accent" to prop("string", "Accent hex color"),
            "bg" to prop("string", "Highlight background hex color for text"),
            "fill" to prop("string", "Fill hex color for card or shape"),
            "border" to prop("string", "Border hex color for card or shape"),
            "padding" to prop("integer", "Card inner padding px"),
            "gap" to prop("integer", "Card child spacing px"),
            "material" to prop("string", "Tactile material: flat | paper | watercolor | glass | chalk | torn_paper"),
            "shadow" to prop("string", "Drop shadow: none | soft | card | stacked | hard | float | glow"),
            "tilt" to prop("number", "Element rotation angle in degrees"),
            "glow" to prop("number", "Soft glow intensity 0.0..1.0"),
            "opacity" to prop("number", "Element opacity 0.0..1.0"),
            "scale" to prop("number", "Scale multiplier (0.2..5.0)"),
            "size" to prop("integer", "Font size in logical px"),
            "width" to prop("integer", "Width for chart/text/card/shape"),
            "height" to prop("integer", "Height for chart/card/shape"),
            "align" to prop("string", "Text alignment: center | left"),
            "outline" to prop("string", "SVG fill mode: auto | keep | fade | wipe"),
            "stroke" to prop("number", "Stroke width (1..32)"),
            "radius" to prop("number", "Corner radius (0..80)"),
            "style" to prop("string", "Animation style (write|type|pop|highlight|fade) or connector/transition style"),
            "hand" to prop("string", "marker | stylus | pencil | pen | chalk | brush | finger | none"),
            "sfx" to prop("string", "whoosh | pop | chime | tick | scribble | swipe | erase | paper_slide | ink_swipe | soft_pop | success | alert | flip | thud | sparkle | none | <custom_sfx.mp3>"),
            "sfxVolume" to prop("number", "Optional SFX gain/volume (0.0 to 2.0; 0 disables)"),
            "ease" to prop("string", "linear | cubic_in | cubic_out | cubic_in_out | expo_out | back_out | spring | elastic"),
            "zoom" to prop("number", "Camera zoom factor (0.4..4.0)"),
            "tiltX" to prop("number", "2.5D camera pitch angle in degrees (-35..35)"),
            "tiltY" to prop("number", "2.5D camera yaw angle in degrees (-35..35)"),
            "roll" to prop("number", "2.5D camera roll angle in degrees (-45..45)"),
            "drift" to prop("boolean", "Subtle handheld camera micro-drift"),
            "durationSec" to prop("number", "Animation duration in seconds")
        ), listOf("projectId", "kind")),
        toolDef("update_element", "Edit any properties (timing, coordinates/pan, text/label, asset, chart data, counter bounds, targets, material, shadow, tilt, 2.5D camera, connect routing, style, sizing, colors, duration, hand, ease, sfx) of an existing element by opId.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "opId" to prop("string", "Element #id from get_project or render_screenshot"),
            "timing" to prop("string", "Timing prefix e.g. '+0.3s', '@1.5s', '->', or 'sequential' to clear"),
            "x" to prop("number", "New X coordinate (or camera pan X)"),
            "y" to prop("number", "New Y coordinate (or camera pan Y)"),
            "text" to prop("string", "Updated quoted text, callout message, or caption label"),
            "label" to prop("string", "Updated caption label on draw/counter (pass empty string to clear)"),
            "icon" to prop("string", "New bundled icon name for draw elements"),
            "svg" to prop("string", "New imported SVG filename for draw elements"),
            "image" to prop("string", "New imported image filename for draw elements"),
            "shape" to prop("string", "New built-in shape name for draw/shape elements"),
            "chartKind" to prop("string", "New chart kind: bar | hbar | donut | pie | line | area | table | gauge | funnel | timeline | kpi | scatter | histogram | box_plot"),
            "entries" to prop("string", "Updated chart entries e.g. 'Q1:20, Q2:50' or array of {label,value}"),
            "title" to prop("string", "Updated chart or card title"),
            "from" to prop("number", "Updated counter start value"),
            "to" to prop("number", "Updated counter end value"),
            "prefix" to prop("string", "Updated counter prefix"),
            "suffix" to prop("string", "Updated counter suffix"),
            "decimals" to prop("integer", "Updated counter decimal places (0..4)"),
            "target" to prop("string", "Updated target #id or chart.item[i] for callout/camera/erase"),
            "fromTarget" to prop("string", "Updated start #id for connect"),
            "toTarget" to prop("string", "Updated end #id for connect"),
            "offsetX" to prop("integer", "Updated callout horizontal offset"),
            "offsetY" to prop("integer", "Updated callout vertical offset"),
            "dashed" to prop("boolean", "Dashed line toggle for connect or shape"),
            "route" to prop("string", "Connect routing: straight | elbow | curved | arc"),
            "arrows" to prop("string", "Connect arrowheads: end | start | both | none"),
            "head" to prop("string", "Connect arrowhead style: triangle | open | dot | diamond"),
            "zoom" to prop("number", "Updated camera zoom factor (0.4..4.0)"),
            "tiltX" to prop("number", "2.5D camera pitch angle in degrees"),
            "tiltY" to prop("number", "2.5D camera yaw angle in degrees"),
            "roll" to prop("number", "2.5D camera roll angle in degrees"),
            "drift" to prop("boolean", "Subtle handheld camera micro-drift"),
            "halo" to prop("boolean", "Paper sticker halo toggle for formula"),
            "material" to prop("string", "Tactile material: flat | paper | watercolor | glass | chalk | torn_paper"),
            "shadow" to prop("string", "Drop shadow: none | soft | card | stacked | hard | float | glow"),
            "tilt" to prop("number", "Element rotation angle in degrees"),
            "glow" to prop("number", "Soft glow intensity 0.0..1.0"),
            "opacity" to prop("number", "Element opacity 0.0..1.0"),
            "scale" to prop("number", "New scale multiplier (0.2..5.0)"),
            "size" to prop("integer", "New font/counter/formula size in logical px"),
            "width" to prop("integer", "New width for text or chart"),
            "height" to prop("integer", "New height for chart"),
            "color" to prop("string", "New hex color"),
            "accent" to prop("string", "New accent hex color"),
            "bg" to prop("string", "New highlight background hex color for text"),
            "fill" to prop("string", "New fill hex color for card/shape"),
            "border" to prop("string", "New border hex color for card/shape"),
            "align" to prop("string", "Text alignment: center | left"),
            "outline" to prop("string", "SVG fill mode: auto | keep | fade | wipe"),
            "stroke" to prop("number", "Stroke width (1..32)"),
            "order" to prop("string", "SVG stroke order: natural | default"),
            "radius" to prop("number", "Corner radius (0..80)"),
            "durationSec" to prop("number", "New duration in seconds"),
            "hand" to prop("string", "marker | stylus | pencil | pen | chalk | brush | finger | none"),
            "style" to prop("string", "New text/connector style"),
            "ease" to prop("string", "New easing curve"),
            "sfx" to prop("string", "New SFX kind, 'none', or custom audio file"),
            "sfxVolume" to prop("number", "New SFX gain/volume (0.0 to 2.0; 0 disables)")
        ), listOf("projectId", "opId"), idempotent = true),
        toolDef("delete_element", "Remove an element by opId from a project script.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "opId" to prop("string", "Element #id")
        ), listOf("projectId", "opId"), destructive = true, idempotent = true),
        toolDef("list_project_assets", "List imported custom SVGs, photos, and audio tracks in a project.", mapOf(
            "projectId" to prop("string", "Project ID")
        ), listOf("projectId"), readOnly = true, idempotent = true),
        toolDef("render_screenshot", "Render and return a PNG/JPEG screenshot image of the video canvas at ANY timestamp (timeMs, timeSec, or sceneId + sceneProgress), optionally with labeled #opId bounding boxes.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "timeMs" to prop("integer", "Exact timeline timestamp in milliseconds"),
            "timeSec" to prop("number", "Alternative timeline timestamp in seconds"),
            "sceneId" to prop("string", "Alternative scene ID to inspect"),
            "sceneProgress" to prop("number", "Fraction 0.0..1.0 within sceneId (default 0.85)"),
            "width" to prop("integer", "Output image width px (160..1920, default 960)"),
            "height" to prop("integer", "Output image height px (optional, preserves aspect ratio)"),
            "showOpBounds" to prop("boolean", "Overlay dashed bounding boxes and #opId coordinates"),
            "format" to prop("string", "png (default) or jpeg")
        ), listOf("projectId"), readOnly = true, idempotent = true),
        toolDef("render_storyboard", "Render a multi-frame storyboard sequence across the timeline (or at explicit timestampsSec) to inspect the entire explainer video in one call.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "frameCount" to prop("integer", "Number of keyframes to sample across the video (1..8)"),
            "timestampsSec" to prop("array", "Optional explicit list of timestamps in seconds (max 8)", itemType = "number"),
            "width" to prop("integer", "Frame width px (default 640)"),
            "showOpBounds" to prop("boolean", "Overlay #opId bounding boxes"),
            "format" to prop("string", "jpeg (default) or png")
        ), listOf("projectId"), readOnly = true, idempotent = true),
        toolDef("export_project_video", "Start hardware MP4 video export with 48kHz stereo SFX & music for a project.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "resolution" to prop("string", "720p, 1080p (default), or 4k"),
            "fps" to prop("integer", "24..60 (default 30)"),
            "includeAudio" to prop("boolean", "Include SFX & music (default true)"),
            "sceneIndex" to prop("integer", "Optional single scene index to export")
        ), listOf("projectId")),
        toolDef("get_export_status", "Check current MP4 video export progress or completion output.", emptyMap(), readOnly = true, idempotent = true),
        toolDef("cancel_export", "Cancel a currently running MP4 video export.", mapOf(
            "jobId" to prop("string", "Optional export job ID to cancel")
        ), idempotent = true),
        toolDef("undo_script", "Revert a project's script to the previous snapshot in its undo history.", mapOf(
            "projectId" to prop("string", "Project ID")
        ), listOf("projectId")),
        toolDef("import_asset", "Upload an SVG, image, or audio asset into a project's asset folder.", mapOf(
            "projectId" to prop("string", "Project ID"),
            "kind" to prop("string", "svg | image | audio"),
            "filename" to prop("string", "Target filename e.g. diagram.svg"),
            "contentBase64" to prop("string", "Base64-encoded file bytes"),
            "svgText" to prop("string", "Raw UTF-8 SVG XML text (alternative to contentBase64 when kind='svg')")
        ), listOf("projectId", "kind", "filename")),
        toolDef("add_library_item", "Save a custom icon, SVG, image, DSL item, SFX, or audio track into the persistent public external library (Documents/ScribeForge/Library) so it survives app uninstall and is available across all projects.", mapOf(
            "kind" to prop("string", "icon | svg | image | item | sfx | audio"),
            "name" to prop("string", "Unique slug or filename (e.g. 'helicase', 'explosion.mp3', or 'bgm.mp3')"),
            "category" to prop("string", "Category label (default 'Custom')"),
            "description" to prop("string", "Optional description for reusable DSL items"),
            "paths" to prop("array", "SVG path 'd' strings (for kind='icon')"),
            "svgText" to prop("string", "Raw UTF-8 SVG XML (for kind='svg', or auto-extracts <path d> for kind='icon')"),
            "contentBase64" to prop("string", "Base64-encoded SVG, PNG/JPG/WEBP, or MP3/WAV/M4A bytes"),
            "sourcePath" to prop("string", "Optional Downloads path/filename (e.g. from list_downloads_audio) for kind='sfx' or 'audio'"),
            "dsl" to prop("string", "Reusable .sf DSL snippet (for kind='item')")
        ), listOf("kind", "name")),
        toolDef("list_library_items", "List all custom icons, SVGs, images, DSL items, SFX (Library/SFX/), and audio tracks (Library/Audio/) stored in the persistent external library (Documents/ScribeForge/Library).", emptyMap(), readOnly = true, idempotent = true),
        toolDef("remove_library_item", "Remove an item from the persistent external library.", mapOf(
            "kind" to prop("string", "icon | svg | image | item | sfx | audio"),
            "name" to prop("string", "Item name or filename to remove")
        ), listOf("kind", "name"), destructive = true),
        toolDef("sync_external_library", "Re-scan Documents/ScribeForge/Library and any linked SAF folder to restore or refresh custom icons, SVGs, images, DSL items, SFX, and audio tracks.", emptyMap()),
        toolDef("list_downloads_audio", "List .mp3 (or all audio) files in the device's public Download directory so you can source their path directly in DSL (music:\"<path>\", sfx \"<path>\") or import them.", mapOf(
            "extension" to prop("string", "File extension filter: 'mp3' (default), 'wav', 'm4a', 'ogg', or 'all'"),
            "query" to prop("string", "Optional case-insensitive filename substring filter")
        ), readOnly = true, idempotent = true),
        toolDef("import_downloads_audio", "Import an audio file (.mp3/.wav/.m4a) from the Download directory into a project's assets and/or the persistent external library (Library/SFX/ or Library/Audio/).", mapOf(
            "pathOrName" to prop("string", "Full path, content:// URI, or filename from list_downloads_audio"),
            "projectId" to prop("string", "Optional project ID to copy into project assets"),
            "saveToLibrary" to prop("string", "Optional persistent library target: 'sfx' (Library/SFX/) or 'audio' (Library/Audio/)"),
            "name" to prop("string", "Optional target filename override")
        ), listOf("pathOrName")),
        toolDef("get_capabilities", "Return exact supported DSL themes, fonts, hands, transitions, charts, easing, SFX, limits, and bundled icons for this version.", emptyMap(), readOnly = true, idempotent = true)
    )

    private fun toolDef(
        name: String,
        description: String,
        properties: Map<String, Map<String, Any?>>,
        required: List<String> = emptyList(),
        readOnly: Boolean = false,
        destructive: Boolean = false,
        idempotent: Boolean = false
    ): Map<String, Any?> = McpJson.obj(
        "name" to name,
        "description" to description,
        "inputSchema" to McpJson.obj(
            "type" to "object",
            "properties" to properties,
            "required" to required
        ),
        "annotations" to McpJson.obj(
            "readOnlyHint" to readOnly,
            "destructiveHint" to destructive,
            "idempotentHint" to idempotent,
            "openWorldHint" to false
        )
    )

    private fun prop(type: String, description: String, itemType: String = "string"): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m["type"] = type
        m["description"] = description
        if (type == "array") m["items"] = McpJson.obj("type" to itemType)
        return m
    }

    companion object {
        private val SUPPORTED_PROTOCOL_VERSIONS = setOf(
            "2025-11-25",
            "2025-06-18",
            "2025-03-26",
            "2024-11-05"
        )
    }
}
