package com.jua.wbeditor.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jua.wbeditor.R
import com.jua.wbeditor.dsl.AssetRef
import com.jua.wbeditor.ui.components.AssetManagerSheet
import com.jua.wbeditor.ui.components.CommandBuilderSheet
import com.jua.wbeditor.ui.components.CommandInsertKind
import com.jua.wbeditor.ui.components.DslCodeEditor
import com.jua.wbeditor.ui.components.ExportSheet
import com.jua.wbeditor.ui.components.LlmWorkflowSheet
import com.jua.wbeditor.ui.components.McpServerSheet
import com.jua.wbeditor.ui.components.OverrideSettingsSheet
import com.jua.wbeditor.ui.components.PreviewStage
import com.jua.wbeditor.ui.components.StageInspectorBar
import com.jua.wbeditor.ui.viewmodel.StudioViewModel
import kotlinx.coroutines.isActive

@Composable
fun StudioScreen(
    projectId: String,
    viewModel: StudioViewModel,
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val exportStatus by viewModel.exportStatus.collectAsStateWithLifecycle()
    val mcpState by viewModel.mcpState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showMcpSheet by remember { mutableStateOf(false) }
    var showLlmSheet by remember { mutableStateOf(false) }
    var showAssetSheet by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showOverrideSettingsSheet by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameBuffer by remember { mutableStateOf("") }
    var activeCommandBuilder by remember { mutableStateOf<CommandInsertKind?>(null) }
    var hidePreviewWhileTyping by remember { mutableStateOf(false) }
    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    LaunchedEffect(projectId) {
        viewModel.loadProject(projectId)
    }

    LaunchedEffect(state.isPlaying) {
        if (!state.isPlaying) return@LaunchedEffect
        var lastFrameNs = 0L
        while (isActive) {
            withFrameNanos { frameNs ->
                if (lastFrameNs != 0L) {
                    viewModel.advancePlayheadBy(frameNs - lastFrameNs)
                }
                lastFrameNs = frameNs
            }
        }
    }

    LaunchedEffect(state.statusToast) {
        val msg = state.statusToast
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearToast()
        }
    }

    val svgPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importSvgUri(uri)
    }

    // Zero-permission Android Photo Picker per Google Play policy
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.importImageUri(uri)
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importAudioUri(uri, asSfx = false)
    }

    val sfxPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importAudioUri(uri, asSfx = true)
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.refreshDownloadsAudio()
    }

    val externalFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) viewModel.linkExternalLibraryFolder(uri)
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.refreshExportPresets()
        showExportSheet = true
    }

    val selectedOp = remember(state.selectedOpId, state.compiled) {
        state.selectedOpId?.let { id -> state.compiled.ops.firstOrNull { it.opId == id } }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing.exclude(WindowInsets.ime),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
        ) {
            // Compact Studio Top Bar
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().height(if (isImeVisible) 44.dp else 52.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.size(if (isImeVisible) 40.dp else 48.dp).testTag("back_to_projects_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to projects")
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                renameBuffer = state.title
                                showRenameDialog = true
                            }
                            .testTag("studio_title_button")
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = state.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (!isImeVisible) {
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Filled.Edit,
                                    contentDescription = "Rename project",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                        if (!isImeVisible) {
                            Text(
                                text = "${state.compiled.logicalWidth}×${state.compiled.logicalHeight} · ${state.compiled.fps}fps · ${state.defaultCursor.displayName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }

                    if (!isImeVisible) {
                        IconButton(
                            onClick = {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "${state.title}.sf")
                                    putExtra(Intent.EXTRA_TEXT, state.scriptField.text)
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(share, "Share .sf Script"))
                                }
                            },
                            modifier = Modifier.width(40.dp).height(48.dp).testTag("share_script_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Share,
                                contentDescription = "Share script source",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = { showMcpSheet = true },
                        modifier = Modifier.width(42.dp).height(48.dp).testTag("open_mcp_sheet_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Hub,
                                contentDescription = "MCP Agent Server & Cloudflare Tunnel",
                                tint = if (mcpState.serverRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (mcpState.serverRunning) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .align(Alignment.TopEnd)
                                        .clip(CircleShape)
                                        .background(if (mcpState.tunnelActive) Color(0xFF10B981) else Color(0xFFF59E0B))
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = { showLlmSheet = true },
                        modifier = Modifier.width(42.dp).height(48.dp).testTag("llm_prompt_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = "LLM prompt and paste",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    IconButton(
                        onClick = { showOverrideSettingsSheet = true },
                        modifier = Modifier.width(42.dp).height(48.dp).testTag("open_override_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Tune,
                            contentDescription = stringResource(R.string.override_settings_button_cd),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(
                        onClick = { showAssetSheet = true },
                        modifier = Modifier.width(42.dp).height(48.dp).testTag("asset_manager_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PhotoLibrary,
                            contentDescription = "Icons, Photos, and Music assets",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(Modifier.width(4.dp))

                    Button(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                            ) {
                                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                viewModel.refreshExportPresets()
                                showExportSheet = true
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = MaterialTheme.shapes.small,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.height(34.dp).padding(end = 6.dp).testTag("open_export_button")
                    ) {
                        Icon(Icons.Filled.MovieCreation, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.action_export), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Adaptive Layout: Side-by-Side on wide tablets/foldables, Stacked Split-Screen on phones
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val isWide = maxWidth >= 760.dp

                if (isWide) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.weight(1.05f).fillMaxHeight()) {
                            PreviewStage(
                                bakedTimeline = state.bakedTimeline,
                                playheadNsFlow = viewModel.playheadNs,
                                isPlaying = state.isPlaying,
                                selectedOpId = state.selectedOpId,
                                stageExpanded = state.stageExpanded,
                                showGridOverlay = state.showGridOverlay,
                                onTogglePlay = viewModel::togglePlayPause,
                                onSeekNs = viewModel::seekToNs,
                                onSelectAt = viewModel::selectOpAt,
                                onDragSelectedTo = viewModel::dragSelectedOpTo,
                                onBeginDrag = viewModel::beginDragOp,
                                onEndDrag = viewModel::endDragOp,
                                onToggleExpanded = viewModel::toggleStageExpanded,
                                onToggleGrid = viewModel::toggleGridOverlay,
                                playbackSpeed = state.playbackSpeed,
                                loopScene = state.loopActiveScene,
                                audioMuted = state.audioMuted,
                                onCycleSpeed = viewModel::cyclePlaybackSpeed,
                                onToggleLoopScene = viewModel::toggleLoopActiveScene,
                                onToggleMute = viewModel::toggleAudioMuted,
                                onJumpToScene = viewModel::jumpToScene,
                                modifier = Modifier.weight(1f)
                            )
                            if (selectedOp != null && !isImeVisible) {
                                StageInspectorBar(
                                    selectedOp = selectedOp,
                                    onDeselect = viewModel::clearSelection,
                                    onScaleDelta = viewModel::scaleSelectedOp,
                                    onSetColor = viewModel::setSelectedOpColor,
                                    onDurationDeltaSec = viewModel::adjustSelectedOpDuration,
                                    onCycleHand = viewModel::cycleSelectedOpHand,
                                    onDeleteOp = viewModel::deleteSelectedOp
                                )
                            }
                        }
                        DslCodeEditor(
                            scriptField = state.scriptField,
                            diagnostics = state.diagnostics,
                            overlaps = state.overlaps,
                            canUndo = state.canUndo,
                            canRedo = state.canRedo,
                            onScriptChange = viewModel::onScriptChanged,
                            onUndo = viewModel::undoScript,
                            onRedo = viewModel::redoScript,
                            onCommandBarClick = { kind ->
                                if (kind == CommandInsertKind.ICON_SVG) showAssetSheet = true
                                else activeCommandBuilder = kind
                            },
                            onOverlapClick = viewModel::jumpToOverlap,
                            jumpToLineEvent = state.editorJumpEvent,
                            isImeVisible = isImeVisible,
                            modifier = Modifier.weight(0.95f).fillMaxHeight()
                        )
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        val showPreview = !(isImeVisible && hidePreviewWhileTyping)
                        if (showPreview) {
                            val stageWeight = when {
                                isImeVisible && !state.stageExpanded -> 0.24f
                                state.stageExpanded -> 0.72f
                                else -> 0.42f
                            }
                            PreviewStage(
                                bakedTimeline = state.bakedTimeline,
                                playheadNsFlow = viewModel.playheadNs,
                                isPlaying = state.isPlaying,
                                selectedOpId = state.selectedOpId,
                                stageExpanded = state.stageExpanded,
                                showGridOverlay = state.showGridOverlay,
                                onTogglePlay = viewModel::togglePlayPause,
                                onSeekNs = viewModel::seekToNs,
                                onSelectAt = viewModel::selectOpAt,
                                onDragSelectedTo = viewModel::dragSelectedOpTo,
                                onBeginDrag = viewModel::beginDragOp,
                                onEndDrag = viewModel::endDragOp,
                                onToggleExpanded = viewModel::toggleStageExpanded,
                                onToggleGrid = viewModel::toggleGridOverlay,
                                compactMode = isImeVisible && !state.stageExpanded,
                                playbackSpeed = state.playbackSpeed,
                                loopScene = state.loopActiveScene,
                                audioMuted = state.audioMuted,
                                onCycleSpeed = viewModel::cyclePlaybackSpeed,
                                onToggleLoopScene = viewModel::toggleLoopActiveScene,
                                onToggleMute = viewModel::toggleAudioMuted,
                                onJumpToScene = viewModel::jumpToScene,
                                modifier = Modifier.weight(stageWeight)
                            )
                            if (selectedOp != null && !isImeVisible) {
                                StageInspectorBar(
                                    selectedOp = selectedOp,
                                    onDeselect = viewModel::clearSelection,
                                    onScaleDelta = viewModel::scaleSelectedOp,
                                    onSetColor = viewModel::setSelectedOpColor,
                                    onDurationDeltaSec = viewModel::adjustSelectedOpDuration,
                                    onCycleHand = viewModel::cycleSelectedOpHand,
                                    onDeleteOp = viewModel::deleteSelectedOp
                                )
                            } else {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                            DslCodeEditor(
                                scriptField = state.scriptField,
                                diagnostics = state.diagnostics,
                                overlaps = state.overlaps,
                                canUndo = state.canUndo,
                                canRedo = state.canRedo,
                                onScriptChange = viewModel::onScriptChanged,
                                onUndo = viewModel::undoScript,
                                onRedo = viewModel::redoScript,
                                onCommandBarClick = { kind ->
                                    if (kind == CommandInsertKind.ICON_SVG) showAssetSheet = true
                                    else activeCommandBuilder = kind
                                },
                                onOverlapClick = viewModel::jumpToOverlap,
                                jumpToLineEvent = state.editorJumpEvent,
                                isImeVisible = isImeVisible,
                                previewCollapsed = false,
                                onTogglePreviewCollapsed = { hidePreviewWhileTyping = true },
                                modifier = Modifier.weight(1f - stageWeight)
                            )
                        } else {
                            DslCodeEditor(
                                scriptField = state.scriptField,
                                diagnostics = state.diagnostics,
                                overlaps = state.overlaps,
                                canUndo = state.canUndo,
                                canRedo = state.canRedo,
                                onScriptChange = viewModel::onScriptChanged,
                                onUndo = viewModel::undoScript,
                                onRedo = viewModel::redoScript,
                                onCommandBarClick = { kind ->
                                    if (kind == CommandInsertKind.ICON_SVG) showAssetSheet = true
                                    else activeCommandBuilder = kind
                                },
                                onOverlapClick = viewModel::jumpToOverlap,
                                jumpToLineEvent = state.editorJumpEvent,
                                isImeVisible = isImeVisible,
                                previewCollapsed = true,
                                onTogglePreviewCollapsed = { hidePreviewWhileTyping = false },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text(stringResource(R.string.rename_project_title)) },
            text = {
                OutlinedTextField(
                    value = renameBuffer,
                    onValueChange = { renameBuffer = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.project_name_label)) },
                    modifier = Modifier.fillMaxWidth().testTag("studio_rename_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateTitle(renameBuffer)
                        showRenameDialog = false
                    },
                    modifier = Modifier.testTag("studio_rename_confirm")
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    if (showLlmSheet) {
        LlmWorkflowSheet(
            compactSpec = viewModel.buildCompactLlmPrompt(),
            onDismiss = { showLlmSheet = false },
            onPasteReplace = { viewModel.replaceScriptText(it) },
            onPasteAppend = { viewModel.insertDslSnippet(it, asTopLevelScene = true) }
        )
    }

    if (showAssetSheet) {
        AssetManagerSheet(
            importedSvgs = state.importedSvgs,
            importedImages = state.importedImages,
            importedAudio = state.importedAudio,
            librarySfx = state.librarySfx,
            libraryAudio = state.libraryAudio,
            downloadsAudio = state.downloadsAudio,
            hasAudioPermission = state.hasAudioPermission,
            libraryItems = state.libraryItems,
            libraryLinked = state.libraryLinked,
            libraryPublicPath = state.libraryPublicPath,
            previewedSvg = state.previewedSvg,
            previewedName = state.previewedAssetName,
            onPreviewAsset = viewModel::previewAsset,
            onClearPreview = viewModel::clearPreviewedAsset,
            onPickCustomSvg = { svgPickerLauncher.launch(arrayOf("image/svg+xml", "text/xml", "*/*")) },
            onPickPhoto = {
                photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onPickAudio = { audioPickerLauncher.launch(arrayOf("audio/*")) },
            onPickSfx = { sfxPickerLauncher.launch(arrayOf("audio/*")) },
            onRequestAudioPermission = {
                audioPermissionLauncher.launch(com.jua.wbeditor.audio.DownloadsAudioScanner.requiredAudioPermission())
            },
            onRefreshDownloadsAudio = viewModel::refreshDownloadsAudio,
            onImportDownloadAudio = viewModel::importDownloadAudio,
            onApplySfxToScript = viewModel::applySfxToScript,
            onLinkExternalFolder = { externalFolderLauncher.launch(null) },
            onSyncExternalLibrary = viewModel::syncExternalLibrary,
            onInsertLibraryItem = viewModel::insertLibraryDslItem,
            onRemoveLibraryItem = viewModel::removeLibraryItem,
            onInsertAsset = { ref, fillMode ->
                val cx = state.compiled.logicalWidth / 2
                val cy = state.compiled.logicalHeight / 2
                when (ref) {
                    is AssetRef.Icon -> {
                        val outlineSuffix = if (fillMode != com.jua.wbeditor.dsl.SvgFillMode.AUTO) " outline:${fillMode.dslName}" else ""
                        viewModel.insertDslSnippet("draw icon:${ref.name} at ($cx, $cy) scale:1.3 in 1.2s$outlineSuffix")
                    }
                    is AssetRef.SvgFile -> {
                        val outlineSuffix = if (fillMode != com.jua.wbeditor.dsl.SvgFillMode.AUTO) " outline:${fillMode.dslName}" else ""
                        viewModel.insertDslSnippet("draw svg:\"${ref.path}\" at ($cx, $cy) scale:1.3 in 1.2s$outlineSuffix")
                    }
                    is AssetRef.Shape -> {
                        viewModel.insertDslSnippet("draw shape:${ref.name} at ($cx, $cy) scale:1.3 in 1.0s")
                    }
                    is AssetRef.Image -> {
                        viewModel.insertDslSnippet("draw img:\"${ref.path}\" at ($cx, $cy) scale:1.0 in 1.0s")
                    }
                }
            },
            onApplyMusicToScene = viewModel::applyMusicToActiveScene,
            onDismiss = { showAssetSheet = false }
        )
    }

    activeCommandBuilder?.let { kind ->
        CommandBuilderSheet(
            kind = kind,
            logicalWidth = state.compiled.logicalWidth,
            logicalHeight = state.compiled.logicalHeight,
            onInsert = { snippet, topLevel -> viewModel.insertDslSnippet(snippet, topLevel) },
            onDismiss = { activeCommandBuilder = null }
        )
    }

    if (showExportSheet) {
        ExportSheet(
            presets = state.exportPresets,
            compiled = state.compiled,
            defaultCursor = state.defaultCursor,
            activeSceneIndex = viewModel.currentActiveSceneIndex(),
            exportStatus = exportStatus,
            onCursorChange = viewModel::setDefaultCursor,
            onCanvasSizeChange = { w, h ->
                viewModel.setCanvasPreset(w, h)
            },
            onRefreshPresets = viewModel::refreshExportPresets,
            onStartExport = viewModel::startExport,
            onCancelExport = viewModel::cancelExport,
            onResetExport = viewModel::resetExportStatus,
            onDismiss = { showExportSheet = false }
        )
    }

    if (showMcpSheet) {
        McpServerSheet(
            activeProjectId = state.projectId,
            activeScriptSource = state.scriptField.text,
            onDismiss = { showMcpSheet = false }
        )
    }

    if (showOverrideSettingsSheet) {
        val overrideScript by viewModel.overrideSettingsScript.collectAsStateWithLifecycle()
        OverrideSettingsSheet(
            initialScript = overrideScript,
            onSave = { updated -> viewModel.saveOverrideSettings(updated) },
            onReset = { viewModel.resetOverrideSettings() },
            onDismiss = { showOverrideSettingsSheet = false }
        )
    }
}
