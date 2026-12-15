package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ScribeForgeApp
import com.example.audio.TtsVoiceCache
import com.example.dsl.AssetRef
import com.example.dsl.CompiledTimeline
import com.example.dsl.CursorStyle
import com.example.dsl.Diagnostic
import com.example.dsl.DslCompiler
import com.example.dsl.LlmPromptSpec
import com.example.dsl.OpPayload
import com.example.dsl.TimelineOp
import com.example.encoder.EncoderProfileSelector
import com.example.encoder.ExportCodec
import com.example.encoder.ExportForegroundService
import com.example.encoder.ExportJobRequest
import com.example.encoder.ExportPresetConfig
import com.example.encoder.ExportResolution
import com.example.encoder.ExportStateBus
import com.example.encoder.ExportStatus
import com.example.render.BakedTimeline
import com.example.svg.BakedSvg
import com.example.svg.BundledIconCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

data class StudioUiState(
    val projectId: String = "",
    val title: String = "Untitled",
    val scriptField: TextFieldValue = TextFieldValue(""),
    val compiled: CompiledTimeline = DslCompiler.compile(""),
    val bakedTimeline: BakedTimeline = BakedTimeline(compiled, emptyMap()),
    val diagnostics: List<Diagnostic> = emptyList(),
    val playheadNs: Long = 0L,
    val isPlaying: Boolean = false,
    val selectedOpId: String? = null,
    val defaultCursor: CursorStyle = CursorStyle.MARKER,
    val importedSvgs: List<String> = emptyList(),
    val stageExpanded: Boolean = false,
    val showGridOverlay: Boolean = false,
    val canUndo: Boolean = false,
    val statusToast: String? = null,
    val previewedSvg: BakedSvg? = null,
    val previewedAssetName: String? = null,
    val exportPresets: List<ExportPresetConfig> = emptyList()
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ScribeForgeApp
    private val projectRepo = app.projectRepository
    private val svgRepo = app.svgRepo

    private val compilerDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val assetIoDispatcher = Dispatchers.IO.limitedParallelism(2)

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    val exportStatus: StateFlow<ExportStatus> = ExportStateBus.state

    private val scriptInputFlow = MutableStateFlow("")
    private val undoStack = ArrayDeque<String>()
    private var saveJob: Job? = null
    private var loadedProjectId: String? = null

    init {
        @OptIn(kotlinx.coroutines.FlowPreview::class)
        viewModelScope.launch {
            scriptInputFlow
                .debounce(150L)
                .collectLatest { source ->
                    if (loadedProjectId == null) return@collectLatest
                    compileAndBake(source)
                }
        }
    }

    fun loadProject(projectId: String) {
        if (loadedProjectId == projectId) return
        loadedProjectId = projectId
        viewModelScope.launch {
            val entity = projectRepo.getProject(projectId) ?: return@launch
            val cursor = CursorStyle.fromDsl(entity.defaultCursor)
            val svgs = withContext(assetIoDispatcher) { svgRepo.listProjectSvgs(projectId) }
            undoStack.clear()
            _uiState.update {
                it.copy(
                    projectId = entity.id,
                    title = entity.title,
                    scriptField = TextFieldValue(entity.scriptContent),
                    defaultCursor = cursor,
                    importedSvgs = svgs,
                    playheadNs = 0L,
                    isPlaying = false,
                    selectedOpId = null
                )
            }
            scriptInputFlow.value = entity.scriptContent
            compileAndBake(entity.scriptContent, immediate = true)
        }
    }

    fun onScriptChanged(newValue: TextFieldValue) {
        val oldText = _uiState.value.scriptField.text
        if (oldText != newValue.text) {
            if (undoStack.size > 40) undoStack.removeFirst()
            undoStack.addLast(oldText)
        }
        _uiState.update {
            it.copy(scriptField = newValue, canUndo = undoStack.isNotEmpty())
        }
        scriptInputFlow.value = newValue.text
        scheduleSave()
    }

    fun undoScript() {
        val prev = undoStack.removeLastOrNull() ?: return
        _uiState.update {
            it.copy(
                scriptField = TextFieldValue(prev, selection = TextRange(prev.length)),
                canUndo = undoStack.isNotEmpty()
            )
        }
        scriptInputFlow.value = prev
        scheduleSave()
    }

    fun updateTitle(newTitle: String) {
        val clean = newTitle.trim().ifEmpty { "Untitled" }
        _uiState.update { it.copy(title = clean) }
        scheduleSave()
    }

    fun setDefaultCursor(cursor: CursorStyle) {
        val text = _uiState.value.scriptField.text
        val updated = if (text.contains(Regex("^@hand\\s+\\S+", RegexOption.MULTILINE))) {
            text.replaceFirst(Regex("^@hand\\s+\\S+", RegexOption.MULTILINE), "@hand ${cursor.dslName}")
        } else {
            "@hand ${cursor.dslName}\n$text"
        }
        _uiState.update { it.copy(defaultCursor = cursor) }
        replaceScriptText(updated)
    }

    fun setCanvasPreset(width: Int, height: Int) {
        val text = _uiState.value.scriptField.text
        val target = "@canvas ${width}x${height}"
        val updated = if (text.contains(Regex("^@canvas\\s+\\S+", RegexOption.MULTILINE))) {
            text.replaceFirst(Regex("^@canvas\\s+\\S+", RegexOption.MULTILINE), target)
        } else {
            "$target\n$text"
        }
        replaceScriptText(updated)
    }

    fun toggleStageExpanded() {
        _uiState.update { it.copy(stageExpanded = !it.stageExpanded) }
    }

    fun toggleGridOverlay() {
        _uiState.update { it.copy(showGridOverlay = !it.showGridOverlay) }
    }

    fun togglePlayPause() {
        val state = _uiState.value
        if (state.isPlaying) {
            _uiState.update { it.copy(isPlaying = false) }
        } else {
            val totalNs = state.compiled.totalDurationNs.coerceAtLeast(1_000_000L)
            val startPlayhead = if (state.playheadNs >= totalNs - 30_000_000L) 0L else state.playheadNs
            _uiState.update { it.copy(isPlaying = true, playheadNs = startPlayhead, selectedOpId = null) }
        }
    }

    fun advancePlayheadBy(dtNs: Long) {
        val state = _uiState.value
        if (!state.isPlaying) return
        val clampedDt = dtNs.coerceIn(0L, 50_000_000L)
        val next = state.playheadNs + clampedDt
        val maxDur = state.compiled.totalDurationNs
        if (next >= maxDur) {
            _uiState.update { it.copy(playheadNs = maxDur, isPlaying = false) }
        } else {
            _uiState.update { it.copy(playheadNs = next) }
        }
    }

    fun seekToNs(timeNs: Long) {
        val maxDur = _uiState.value.compiled.totalDurationNs
        _uiState.update { it.copy(playheadNs = timeNs.coerceIn(0L, maxDur)) }
    }

    fun selectOpAt(logicalX: Float, logicalY: Float) {
        val state = _uiState.value
        val activeScene = state.compiled.sceneAt(state.playheadNs) ?: return
        val candidates = state.compiled.opsForScene(activeScene.index)
            .filter {
                it.startNs <= state.playheadNs &&
                    it.payload !is OpPayload.Camera &&
                    it.payload !is OpPayload.Erase &&
                    it.payload !is OpPayload.Callout &&
                    it.payload !is OpPayload.Connect
            }
            .reversed()

        val hit = candidates.firstOrNull { op ->
            val b = op.bounds
            abs(logicalX - b.cx) <= (b.width * 0.55f).coerceAtLeast(80f) &&
                abs(logicalY - b.cy) <= (b.height * 0.55f).coerceAtLeast(80f)
        }
        _uiState.update { it.copy(selectedOpId = hit?.opId) }
    }

    fun dragSelectedOpTo(logicalX: Float, logicalY: Float) {
        val state = _uiState.value
        val selId = state.selectedOpId ?: return
        val op = state.compiled.ops.firstOrNull { it.opId == selId } ?: return
        val clampedX = logicalX.coerceIn(60f, state.compiled.logicalWidth - 60f)
        val clampedY = logicalY.coerceIn(60f, state.compiled.logicalHeight - 60f)
        val patched = DslCompiler.patchPositionInScript(state.scriptField.text, op, clampedX, clampedY)
        if (patched != state.scriptField.text) {
            _uiState.update {
                it.copy(scriptField = it.scriptField.copy(text = patched))
            }
            scriptInputFlow.value = patched
            scheduleSave()
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedOpId = null) }
    }

    fun insertDslSnippet(snippet: String, asTopLevelScene: Boolean = false) {
        val current = _uiState.value.scriptField
        val text = current.text
        val formattedLine = if (asTopLevelScene) "\n$snippet\n" else "  $snippet\n"
        val insertPos = current.selection.end.coerceIn(0, text.length)
        val lineEnd = text.indexOf('\n', insertPos).let { if (it < 0) text.length else it + 1 }
        val prefix = if (lineEnd > 0 && text[lineEnd - 1] != '\n') "\n" else ""
        val newText = text.substring(0, lineEnd) + prefix + formattedLine + text.substring(lineEnd)
        val newCursor = (lineEnd + prefix.length + formattedLine.length).coerceAtMost(newText.length)
        replaceScriptText(newText, newCursor)
    }

    fun replaceScriptText(newText: String, cursorPos: Int = newText.length) {
        val oldText = _uiState.value.scriptField.text
        if (oldText != newText) {
            if (undoStack.size > 40) undoStack.removeFirst()
            undoStack.addLast(oldText)
        }
        _uiState.update {
            it.copy(
                scriptField = TextFieldValue(newText, selection = TextRange(cursorPos.coerceIn(0, newText.length))),
                canUndo = undoStack.isNotEmpty()
            )
        }
        scriptInputFlow.value = newText
        scheduleSave()
        viewModelScope.launch { compileAndBake(newText) }
    }

    fun buildCompactLlmPrompt(): String =
        LlmPromptSpec.buildCompactSpec(BundledIconCatalog.iconNames, _uiState.value.importedSvgs)

    fun importSvgUri(uri: Uri) {
        val pid = _uiState.value.projectId
        if (pid.isEmpty()) return
        viewModelScope.launch {
            val fileName = resolveDisplayName(uri) ?: "custom_${System.currentTimeMillis() % 10000}.svg"
            val result = projectRepo.importSvgFromUri(pid, uri, fileName)
            result.onSuccess { savedName ->
                val list = withContext(assetIoDispatcher) { svgRepo.listProjectSvgs(pid) }
                val baked = withContext(assetIoDispatcher) {
                    svgRepo.getOrBake(AssetRef.SvgFile(savedName), naturalOrder = true, projectId = pid)
                }
                _uiState.update {
                    it.copy(
                        importedSvgs = list,
                        previewedSvg = baked,
                        previewedAssetName = savedName,
                        statusToast = "Imported $savedName"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(statusToast = err.message ?: "SVG import failed") }
            }
        }
    }

    fun previewAsset(asset: AssetRef, displayName: String) {
        val pid = _uiState.value.projectId
        viewModelScope.launch {
            val baked = withContext(assetIoDispatcher) {
                svgRepo.getOrBake(asset, naturalOrder = true, projectId = pid)
            }
            _uiState.update { it.copy(previewedSvg = baked, previewedAssetName = displayName) }
        }
    }

    fun clearPreviewedAsset() {
        _uiState.update { it.copy(previewedSvg = null, previewedAssetName = null) }
    }

    fun clearToast() {
        _uiState.update { it.copy(statusToast = null) }
    }

    fun refreshExportPresets() {
        val compiled = _uiState.value.compiled
        viewModelScope.launch(Dispatchers.Default) {
            val presets = listOf(
                EncoderProfileSelector.probePreset(ExportResolution.HD_720, 30, ExportCodec.AVC, compiled.logicalWidth, compiled.logicalHeight),
                EncoderProfileSelector.probePreset(ExportResolution.FHD_1080, 30, ExportCodec.AVC, compiled.logicalWidth, compiled.logicalHeight),
                EncoderProfileSelector.probePreset(ExportResolution.FHD_1080, 60, ExportCodec.AVC, compiled.logicalWidth, compiled.logicalHeight),
                EncoderProfileSelector.probePreset(ExportResolution.UHD_4K, 30, ExportCodec.HEVC, compiled.logicalWidth, compiled.logicalHeight),
                EncoderProfileSelector.probePreset(ExportResolution.UHD_4K, 30, ExportCodec.AVC, compiled.logicalWidth, compiled.logicalHeight)
            )
            _uiState.update { it.copy(exportPresets = presets) }
        }
    }

    fun startExport(preset: ExportPresetConfig, includeVoiceover: Boolean) {
        val s = _uiState.value
        ExportForegroundService.startExport(
            context = app,
            request = ExportJobRequest(
                projectId = s.projectId,
                projectTitle = s.title,
                scriptSource = s.scriptField.text,
                preset = preset.copy(includeVoiceover = includeVoiceover)
            )
        )
    }

    fun cancelExport() {
        ExportStateBus.requestCancel()
    }

    fun resetExportStatus() {
        ExportStateBus.reset()
    }

    private suspend fun compileAndBake(source: String, immediate: Boolean = false) {
        val pid = _uiState.value.projectId
        val voiceCache = TtsVoiceCache(File(app.filesDir, "projects/$pid/voice_cache"))
        val compiled = withContext(compilerDispatcher) {
            DslCompiler.compile(source, _uiState.value.defaultCursor, voiceCache)
        }
        val svgs = withContext(assetIoDispatcher) {
            val map = mutableMapOf<String, BakedSvg>()
            for (op in compiled.ops) {
                val payload = op.payload
                if (payload is OpPayload.DrawSvg) {
                    val key = "${payload.asset}:${payload.naturalOrder}"
                    if (!map.containsKey(key)) {
                        map[key] = svgRepo.getOrBake(payload.asset, payload.naturalOrder, pid)
                    }
                }
            }
            map
        }
        _uiState.update { state ->
            val clampedPlayhead = state.playheadNs.coerceIn(0L, compiled.totalDurationNs)
            state.copy(
                compiled = compiled,
                bakedTimeline = BakedTimeline(compiled, svgs),
                diagnostics = compiled.diagnostics,
                playheadNs = if (immediate) 0L else clampedPlayhead
            )
        }
    }

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(400L)
            val s = _uiState.value
            if (s.projectId.isNotEmpty()) {
                val aspect = when {
                    s.compiled.logicalWidth == s.compiled.logicalHeight -> "1:1"
                    s.compiled.logicalHeight > s.compiled.logicalWidth -> "9:16"
                    else -> "16:9"
                }
                projectRepo.saveScript(
                    projectId = s.projectId,
                    title = s.title,
                    script = s.scriptField.text,
                    aspectRatio = aspect,
                    fps = s.compiled.fps,
                    defaultCursor = s.defaultCursor,
                    durationMs = s.compiled.totalDurationNs / 1_000_000L,
                    sceneCount = s.compiled.scenes.size
                )
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun onCleared() {
        saveJob?.cancel()
        super.onCleared()
    }
}
