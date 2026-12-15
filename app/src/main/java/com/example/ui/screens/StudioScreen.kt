package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.isActive
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.dsl.AssetRef
import com.example.ui.components.AssetManagerSheet
import com.example.ui.components.CommandBuilderSheet
import com.example.ui.components.CommandInsertKind
import com.example.ui.components.DslCodeEditor
import com.example.ui.components.ExportSheet
import com.example.ui.components.LlmWorkflowSheet
import com.example.ui.components.PreviewStage
import com.example.ui.viewmodel.StudioViewModel

@Composable
fun StudioScreen(
    projectId: String,
    viewModel: StudioViewModel,
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val exportStatus by viewModel.exportStatus.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showLlmSheet by remember { mutableStateOf(false) }
    var showAssetSheet by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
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

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.refreshExportPresets()
        showExportSheet = true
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
            // Compact Studio Top Bar (40dp while keyboard is open, 48dp normally)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().height(if (isImeVisible) 40.dp else 48.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.size(if (isImeVisible) 36.dp else 42.dp).testTag("back_to_projects_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to projects")
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!isImeVisible) {
                            Text(
                                text = "${state.compiled.logicalWidth}×${state.compiled.logicalHeight} · ${state.compiled.fps}fps · ${state.defaultCursor.displayName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }

                    IconButton(
                        onClick = { showLlmSheet = true },
                        modifier = Modifier.size(42.dp).testTag("llm_prompt_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = "LLM prompt and paste",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    IconButton(
                        onClick = { showAssetSheet = true },
                        modifier = Modifier.size(42.dp).testTag("asset_manager_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Tune,
                            contentDescription = "SVG and Icon assets",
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
                        Text("Export", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Adaptive Layout: Side-by-Side on wide tablets/foldables, Stacked Split-Screen on phones
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val isWide = maxWidth >= 760.dp

                if (isWide) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        PreviewStage(
                            bakedTimeline = state.bakedTimeline,
                            playheadNs = state.playheadNs,
                            isPlaying = state.isPlaying,
                            selectedOpId = state.selectedOpId,
                            stageExpanded = state.stageExpanded,
                            showGridOverlay = state.showGridOverlay,
                            onTogglePlay = viewModel::togglePlayPause,
                            onSeekNs = viewModel::seekToNs,
                            onSelectAt = viewModel::selectOpAt,
                            onDragSelectedTo = viewModel::dragSelectedOpTo,
                            onToggleExpanded = viewModel::toggleStageExpanded,
                            onToggleGrid = viewModel::toggleGridOverlay,
                            modifier = Modifier.weight(1.05f).fillMaxHeight()
                        )
                        DslCodeEditor(
                            scriptField = state.scriptField,
                            diagnostics = state.diagnostics,
                            canUndo = state.canUndo,
                            onScriptChange = viewModel::onScriptChanged,
                            onUndo = viewModel::undoScript,
                            onCommandBarClick = { kind ->
                                if (kind == CommandInsertKind.ICON_SVG) showAssetSheet = true
                                else activeCommandBuilder = kind
                            },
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
                                playheadNs = state.playheadNs,
                                isPlaying = state.isPlaying,
                                selectedOpId = state.selectedOpId,
                                stageExpanded = state.stageExpanded,
                                showGridOverlay = state.showGridOverlay,
                                onTogglePlay = viewModel::togglePlayPause,
                                onSeekNs = viewModel::seekToNs,
                                onSelectAt = viewModel::selectOpAt,
                                onDragSelectedTo = viewModel::dragSelectedOpTo,
                                onToggleExpanded = viewModel::toggleStageExpanded,
                                onToggleGrid = viewModel::toggleGridOverlay,
                                compactMode = isImeVisible && !state.stageExpanded,
                                modifier = Modifier.weight(stageWeight)
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            DslCodeEditor(
                                scriptField = state.scriptField,
                                diagnostics = state.diagnostics,
                                canUndo = state.canUndo,
                                onScriptChange = viewModel::onScriptChanged,
                                onUndo = viewModel::undoScript,
                                onCommandBarClick = { kind ->
                                    if (kind == CommandInsertKind.ICON_SVG) showAssetSheet = true
                                    else activeCommandBuilder = kind
                                },
                                isImeVisible = isImeVisible,
                                previewCollapsed = false,
                                onTogglePreviewCollapsed = { hidePreviewWhileTyping = true },
                                modifier = Modifier.weight(1f - stageWeight)
                            )
                        } else {
                            DslCodeEditor(
                                scriptField = state.scriptField,
                                diagnostics = state.diagnostics,
                                canUndo = state.canUndo,
                                onScriptChange = viewModel::onScriptChanged,
                                onUndo = viewModel::undoScript,
                                onCommandBarClick = { kind ->
                                    if (kind == CommandInsertKind.ICON_SVG) showAssetSheet = true
                                    else activeCommandBuilder = kind
                                },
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
            previewedSvg = state.previewedSvg,
            previewedName = state.previewedAssetName,
            onPreviewAsset = viewModel::previewAsset,
            onClearPreview = viewModel::clearPreviewedAsset,
            onPickCustomSvg = { svgPickerLauncher.launch(arrayOf("image/svg+xml", "text/xml", "*/*")) },
            onInsertAsset = { ref, fillMode ->
                val cx = state.compiled.logicalWidth / 2
                val cy = state.compiled.logicalHeight / 2
                val assetToken = when (ref) {
                    is AssetRef.Icon -> "icon:${ref.name}"
                    is AssetRef.SvgFile -> "svg:\"${ref.path}\""
                    is AssetRef.Shape -> "shape:${ref.name}"
                }
                val outlineSuffix = if (fillMode != com.example.dsl.SvgFillMode.AUTO) " outline:${fillMode.dslName}" else ""
                viewModel.insertDslSnippet("draw $assetToken at ($cx, $cy) scale:1.3 in 1.2s$outlineSuffix")
            },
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
            exportStatus = exportStatus,
            onCursorChange = viewModel::setDefaultCursor,
            onCanvasSizeChange = { w, h ->
                viewModel.setCanvasPreset(w, h)
                viewModel.refreshExportPresets()
            },
            onStartExport = viewModel::startExport,
            onCancelExport = viewModel::cancelExport,
            onResetExport = viewModel::resetExportStatus,
            onDismiss = { showExportSheet = false }
        )
    }
}
