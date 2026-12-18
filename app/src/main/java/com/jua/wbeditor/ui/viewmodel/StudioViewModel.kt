package com.jua.wbeditor.ui.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.os.SystemClock
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jua.wbeditor.ScribeForgeApp
import com.jua.wbeditor.audio.AudioMixBuilder
import com.jua.wbeditor.audio.LiveAudioPreviewPlayer
import com.jua.wbeditor.data.ProjectRepository
import com.jua.wbeditor.dsl.AssetRef
import com.jua.wbeditor.dsl.CompiledTimeline
import com.jua.wbeditor.dsl.CursorStyle
import com.jua.wbeditor.dsl.Diagnostic
import com.jua.wbeditor.dsl.DslCompiler
import com.jua.wbeditor.dsl.LlmPromptSpec
import com.jua.wbeditor.dsl.OpPayload
import com.jua.wbeditor.dsl.OverlapIssue
import com.jua.wbeditor.encoder.EncoderProfileSelector
import com.jua.wbeditor.encoder.ExportCodec
import com.jua.wbeditor.encoder.ExportForegroundService
import com.jua.wbeditor.encoder.ExportJobRequest
import com.jua.wbeditor.encoder.ExportPresetConfig
import com.jua.wbeditor.encoder.ExportResolution
import com.jua.wbeditor.encoder.ExportStateBus
import com.jua.wbeditor.encoder.ExportStatus
import com.jua.wbeditor.render.BakedTimeline
import com.jua.wbeditor.svg.BakedSvg
import com.jua.wbeditor.svg.BundledIconCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class StudioUiState(
    val projectId: String = "",
    val title: String = "Untitled",
    val scriptField: TextFieldValue = TextFieldValue(""),
    val compiled: CompiledTimeline = DslCompiler.compile(""),
    val bakedTimeline: BakedTimeline = BakedTimeline(compiled, emptyMap(), emptyMap()),
    val diagnostics: List<Diagnostic> = emptyList(),
    val isPlaying: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val loopActiveScene: Boolean = false,
    val audioMuted: Boolean = false,
    val selectedOpId: String? = null,
    val defaultCursor: CursorStyle = CursorStyle.MARKER,
    val importedSvgs: List<String> = emptyList(),
    val importedImages: List<String> = emptyList(),
    val importedAudio: List<String> = emptyList(),
    val librarySfx: List<String> = emptyList(),
    val libraryAudio: List<String> = emptyList(),
    val downloadsAudio: List<com.jua.wbeditor.audio.DownloadAudioEntry> = emptyList(),
    val hasAudioPermission: Boolean = false,
    val libraryItems: List<com.jua.wbeditor.svg.CustomLibraryItem> = emptyList(),
    val libraryLinked: Boolean = false,
    val libraryPublicPath: String = "Documents/ScribeForge/Library",
    val stageExpanded: Boolean = false,
    val showGridOverlay: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val statusToast: String? = null,
    val previewedSvg: BakedSvg? = null,
    val previewedAssetName: String? = null,
    val exportPresets: List<ExportPresetConfig> = emptyList(),
    val overlaps: List<OverlapIssue> = emptyList(),
    val editorJumpEvent: Pair<Int, Long>? = null
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ScribeForgeApp
    private val projectRepo = app.projectRepository
    private val svgRepo = app.svgRepo
    private val persistentLibrary = app.persistentLibrary

    private val compilerDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val assetIoDispatcher = Dispatchers.IO.limitedParallelism(2)

    private val liveAudioPlayer = LiveAudioPreviewPlayer()

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private val _playheadNs = MutableStateFlow(0L)
    val playheadNs: StateFlow<Long> = _playheadNs.asStateFlow()

    val exportStatus: StateFlow<ExportStatus> = combine(
        _uiState.map { it.projectId }.distinctUntilChanged(),
        ExportStateBus.state
    ) { pid, status ->
        when (status) {
            is ExportStatus.Running -> if (pid.isEmpty() || status.projectId == pid) status else ExportStatus.Idle
            is ExportStatus.Completed -> if (pid.isEmpty() || status.projectId == pid) status else ExportStatus.Idle
            is ExportStatus.Failed -> if (pid.isEmpty() || status.projectId == pid) status else ExportStatus.Idle
            ExportStatus.Idle -> ExportStatus.Idle
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ExportStatus.Idle)

    val mcpState = com.jua.wbeditor.mcp.McpStateBus.state

    private val scriptInputFlow = MutableStateFlow("")
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var lastUndoPushMs = 0L
    private var preDragScript: String? = null
    private var lastCompiledKey: String? = null
    private var lastAudioMixSig: String? = null
    private val decodedImageCache = mutableMapOf<String, Bitmap>()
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

        // Live real-time sync with MCP AI agents updating this project
        viewModelScope.launch {
            projectRepo.projectUpdates.collect { updatedId ->
                if (updatedId == loadedProjectId) {
                    val fresh = projectRepo.getProject(updatedId)
                    val cur = _uiState.value
                    if (fresh != null && (
                            fresh.scriptContent != cur.scriptField.text ||
                            fresh.title != cur.title ||
                            fresh.defaultCursor != cur.defaultCursor.dslName
                        )
                    ) {
                        val imgs = projectRepo.listProjectImages(updatedId)
                        val audio = projectRepo.listProjectAudio(updatedId)
                        val scriptChanged = fresh.scriptContent != cur.scriptField.text
                        _uiState.update {
                            it.copy(
                                title = fresh.title,
                                defaultCursor = CursorStyle.fromDsl(fresh.defaultCursor),
                                scriptField = if (scriptChanged) TextFieldValue(fresh.scriptContent) else it.scriptField,
                                importedImages = imgs,
                                importedAudio = audio
                            )
                        }
                        compileAndBake(fresh.scriptContent, immediate = false, force = true)
                    }
                }
            }
        }

        // Live real-time recompile when global override settings change
        viewModelScope.launch {
            app.overrideSettingsRepository.settingsScript.collectLatest {
                if (loadedProjectId != null) {
                    compileAndBake(_uiState.value.scriptField.text, immediate = false, force = true)
                }
            }
        }
    }

    fun currentActiveSceneIndex(): Int =
        _uiState.value.compiled.sceneAt(_playheadNs.value)?.index ?: 0

    fun loadProject(projectId: String) {
        if (loadedProjectId == projectId) return
        loadedProjectId = projectId
        viewModelScope.launch {
            val entity = projectRepo.getProject(projectId) ?: return@launch
            val cursor = CursorStyle.fromDsl(entity.defaultCursor)
            val svgs = withContext(assetIoDispatcher) { svgRepo.listProjectSvgs(projectId) }
            val imgs = (projectRepo.listProjectImages(projectId) + persistentLibrary.listLibraryImages()).distinct().sorted()
            val audio = (projectRepo.listProjectAudio(projectId) + persistentLibrary.listLibraryAudio()).distinct().sorted()
            val libSfx = persistentLibrary.listLibrarySfx()
            val libAudio = persistentLibrary.listLibraryAudio()
            val hasAudioPerm = com.jua.wbeditor.audio.DownloadsAudioScanner.hasAudioReadPermission(app)
            val dlAudio = withContext(assetIoDispatcher) {
                com.jua.wbeditor.audio.DownloadsAudioScanner.listDownloadsAudio(app, extensionFilter = "mp3")
            }
            val libItems = persistentLibrary.listCustomItems()
            undoStack.clear()
            redoStack.clear()
            lastUndoPushMs = 0L
            preDragScript = null
            lastCompiledKey = null
            lastAudioMixSig = null
            liveAudioPlayer.setPlaying(false, 0L)
            _playheadNs.value = 0L
            _uiState.update {
                it.copy(
                    projectId = entity.id,
                    title = entity.title,
                    scriptField = TextFieldValue(entity.scriptContent),
                    defaultCursor = cursor,
                    importedSvgs = svgs,
                    importedImages = imgs,
                    importedAudio = audio,
                    librarySfx = libSfx,
                    libraryAudio = libAudio,
                    downloadsAudio = dlAudio,
                    hasAudioPermission = hasAudioPerm,
                    libraryItems = libItems,
                    libraryLinked = persistentLibrary.linkedTreeUri() != null,
                    libraryPublicPath = persistentLibrary.publicRelativeRoot,
                    isPlaying = false,
                    selectedOpId = null,
                    canUndo = false,
                    canRedo = false
                )
            }
            scriptInputFlow.value = entity.scriptContent
            compileAndBake(entity.scriptContent, immediate = true, force = true)
            refreshExportPresets()
        }
    }

    fun onScriptChanged(newValue: TextFieldValue) {
        val oldText = _uiState.value.scriptField.text
        if (oldText != newValue.text) {
            val nowMs = SystemClock.uptimeMillis()
            val lenDelta = abs(newValue.text.length - oldText.length)
            val changedBoundaryChar = if (lenDelta == 1) {
                val cursor = newValue.selection.start.coerceIn(0, newValue.text.length)
                val ch = if (newValue.text.length > oldText.length && cursor > 0) newValue.text[cursor - 1] else null
                ch == '\n' || ch == ' '
            } else {
                false
            }
            val shouldPushUndo = undoStack.isEmpty() ||
                lenDelta > 1 ||
                changedBoundaryChar ||
                (nowMs - lastUndoPushMs >= 750L)
            if (shouldPushUndo) {
                if (undoStack.size >= 40) undoStack.removeFirst()
                undoStack.addLast(oldText)
                lastUndoPushMs = nowMs
            }
            redoStack.clear()
        }
        _uiState.update {
            it.copy(
                scriptField = newValue,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        scriptInputFlow.value = newValue.text
        scheduleSave()
    }

    fun undoScript() {
        val prev = undoStack.removeLastOrNull() ?: return
        val current = _uiState.value.scriptField.text
        if (redoStack.size >= 40) redoStack.removeFirst()
        redoStack.addLast(current)
        lastUndoPushMs = 0L
        _uiState.update {
            it.copy(
                scriptField = TextFieldValue(prev, selection = TextRange(prev.length)),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        scriptInputFlow.value = prev
        scheduleSave()
    }

    fun redoScript() {
        val next = redoStack.removeLastOrNull() ?: return
        val current = _uiState.value.scriptField.text
        if (undoStack.size >= 40) undoStack.removeFirst()
        undoStack.addLast(current)
        lastUndoPushMs = 0L
        _uiState.update {
            it.copy(
                scriptField = TextFieldValue(next, selection = TextRange(next.length)),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        scriptInputFlow.value = next
        scheduleSave()
    }

    fun updateTitle(newTitle: String) {
        val clean = newTitle.trim().ifEmpty { "Untitled" }
        _uiState.update { it.copy(title = clean, statusToast = "Renamed to \"$clean\"") }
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
        val canvasRegex = Regex("^\\s*@canvas\\b.*$")
        val lines = text.split('\n')
        var replaced = false
        val cleaned = buildList {
            for (line in lines) {
                if (canvasRegex.matches(line)) {
                    if (!replaced) {
                        add(target)
                        replaced = true
                    }
                    // Drop any duplicate @canvas directives so preset stays authoritative
                } else {
                    add(line)
                }
            }
        }
        val updated = if (replaced) {
            cleaned.joinToString("\n")
        } else {
            "$target\n$text"
        }
        replaceScriptText(updated)
        refreshExportPresets(width, height)
    }

    fun toggleStageExpanded() {
        _uiState.update { it.copy(stageExpanded = !it.stageExpanded) }
    }

    fun toggleGridOverlay() {
        _uiState.update { it.copy(showGridOverlay = !it.showGridOverlay) }
    }

    fun cyclePlaybackSpeed() {
        val nextSpeed = when (_uiState.value.playbackSpeed) {
            0.5f -> 1.0f
            1.0f -> 1.5f
            1.5f -> 2.0f
            else -> 0.5f
        }
        liveAudioPlayer.setSpeed(nextSpeed)
        _uiState.update { it.copy(playbackSpeed = nextSpeed) }
    }

    fun toggleLoopActiveScene() {
        _uiState.update { it.copy(loopActiveScene = !it.loopActiveScene) }
    }

    fun toggleAudioMuted() {
        val nextMuted = !_uiState.value.audioMuted
        liveAudioPlayer.setMuted(nextMuted)
        _uiState.update { it.copy(audioMuted = nextMuted) }
    }

    fun jumpToScene(sceneIndex: Int) {
        val scene = _uiState.value.compiled.scenes.getOrNull(sceneIndex) ?: return
        val targetNs = (scene.startNs + 50_000_000L).coerceAtMost(scene.endNs)
        seekToNs(targetNs)
    }

    fun jumpToOverlap(overlap: OverlapIssue) {
        val state = _uiState.value
        val matchingOp = state.compiled.ops.firstOrNull { it.opId == overlap.opId }
        val seekTarget = if (matchingOp != null) {
            val mid = matchingOp.startNs + ((matchingOp.endNs - matchingOp.startNs) / 2L).coerceAtMost(250_000_000L)
            mid.coerceIn(0L, state.compiled.totalDurationNs)
        } else {
            (overlap.startNs + 50_000_000L).coerceIn(0L, state.compiled.totalDurationNs)
        }
        seekToNs(seekTarget)
        val lineOffset = computeLineStartOffset(state.scriptField.text, overlap.line)
        _uiState.update {
            it.copy(
                selectedOpId = overlap.opId,
                scriptField = it.scriptField.copy(selection = TextRange(lineOffset)),
                editorJumpEvent = overlap.line to SystemClock.uptimeMillis()
            )
        }
    }

    fun togglePlayPause() {
        val state = _uiState.value
        val curPlayhead = _playheadNs.value
        if (state.isPlaying) {
            liveAudioPlayer.setPlaying(false, curPlayhead)
            _uiState.update { it.copy(isPlaying = false) }
        } else {
            val totalNs = state.compiled.totalDurationNs.coerceAtLeast(1_000_000L)
            val startPlayhead = if (curPlayhead >= totalNs - 30_000_000L) 0L else curPlayhead
            liveAudioPlayer.setSpeed(state.playbackSpeed)
            liveAudioPlayer.setMuted(state.audioMuted)
            liveAudioPlayer.setPlaying(true, startPlayhead)
            _playheadNs.value = startPlayhead
            _uiState.update { it.copy(isPlaying = true, selectedOpId = null) }
        }
    }

    fun advancePlayheadBy(dtNs: Long) {
        val state = _uiState.value
        if (!state.isPlaying) return
        val curPlayhead = _playheadNs.value
        val scaledDt = (dtNs.coerceIn(0L, 50_000_000L) * state.playbackSpeed).toLong()
        val next = curPlayhead + scaledDt

        if (state.loopActiveScene) {
            val activeScene = state.compiled.sceneAt(curPlayhead)
            if (activeScene != null && next >= activeScene.endNs) {
                liveAudioPlayer.seekTo(activeScene.startNs)
                _playheadNs.value = activeScene.startNs
                return
            }
        }

        val maxDur = state.compiled.totalDurationNs
        if (next >= maxDur) {
            liveAudioPlayer.setPlaying(false, maxDur)
            _playheadNs.value = maxDur
            _uiState.update { it.copy(isPlaying = false) }
        } else {
            liveAudioPlayer.syncPlayhead(next)
            _playheadNs.value = next
        }
    }

    fun seekToNs(timeNs: Long) {
        val maxDur = _uiState.value.compiled.totalDurationNs
        val clamped = timeNs.coerceIn(0L, maxDur)
        liveAudioPlayer.seekTo(clamped)
        _playheadNs.value = clamped
    }

    fun selectOpAt(logicalX: Float, logicalY: Float) {
        val state = _uiState.value
        val curPlayhead = _playheadNs.value
        val activeScene = state.compiled.sceneAt(curPlayhead) ?: return
        val candidates = state.compiled.opsForScene(activeScene.index)
            .filter {
                it.startNs <= curPlayhead &&
                    it.payload !is OpPayload.Camera &&
                    it.payload !is OpPayload.Erase &&
                    it.payload !is OpPayload.Animate
            }
            .reversed()

        val hit = candidates.firstOrNull { op ->
            val b = op.bounds
            abs(logicalX - b.cx) <= (b.width * 0.55f).coerceAtLeast(80f) &&
                abs(logicalY - b.cy) <= (b.height * 0.55f).coerceAtLeast(80f)
        }
        _uiState.update { it.copy(selectedOpId = hit?.opId) }
    }

    fun beginDragOp() {
        preDragScript = _uiState.value.scriptField.text
    }

    fun endDragOp() {
        val initial = preDragScript ?: return
        preDragScript = null
        val final = _uiState.value.scriptField.text
        if (initial != final) {
            if (undoStack.size >= 40) undoStack.removeFirst()
            undoStack.addLast(initial)
            redoStack.clear()
            lastUndoPushMs = 0L
            _uiState.update {
                it.copy(
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty()
                )
            }
        }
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

    fun scaleSelectedOp(delta: Float) {
        val state = _uiState.value
        val selId = state.selectedOpId ?: return
        val op = state.compiled.ops.firstOrNull { it.opId == selId } ?: return
        val patched = when (val p = op.payload) {
            is OpPayload.DrawSvg -> {
                val nextScale = (p.scale + delta).coerceIn(0.4f, 4.0f)
                DslCompiler.patchPropertyInScript(state.scriptField.text, op, "scale", String.format(Locale.US, "%.2f", nextScale))
            }
            is OpPayload.DrawImage -> {
                val nextScale = (p.scale + delta).coerceIn(0.4f, 4.0f)
                DslCompiler.patchPropertyInScript(state.scriptField.text, op, "scale", String.format(Locale.US, "%.2f", nextScale))
            }
            is OpPayload.Text -> {
                val nextSize = (p.fontSize + delta * 40f).roundToInt().coerceIn(24, 140)
                DslCompiler.patchPropertyInScript(state.scriptField.text, op, "size", nextSize.toString())
            }
            is OpPayload.Counter -> {
                val nextSize = (p.fontSize + delta * 45f).roundToInt().coerceIn(32, 180)
                DslCompiler.patchPropertyInScript(state.scriptField.text, op, "size", nextSize.toString())
            }
            is OpPayload.Formula -> {
                val nextSize = (p.fontSize + delta * 40f).roundToInt().coerceIn(24, 180)
                DslCompiler.patchPropertyInScript(state.scriptField.text, op, "size", nextSize.toString())
            }
            else -> return
        }
        replaceScriptText(patched, state.scriptField.selection.start)
    }

    fun setSelectedOpColor(hex: String) {
        val state = _uiState.value
        val selId = state.selectedOpId ?: return
        val op = state.compiled.ops.firstOrNull { it.opId == selId } ?: return
        val patched = DslCompiler.patchPropertyInScript(state.scriptField.text, op, "color", hex)
        replaceScriptText(patched, state.scriptField.selection.start)
    }

    fun adjustSelectedOpDuration(deltaSec: Float) {
        val state = _uiState.value
        val selId = state.selectedOpId ?: return
        val op = state.compiled.ops.firstOrNull { it.opId == selId } ?: return
        val curSec = (op.endNs - op.startNs) / 1_000_000_000f
        val nextSec = (curSec + deltaSec).coerceIn(0.2f, 15.0f)
        val patched = DslCompiler.patchDurationInScript(state.scriptField.text, op, nextSec)
        replaceScriptText(patched, state.scriptField.selection.start)
    }

    fun cycleSelectedOpHand() {
        val state = _uiState.value
        val selId = state.selectedOpId ?: return
        val op = state.compiled.ops.firstOrNull { it.opId == selId } ?: return
        val curHand = when (val p = op.payload) {
            is OpPayload.DrawSvg -> p.hand
            is OpPayload.DrawImage -> p.hand
            is OpPayload.Chart -> p.hand
            is OpPayload.Text -> p.hand
            is OpPayload.Callout -> p.hand
            is OpPayload.Connect -> p.hand
            is OpPayload.Card -> p.hand
            is OpPayload.Shape -> p.hand
            is OpPayload.Formula -> p.hand
            else -> CursorStyle.MARKER
        }
        val nextHand = when (curHand) {
            CursorStyle.MARKER -> CursorStyle.STYLUS
            CursorStyle.STYLUS -> CursorStyle.PENCIL
            CursorStyle.PENCIL -> CursorStyle.PEN
            CursorStyle.PEN -> CursorStyle.CHALK
            CursorStyle.CHALK -> CursorStyle.BRUSH
            CursorStyle.BRUSH -> CursorStyle.FINGER
            CursorStyle.FINGER -> CursorStyle.NONE
            CursorStyle.NONE -> CursorStyle.MARKER
        }
        val patched = DslCompiler.patchPropertyInScript(state.scriptField.text, op, "hand", nextHand.dslName)
        replaceScriptText(patched, state.scriptField.selection.start)
    }

    fun deleteSelectedOp() {
        val state = _uiState.value
        val selId = state.selectedOpId ?: return
        val op = state.compiled.ops.firstOrNull { it.opId == selId } ?: return
        val patched = DslCompiler.deleteStatementInScript(state.scriptField.text, op)
        _uiState.update { it.copy(selectedOpId = null) }
        replaceScriptText(patched, state.scriptField.selection.start)
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedOpId = null) }
    }

    fun applyMusicToActiveScene(musicFileName: String) {
        val state = _uiState.value
        val activeScene = state.compiled.sceneAt(_playheadNs.value)
        val lines = state.scriptField.text.split('\n').toMutableList()
        val sceneRegex = Regex("^\\s*@scene\\s+${Regex.escape(activeScene?.id ?: "")}\\b(.*)$")
        var matched = false
        for (i in lines.indices) {
            val m = sceneRegex.matchEntire(lines[i])
            if (m != null) {
                val clean = lines[i].replace(Regex("\\|\\s*music:\"[^\"]*\""), "").trimEnd()
                lines[i] = "$clean | music:\"$musicFileName\""
                matched = true
                break
            }
        }
        if (!matched) {
            val idx = lines.indexOfFirst { it.trimStart().startsWith("@scene") }
            if (idx >= 0) {
                val clean = lines[idx].replace(Regex("\\|\\s*music:\"[^\"]*\""), "").trimEnd()
                lines[idx] = "$clean | music:\"$musicFileName\""
                matched = true
            }
        }
        if (matched) {
            replaceScriptText(lines.joinToString("\n"))
            _uiState.update { it.copy(statusToast = "Added \"$musicFileName\" to scene") }
        }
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
            if (undoStack.size >= 40) undoStack.removeFirst()
            undoStack.addLast(oldText)
            redoStack.clear()
            lastUndoPushMs = 0L
        }
        _uiState.update {
            it.copy(
                scriptField = TextFieldValue(newText, selection = TextRange(cursorPos.coerceIn(0, newText.length))),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        scriptInputFlow.value = newText
        scheduleSave()
        viewModelScope.launch { compileAndBake(newText, force = true) }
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
                withContext(assetIoDispatcher) {
                    app.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { bytes ->
                        persistentLibrary.addSvg(savedName, bytes)
                    }
                }
                val list = withContext(assetIoDispatcher) { svgRepo.listProjectSvgs(pid) }
                val baked = withContext(assetIoDispatcher) {
                    svgRepo.getOrBake(AssetRef.SvgFile(savedName), naturalOrder = true, projectId = pid)
                }
                _uiState.update {
                    it.copy(
                        importedSvgs = list,
                        previewedSvg = baked,
                        previewedAssetName = savedName,
                        statusToast = "Saved $savedName to project & public library"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(statusToast = err.message ?: "SVG import failed") }
            }
        }
    }

    fun importImageUri(uri: Uri) {
        val pid = _uiState.value.projectId
        if (pid.isEmpty()) return
        viewModelScope.launch {
            val fileName = resolveDisplayName(uri) ?: "photo_${System.currentTimeMillis() % 10000}.png"
            val result = projectRepo.importImageFromUri(pid, uri, fileName)
            result.onSuccess { savedName ->
                withContext(assetIoDispatcher) {
                    app.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { bytes ->
                        persistentLibrary.addImage(savedName, bytes)
                    }
                }
                val list = (projectRepo.listProjectImages(pid) + persistentLibrary.listLibraryImages()).distinct().sorted()
                _uiState.update {
                    it.copy(
                        importedImages = list,
                        statusToast = "Saved $savedName to project & public library"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(statusToast = err.message ?: "Photo import failed") }
            }
        }
    }

    fun importAudioUri(uri: Uri, asSfx: Boolean = false) {
        val pid = _uiState.value.projectId
        if (pid.isEmpty()) return
        viewModelScope.launch {
            val fileName = resolveDisplayName(uri) ?: "track_${System.currentTimeMillis() % 10000}.mp3"
            val bytesResult = withContext(assetIoDispatcher) {
                runCatching {
                    app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Could not read audio file")
                }
            }
            bytesResult.onSuccess { bytes ->
                if (asSfx) {
                    val savedSfx = withContext(assetIoDispatcher) { persistentLibrary.addSfx(fileName, bytes) }
                    savedSfx.onSuccess { savedName ->
                        _uiState.update {
                            it.copy(
                                librarySfx = persistentLibrary.listLibrarySfx(),
                                statusToast = "Saved SFX \"$savedName\" to Library/SFX/"
                            )
                        }
                    }.onFailure { err ->
                        _uiState.update { it.copy(statusToast = err.message ?: "SFX import failed") }
                    }
                } else {
                    val result = projectRepo.importAudioBytes(pid, bytes, fileName)
                    result.onSuccess { savedName ->
                        withContext(assetIoDispatcher) { persistentLibrary.addAudio(savedName, bytes) }
                        val list = (projectRepo.listProjectAudio(pid) + persistentLibrary.listLibraryAudio()).distinct().sorted()
                        _uiState.update {
                            it.copy(
                                importedAudio = list,
                                libraryAudio = persistentLibrary.listLibraryAudio(),
                                statusToast = "Imported music $savedName (saved to Library/Audio/)"
                            )
                        }
                    }.onFailure { err ->
                        _uiState.update { it.copy(statusToast = err.message ?: "Audio import failed") }
                    }
                }
            }.onFailure { err ->
                _uiState.update { it.copy(statusToast = err.message ?: "Audio import failed") }
            }
        }
    }

    fun refreshDownloadsAudio() {
        viewModelScope.launch {
            val hasPerm = com.jua.wbeditor.audio.DownloadsAudioScanner.hasAudioReadPermission(app)
            val entries = withContext(assetIoDispatcher) {
                com.jua.wbeditor.audio.DownloadsAudioScanner.listDownloadsAudio(app, extensionFilter = "mp3")
            }
            _uiState.update {
                it.copy(
                    hasAudioPermission = hasPerm,
                    downloadsAudio = entries,
                    statusToast = if (hasPerm) "Found ${entries.size} MP3 file(s) in Downloads" else null
                )
            }
        }
    }

    fun importDownloadAudio(entry: com.jua.wbeditor.audio.DownloadAudioEntry, asSfx: Boolean) {
        val pid = _uiState.value.projectId
        if (pid.isEmpty()) return
        viewModelScope.launch {
            val readRes = withContext(assetIoDispatcher) {
                com.jua.wbeditor.audio.DownloadsAudioScanner.readAudioBytes(app, entry.path.ifBlank { entry.uri })
            }
            readRes.onSuccess { (origName, bytes) ->
                if (asSfx) {
                    val savedSfx = withContext(assetIoDispatcher) { persistentLibrary.addSfx(origName, bytes) }
                    savedSfx.onSuccess { savedName ->
                        applySfxToScript(savedName)
                        _uiState.update {
                            it.copy(
                                librarySfx = persistentLibrary.listLibrarySfx(),
                                statusToast = "Saved SFX \"$savedName\" to Library/SFX/ & inserted"
                            )
                        }
                    }.onFailure { err ->
                        _uiState.update { it.copy(statusToast = err.message ?: "SFX save failed") }
                    }
                } else {
                    val projRes = projectRepo.importAudioBytes(pid, bytes, origName)
                    projRes.onSuccess { savedName ->
                        withContext(assetIoDispatcher) { persistentLibrary.addAudio(savedName, bytes) }
                        applyMusicToActiveScene(savedName)
                        val list = (projectRepo.listProjectAudio(pid) + persistentLibrary.listLibraryAudio()).distinct().sorted()
                        _uiState.update {
                            it.copy(
                                importedAudio = list,
                                libraryAudio = persistentLibrary.listLibraryAudio(),
                                statusToast = "Added \"$savedName\" from Downloads to scene & Library/Audio/"
                            )
                        }
                    }.onFailure { err ->
                        _uiState.update { it.copy(statusToast = err.message ?: "Music import failed") }
                    }
                }
            }.onFailure { err ->
                _uiState.update { it.copy(statusToast = err.message ?: "Could not read ${entry.name}") }
            }
        }
    }

    fun applySfxToScript(sfxRef: String) {
        insertDslSnippet("sfx \"$sfxRef\"")
        _uiState.update { it.copy(statusToast = "Inserted sfx \"$sfxRef\"") }
    }

    fun linkExternalLibraryFolder(treeUri: Uri) {
        viewModelScope.launch {
            val summary = withContext(assetIoDispatcher) { persistentLibrary.linkTreeUri(treeUri) }
            refreshLibraryUiState(
                "Linked external folder (${summary.iconsCount} icons, ${summary.svgsCount} SVGs, ${summary.itemsCount} items; restored ${summary.restoredFromExternal})"
            )
        }
    }

    fun syncExternalLibrary() {
        viewModelScope.launch {
            val summary = withContext(assetIoDispatcher) { persistentLibrary.syncFromExternal() }
            refreshLibraryUiState(
                "Synced library (${summary.iconsCount} custom icons, ${summary.svgsCount} SVGs, ${summary.itemsCount} items)"
            )
        }
    }

    fun removeLibraryItem(kind: com.jua.wbeditor.svg.LibraryItemKind, name: String) {
        viewModelScope.launch {
            withContext(assetIoDispatcher) { persistentLibrary.removeItem(kind, name) }
            refreshLibraryUiState("Removed $name from persistent library")
        }
    }

    fun insertLibraryDslItem(item: com.jua.wbeditor.svg.CustomLibraryItem) {
        insertDslSnippet(item.dsl)
        _uiState.update { it.copy(statusToast = "Inserted item '${item.name}'") }
    }

    private suspend fun refreshLibraryUiState(toast: String) {
        val pid = _uiState.value.projectId
        val svgs = withContext(assetIoDispatcher) {
            if (pid.isNotBlank()) svgRepo.listProjectSvgs(pid) else persistentLibrary.listLibrarySvgs()
        }
        val imgs = withContext(assetIoDispatcher) {
            val proj = if (pid.isNotBlank()) projectRepo.listProjectImages(pid) else emptyList()
            (proj + persistentLibrary.listLibraryImages()).distinct().sorted()
        }
        val audio = withContext(assetIoDispatcher) {
            val proj = if (pid.isNotBlank()) projectRepo.listProjectAudio(pid) else emptyList()
            (proj + persistentLibrary.listLibraryAudio()).distinct().sorted()
        }
        _uiState.update {
            it.copy(
                importedSvgs = svgs,
                importedImages = imgs,
                importedAudio = audio,
                librarySfx = persistentLibrary.listLibrarySfx(),
                libraryAudio = persistentLibrary.listLibraryAudio(),
                libraryItems = persistentLibrary.listCustomItems(),
                libraryLinked = persistentLibrary.linkedTreeUri() != null,
                statusToast = toast
            )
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

    fun refreshExportPresets(widthOverride: Int? = null, heightOverride: Int? = null) {
        val compiled = _uiState.value.compiled
        val targetW = widthOverride ?: compiled.logicalWidth
        val targetH = heightOverride ?: compiled.logicalHeight
        viewModelScope.launch(Dispatchers.Default) {
            val presets = runCatching {
                listOf(
                    EncoderProfileSelector.probePreset(ExportResolution.HD_720, 30, ExportCodec.AVC, targetW, targetH),
                    EncoderProfileSelector.probePreset(ExportResolution.FHD_1080, 30, ExportCodec.AVC, targetW, targetH),
                    EncoderProfileSelector.probePreset(ExportResolution.FHD_1080, 60, ExportCodec.AVC, targetW, targetH),
                    EncoderProfileSelector.probePreset(ExportResolution.UHD_4K, 30, ExportCodec.HEVC, targetW, targetH),
                    EncoderProfileSelector.probePreset(ExportResolution.UHD_4K, 30, ExportCodec.AVC, targetW, targetH)
                )
            }.getOrElse {
                val (w720, h720) = EncoderProfileSelector.resolveDimensions(ExportResolution.HD_720, targetW, targetH)
                val (w1080, h1080) = EncoderProfileSelector.resolveDimensions(ExportResolution.FHD_1080, targetW, targetH)
                listOf(
                    ExportPresetConfig(
                        resolution = ExportResolution.HD_720,
                        fps = 30,
                        codec = ExportCodec.AVC,
                        targetWidth = (w720 / 16) * 16,
                        targetHeight = (h720 / 16) * 16,
                        codecName = null,
                        bitrateBps = 6_000_000,
                        alignedAdjusted = false,
                        supported = true,
                        supportNote = "System default H.264 encoder"
                    ),
                    ExportPresetConfig(
                        resolution = ExportResolution.FHD_1080,
                        fps = 30,
                        codec = ExportCodec.AVC,
                        targetWidth = (w1080 / 16) * 16,
                        targetHeight = (h1080 / 16) * 16,
                        codecName = null,
                        bitrateBps = 12_000_000,
                        alignedAdjusted = false,
                        supported = true,
                        supportNote = "System default H.264 encoder"
                    )
                )
            }
            _uiState.update { it.copy(exportPresets = presets) }
        }
    }

    fun startExport(
        preset: ExportPresetConfig,
        includeAudio: Boolean,
        customBitrateMbps: Int,
        currentSceneOnly: Boolean
    ) {
        val s = _uiState.value
        val curPlayhead = _playheadNs.value
        val sceneIdx = if (currentSceneOnly && s.compiled.scenes.size > 1) {
            s.compiled.sceneAt(curPlayhead)?.index ?: 0
        } else {
            null
        }
        liveAudioPlayer.setPlaying(false, curPlayhead)
        _uiState.update { it.copy(isPlaying = false) }

        ExportForegroundService.startExport(
            context = app,
            request = ExportJobRequest(
                projectId = s.projectId,
                projectTitle = s.title,
                scriptSource = s.scriptField.text,
                preset = preset.copy(
                    includeAudio = includeAudio,
                    bitrateBps = (customBitrateMbps * 1_000_000).coerceIn(2_000_000, 60_000_000),
                    sceneIndexOnly = sceneIdx
                ),
                defaultCursor = s.defaultCursor.dslName,
                defaultOverrideSource = app.overrideSettingsRepository.currentScript()
            )
        )
    }

    val overrideSettingsScript: StateFlow<String> = app.overrideSettingsRepository.settingsScript
    val overrideSettingsParsed = app.overrideSettingsRepository.parsedResult

    fun saveOverrideSettings(script: String) {
        app.overrideSettingsRepository.saveScript(script)
        _uiState.update { it.copy(statusToast = "Override rules saved") }
    }

    fun resetOverrideSettings(): String {
        val def = app.overrideSettingsRepository.resetToDefault()
        _uiState.update { it.copy(statusToast = "Override rules reset to default") }
        return def
    }

    fun cancelExport() {
        ExportStateBus.requestCancel()
    }

    fun resetExportStatus() {
        ExportStateBus.reset()
    }

    private suspend fun compileAndBake(
        source: String,
        immediate: Boolean = false,
        force: Boolean = false
    ) {
        val pid = _uiState.value.projectId
        val cursor = _uiState.value.defaultCursor
        val defaultOverride = app.overrideSettingsRepository.currentScript()
        val compileKey = "$pid|${cursor.dslName}|$defaultOverride|$source"
        if (!force && compileKey == lastCompiledKey) return
        lastCompiledKey = compileKey

        val compiled = withContext(compilerDispatcher) {
            DslCompiler.compile(
                source = source,
                defaultCursorOverride = cursor,
                defaultOverrideSource = defaultOverride
            )
        }
        val (svgs, images) = withContext(assetIoDispatcher) {
            val svgMap = mutableMapOf<String, BakedSvg>()
            val imgMap = mutableMapOf<String, Bitmap>()
            for (op in compiled.ops) {
                when (val payload = op.payload) {
                    is OpPayload.DrawSvg -> {
                        val key = "${payload.asset}:${payload.naturalOrder}"
                        if (!svgMap.containsKey(key)) {
                            svgMap[key] = svgRepo.getOrBake(payload.asset, payload.naturalOrder, pid)
                        }
                    }
                    is OpPayload.DrawImage -> {
                        if (!imgMap.containsKey(payload.path)) {
                            val cached = decodedImageCache[payload.path]
                            if (cached != null && !cached.isRecycled) {
                                imgMap[payload.path] = cached
                            } else {
                                val resolvedFile = svgRepo.resolveImageFile(pid, payload.path)
                                resolvedFile?.let { decodeSampledBitmap(it, 1440) }?.let { bmp ->
                                    decodedImageCache[payload.path] = bmp
                                    imgMap[payload.path] = bmp
                                }
                            }
                        }
                    }
                    else -> Unit
                }
            }
            svgMap to imgMap
        }

        val audioSig = buildString {
            append(pid).append('|').append(compiled.totalDurationNs).append('|')
            compiled.scenes.forEach { append(it.musicPath).append('@').append(it.startNs).append('-').append(it.endNs).append(';') }
            compiled.sfxEvents.forEach { append(it.kind.name).append('@').append(it.timeNs).append(':').append(it.gain).append(';') }
        }
        if (force || audioSig != lastAudioMixSig) {
            val audioClips = withContext(assetIoDispatcher) {
                AudioMixBuilder.buildClips(app, pid, compiled, includeAudio = true)
            }
            lastAudioMixSig = audioSig
            liveAudioPlayer.setTimelineMix(audioClips, compiled.totalDurationNs)
        }

        val clampedPlayhead = if (immediate) 0L else _playheadNs.value.coerceIn(0L, compiled.totalDurationNs)
        _playheadNs.value = clampedPlayhead

        _uiState.update { state ->
            state.copy(
                compiled = compiled,
                bakedTimeline = BakedTimeline(compiled, svgs, images),
                diagnostics = compiled.diagnostics,
                overlaps = compiled.overlaps
            )
        }
    }

    private fun computeLineStartOffset(text: String, oneBasedLine: Int): Int {
        if (oneBasedLine <= 1) return 0
        var cur = 1
        for (i in text.indices) {
            if (text[i] == '\n') {
                cur++
                if (cur == oneBasedLine) return (i + 1).coerceAtMost(text.length)
            }
        }
        return text.length
    }

    private fun decodeSampledBitmap(file: File, maxDim: Int): Bitmap? {
        if (!file.exists() || !file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(400L)
            val s = _uiState.value
            if (s.projectId.isNotEmpty()) {
                val aspect = ProjectRepository.computeAspectRatioLabel(
                    s.compiled.logicalWidth,
                    s.compiled.logicalHeight
                )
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
        liveAudioPlayer.release()
        decodedImageCache.values.forEach { if (!it.isRecycled) it.recycle() }
        decodedImageCache.clear()
        super.onCleared()
    }
}
