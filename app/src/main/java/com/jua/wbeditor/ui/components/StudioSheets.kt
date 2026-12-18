package com.jua.wbeditor.ui.components

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jua.wbeditor.R
import com.jua.wbeditor.dsl.AssetRef
import com.jua.wbeditor.dsl.ChartKind
import com.jua.wbeditor.dsl.CompiledTimeline
import com.jua.wbeditor.dsl.CursorStyle
import com.jua.wbeditor.dsl.DslCompiler
import com.jua.wbeditor.dsl.SvgFillMode
import com.jua.wbeditor.encoder.ExportPresetConfig
import com.jua.wbeditor.encoder.ExportStatus
import com.jua.wbeditor.render.BakedTimeline
import com.jua.wbeditor.render.DeterministicFrameRenderer
import com.jua.wbeditor.render.Viewport
import com.jua.wbeditor.svg.BakedSvg
import com.jua.wbeditor.svg.BundledIconCatalog
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LlmWorkflowSheet(
    compactSpec: String,
    onDismiss: () -> Unit,
    onPasteReplace: (String) -> Unit,
    onPasteAppend: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var pasteBuffer by remember { mutableStateOf("") }
    var copiedFeedback by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("LLM Prompt & Paste Workflow", style = MaterialTheme.typography.titleMedium)
            Text(
                "Copy this compact ~25-line spec into any AI assistant, then paste the generated script below.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = compactSpec,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 9,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(10.dp)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        clipboard.setText(AnnotatedString(compactSpec))
                        copiedFeedback = true
                    },
                    modifier = Modifier.weight(1f).testTag("copy_llm_spec_button")
                ) {
                    Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (copiedFeedback) "Spec Copied!" else "Copy LLM Spec")
                }

                OutlinedButton(
                    onClick = {
                        pasteBuffer = clipboard.getText()?.text ?: ""
                    },
                    modifier = Modifier.testTag("paste_from_clipboard_button")
                ) {
                    Icon(Icons.Filled.ContentPaste, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("From Clipboard")
                }
            }

            OutlinedTextField(
                value = pasteBuffer,
                onValueChange = { pasteBuffer = it },
                label = { Text("Paste ScribeForge script here") },
                minLines = 4,
                maxLines = 7,
                modifier = Modifier.fillMaxWidth().testTag("llm_paste_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val cleaned = stripMarkdownCodeFence(pasteBuffer)
                        if (cleaned.isNotBlank()) {
                            onPasteAppend(cleaned)
                            onDismiss()
                        }
                    },
                    enabled = pasteBuffer.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) { Text("Append") }

                Button(
                    onClick = {
                        val cleaned = stripMarkdownCodeFence(pasteBuffer)
                        if (cleaned.isNotBlank()) {
                            onPasteReplace(cleaned)
                            onDismiss()
                        }
                    },
                    enabled = pasteBuffer.isNotBlank(),
                    modifier = Modifier.weight(1f).testTag("apply_pasted_script_button")
                ) { Text("Replace Script") }
            }
        }
    }
}

private fun stripMarkdownCodeFence(raw: String): String {
    val lines = raw.trim().lines()
    val filtered = if (lines.firstOrNull()?.trim()?.startsWith("```") == true) {
        lines.drop(1).let { rest ->
            if (rest.lastOrNull()?.trim() == "```") rest.dropLast(1) else rest
        }
    } else lines
    return filtered.joinToString("\n").trim()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssetManagerSheet(
    importedSvgs: List<String>,
    importedImages: List<String> = emptyList(),
    importedAudio: List<String> = emptyList(),
    librarySfx: List<String> = emptyList(),
    libraryAudio: List<String> = emptyList(),
    downloadsAudio: List<com.jua.wbeditor.audio.DownloadAudioEntry> = emptyList(),
    hasAudioPermission: Boolean = false,
    libraryItems: List<com.jua.wbeditor.svg.CustomLibraryItem> = emptyList(),
    libraryLinked: Boolean = false,
    libraryPublicPath: String = "Documents/ScribeForge/Library",
    previewedSvg: BakedSvg?,
    previewedName: String?,
    onPreviewAsset: (AssetRef, String) -> Unit,
    onClearPreview: () -> Unit,
    onPickCustomSvg: () -> Unit,
    onPickPhoto: () -> Unit = {},
    onPickAudio: () -> Unit = {},
    onPickSfx: () -> Unit = {},
    onRequestAudioPermission: () -> Unit = {},
    onRefreshDownloadsAudio: () -> Unit = {},
    onImportDownloadAudio: (com.jua.wbeditor.audio.DownloadAudioEntry, Boolean) -> Unit = { _, _ -> },
    onApplySfxToScript: (String) -> Unit = {},
    onLinkExternalFolder: () -> Unit = {},
    onSyncExternalLibrary: () -> Unit = {},
    onInsertLibraryItem: (com.jua.wbeditor.svg.CustomLibraryItem) -> Unit = {},
    onRemoveLibraryItem: (com.jua.wbeditor.svg.LibraryItemKind, String) -> Unit = { _, _ -> },
    onInsertAsset: (AssetRef, SvgFillMode) -> Unit,
    onApplyMusicToScene: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    var activeTab by remember { mutableIntStateOf(0) } // 0: Icons/SVG, 1: Photos, 2: Music, 3: Persistent Library
    var search by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }
    var selectedFillMode by remember { mutableStateOf(SvgFillMode.AUTO) }
    val allIcons = BundledIconCatalog.allIcons()
    val categories = remember(allIcons.size) { listOf("All") + BundledIconCatalog.categories }

    val filteredIcons = remember(search, selectedCategory, allIcons.size) {
        allIcons.filter { icon ->
            (selectedCategory == "All" || icon.category == selectedCategory) &&
                (search.isBlank() || icon.name.contains(search, ignoreCase = true) || icon.category.contains(search, ignoreCase = true))
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Media & Asset Library", style = MaterialTheme.typography.titleMedium)
                when (activeTab) {
                    0 -> Button(
                        onClick = onPickCustomSvg,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("import_svg_button")
                    ) {
                        Icon(Icons.Filled.UploadFile, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import SVG")
                    }
                    1 -> Button(
                        onClick = onPickPhoto,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("import_photo_button")
                    ) {
                        Icon(Icons.Filled.Image, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Pick Photo")
                    }
                    2 -> Button(
                        onClick = onPickAudio,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("import_audio_button")
                    ) {
                        Icon(Icons.Filled.AudioFile, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import Audio")
                    }
                    3 -> OutlinedButton(
                        onClick = onSyncExternalLibrary,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sync")
                    }
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                        label = { Text("Icons & SVG") },
                        modifier = Modifier.testTag("tab_icons_svg")
                    )
                }
                item {
                    FilterChip(
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                        label = { Text("Photos (${importedImages.size})") },
                        modifier = Modifier.testTag("tab_photos")
                    )
                }
                item {
                    FilterChip(
                        selected = activeTab == 2,
                        onClick = { activeTab = 2 },
                        label = { Text("Audio (${importedAudio.size + librarySfx.size})") },
                        modifier = Modifier.testTag("tab_music")
                    )
                }
                item {
                    FilterChip(
                        selected = activeTab == 3,
                        onClick = { activeTab = 3 },
                        label = { Text("Public Library (${BundledIconCatalog.customIconsList().size + libraryItems.size + librarySfx.size + libraryAudio.size})") },
                        modifier = Modifier.testTag("tab_public_library")
                    )
                }
            }

            when (activeTab) {
                0 -> {
                    // Live 1.5-second animated stroke preview when an asset is tapped or imported
                    if (previewedSvg != null && previewedName != null) {
                        SvgLiveStrokePreviewCard(
                            bakedSvg = previewedSvg,
                            assetName = previewedName,
                            fillMode = selectedFillMode,
                            onFillModeChange = { selectedFillMode = it },
                            onInsert = {
                                val ref = if (previewedName.endsWith(".svg", true)) {
                                    AssetRef.SvgFile(previewedName)
                                } else {
                                    AssetRef.Icon(previewedName)
                                }
                                onInsertAsset(ref, selectedFillMode)
                                onDismiss()
                            },
                            onClose = onClearPreview
                        )
                    }

                    if (importedSvgs.isNotEmpty()) {
                        Text("PROJECT CUSTOM SVGS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            importedSvgs.forEach { fileName ->
                                FilterChip(
                                    selected = previewedName == fileName,
                                    onClick = { onPreviewAsset(AssetRef.SvgFile(fileName), fileName) },
                                    label = { Text(fileName, maxLines = 1) }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text("Search ${BundledIconCatalog.icons.size} bundled vector icons...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("icon_search_input")
                    )

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        categories.forEach { cat ->
                            FilterChip(
                                selected = selectedCategory == cat,
                                onClick = { selectedCategory = cat },
                                label = { Text(cat, style = MaterialTheme.typography.labelMedium) }
                            )
                        }
                    }

                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 88.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredIcons, key = { it.name }) { icon ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (previewedName == icon.name) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable { onPreviewAsset(AssetRef.Icon(icon.name), icon.name) }
                                    .testTag("icon_item_${icon.name}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(icon.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(icon.category, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                1 -> {
                    Text(
                        "Import PNG/JPG photos safely via system Photo Picker and insert them with animated reveal.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (importedImages.isEmpty()) {
                        OutlinedButton(onClick = onPickPhoto, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.Image, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Choose Photo from Gallery")
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(importedImages) { imgName ->
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                                            Icon(Icons.Filled.Image, null, tint = MaterialTheme.colorScheme.primary)
                                            Text(imgName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Button(
                                            onClick = {
                                                onInsertAsset(AssetRef.Image(imgName), SvgFillMode.AUTO)
                                                onDismiss()
                                            },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                        ) { Text("Insert") }
                                    }
                                }
                            }
                        }
                    }
                }
                2 -> {
                    Text(
                        "Import MP3/WAV/M4A music or custom SFX (saved to Library/SFX/ & Library/Audio/), or pick directly from Downloads.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = onPickAudio, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.MusicNote, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Import Music")
                        }
                        OutlinedButton(onClick = onPickSfx, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.AudioFile, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Import SFX")
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 310.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("DOWNLOADS (.MP3)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (!hasAudioPermission) {
                                        TextButton(onClick = onRequestAudioPermission, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                            Text("Grant Permission")
                                        }
                                    }
                                    TextButton(onClick = onRefreshDownloadsAudio, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                        Text("Refresh")
                                    }
                                }
                            }
                        }
                        if (downloadsAudio.isEmpty()) {
                            item {
                                Text(
                                    if (hasAudioPermission) "No .mp3 files found in Downloads." else "Tap 'Grant Permission' to browse .mp3 files in Downloads, or use Import Music / Import SFX above.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            items(downloadsAudio) { entry ->
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(entry.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${(entry.sizeBytes / 1024).coerceAtLeast(1)} KB • Downloads", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            OutlinedButton(
                                                onClick = {
                                                    onImportDownloadAudio(entry, true)
                                                    onDismiss()
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                            ) { Text("+ SFX") }
                                            Button(
                                                onClick = {
                                                    onImportDownloadAudio(entry, false)
                                                    onDismiss()
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                            ) { Text("Music") }
                                        }
                                    }
                                }
                            }
                        }

                        if (librarySfx.isNotEmpty()) {
                            item {
                                Text("LIBRARY/SFX/", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                            items(librarySfx) { sfxName ->
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                                            Icon(Icons.Filled.AudioFile, null, tint = MaterialTheme.colorScheme.primary)
                                            Text(sfxName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Button(
                                            onClick = {
                                                onApplySfxToScript(sfxName)
                                                onDismiss()
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) { Text("Insert SFX") }
                                    }
                                }
                            }
                        }

                        if (importedAudio.isNotEmpty()) {
                            item {
                                Text("PROJECT & LIBRARY MUSIC", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                            items(importedAudio) { trackName ->
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                                            Icon(Icons.Filled.MusicNote, null, tint = MaterialTheme.colorScheme.primary)
                                            Text(trackName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Button(
                                            onClick = {
                                                onApplyMusicToScene(trackName)
                                                onDismiss()
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) { Text("Set Music") }
                                    }
                                }
                            }
                        }
                    }
                }
                3 -> {
                    val customIcons = BundledIconCatalog.customIconsList()
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Persistent Public Library: $libraryPublicPath",
                                style = MaterialTheme.typography.labelLarge
                            )
                            Text(
                                "Custom icons, SVGs, photos & DSL items are saved to public external storage so uninstalling the app does not delete them.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onLinkExternalFolder,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(if (libraryLinked) "Relink Folder" else "Link / Restore Folder")
                                }
                                OutlinedButton(
                                    onClick = onSyncExternalLibrary,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("Sync Now")
                                }
                            }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(customIcons) { icon ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("icon:${icon.name}", style = MaterialTheme.typography.titleSmall)
                                        Text(icon.category, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        TextButton(onClick = { onRemoveLibraryItem(com.jua.wbeditor.svg.LibraryItemKind.ICON, icon.name) }) {
                                            Text("Delete")
                                        }
                                        Button(
                                            onClick = {
                                                onInsertAsset(AssetRef.Icon(icon.name), selectedFillMode)
                                                onDismiss()
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) { Text("Insert") }
                                    }
                                }
                            }
                        }
                        items(librarySfx) { sfxName ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("SFX/$sfxName", style = MaterialTheme.typography.titleSmall)
                                        Text("Library/SFX/", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        TextButton(onClick = { onRemoveLibraryItem(com.jua.wbeditor.svg.LibraryItemKind.SFX, sfxName) }) {
                                            Text("Delete")
                                        }
                                        Button(
                                            onClick = {
                                                onApplySfxToScript(sfxName)
                                                onDismiss()
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) { Text("Insert") }
                                    }
                                }
                            }
                        }
                        items(libraryAudio) { audioName ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Audio/$audioName", style = MaterialTheme.typography.titleSmall)
                                        Text("Library/Audio/", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        TextButton(onClick = { onRemoveLibraryItem(com.jua.wbeditor.svg.LibraryItemKind.AUDIO, audioName) }) {
                                            Text("Delete")
                                        }
                                        Button(
                                            onClick = {
                                                onApplyMusicToScene(audioName)
                                                onDismiss()
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) { Text("Set Music") }
                                    }
                                }
                            }
                        }
                        items(libraryItems) { item ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.name, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            item.description.ifBlank { item.category },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        TextButton(onClick = { onRemoveLibraryItem(com.jua.wbeditor.svg.LibraryItemKind.ITEM, item.name) }) {
                                            Text("Delete")
                                        }
                                        Button(
                                            onClick = {
                                                onInsertLibraryItem(item)
                                                onDismiss()
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) { Text("Insert") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SvgLiveStrokePreviewCard(
    bakedSvg: BakedSvg,
    assetName: String,
    fillMode: SvgFillMode,
    onFillModeChange: (SvgFillMode) -> Unit,
    onInsert: () -> Unit,
    onClose: () -> Unit
) {
    val renderer = remember { DeterministicFrameRenderer() }
    var animSec by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(bakedSvg.key, fillMode) {
        while (isActive) {
            animSec = 0f
            val steps = 45
            for (i in 0..steps) {
                animSec = (i / steps.toFloat()) * 1.5f
                delay(33L)
            }
            delay(500L)
        }
    }

    val previewScript = remember(assetName, fillMode) {
        val ref = if (assetName.endsWith(".svg", true)) "svg:\"$assetName\"" else "icon:$assetName"
        """
        @canvas 600x400
        @scene p | bg:#FAFAFA
          draw $ref at (300, 200) scale:1.3 in 1.5s outline:${fillMode.dslName} hand:marker
        """.trimIndent()
    }
    val previewTimeline = remember(previewScript, bakedSvg) {
        val compiled = DslCompiler.compile(previewScript)
        val key = "${if (assetName.endsWith(".svg", true)) AssetRef.SvgFile(assetName) else AssetRef.Icon(assetName)}:true"
        BakedTimeline(compiled, mapOf(key to bakedSvg))
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Canvas(
                    modifier = Modifier
                        .size(width = 110.dp, height = 76.dp)
                        .clip(MaterialTheme.shapes.small)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                ) {
                    val vp = Viewport(size.width.roundToInt(), size.height.roundToInt())
                    drawIntoCanvas { c ->
                        renderer.render(c.nativeCanvas, previewTimeline, (animSec * 1_000_000_000L).toLong(), vp)
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(assetName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        text = bakedSvg.warning ?: "${bakedSvg.contours.size} contours · ${bakedSvg.kind.name.lowercase()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2
                    )
                }
                TextButton(onClick = onClose) { Text("Hide") }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(SvgFillMode.AUTO to "Auto", SvgFillMode.OUTLINE_KEEP to "Keep Outline", SvgFillMode.WIPE to "Wipe").forEach { (m, lbl) ->
                        FilterChip(selected = fillMode == m, onClick = { onFillModeChange(m) }, label = { Text(lbl, style = MaterialTheme.typography.bodySmall) })
                    }
                }
                Button(onClick = onInsert, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                    Text("Insert")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommandBuilderSheet(
    kind: CommandInsertKind,
    logicalWidth: Int,
    logicalHeight: Int,
    onInsert: (snippet: String, topLevelScene: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val cx = logicalWidth / 2
    val cy = logicalHeight / 2

    var text1 by remember(kind) {
        mutableStateOf(
            when (kind) {
                CommandInsertKind.SCENE -> "scene_${(10..99).random()}"
                CommandInsertKind.CHART -> "Q1:25, Q2:48, Q3:82, Q4:96"
                CommandInsertKind.TEXT -> "Key Takeaway"
                CommandInsertKind.COUNTER -> "100"
                CommandInsertKind.CALLOUT -> "Highlight!"
                CommandInsertKind.WAIT -> "0.6s"
                else -> ""
            }
        )
    }
    var text2 by remember(kind) {
        mutableStateOf(
            when (kind) {
                CommandInsertKind.SCENE -> "#FAFAFA"
                CommandInsertKind.COUNTER -> "Active Users"
                CommandInsertKind.CALLOUT -> "bars.item[2]"
                else -> ""
            }
        )
    }
    var chartKind by remember { mutableStateOf(ChartKind.BAR) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Insert ${kind.name.lowercase().replace('_', ' ')}", style = MaterialTheme.typography.titleMedium)

            when (kind) {
                CommandInsertKind.SCENE -> {
                    OutlinedTextField(value = text1, onValueChange = { text1 = it }, label = { Text("Scene ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = text2, onValueChange = { text2 = it }, label = { Text("Background Hex (e.g. #FAFAFA or #0F172A)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            val bg = text2.trim().ifBlank { "#FAFAFA" }
                            onInsert("@scene ${text1.ifBlank { "next_scene" }} | bg:$bg\n  sfx whoosh\n  wait 0.5s", true)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Insert Scene") }
                }
                CommandInsertKind.CHART -> {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ChartKind.entries.forEach { ck ->
                            FilterChip(selected = chartKind == ck, onClick = { chartKind = ck }, label = { Text(ck.dslName) })
                        }
                    }
                    OutlinedTextField(value = text1, onValueChange = { text1 = it }, label = { Text("Data entries (Label:Value, ...)") }, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            onInsert("#id:chart_${(1..99).random()} chart ${chartKind.dslName} [$text1] at ($cx, $cy) size:(740, 440) in 1.4s", false)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Insert Chart") }
                }
                CommandInsertKind.TEXT -> {
                    OutlinedTextField(value = text1, onValueChange = { text1 = it }, label = { Text("Text content") }, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            onInsert("text \"$text1\" at ($cx, ${(logicalHeight * 0.2f).roundToInt()}) size:60 style:pop in 0.8s", false)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Insert Text") }
                }
                CommandInsertKind.COUNTER -> {
                    OutlinedTextField(value = text1, onValueChange = { text1 = it }, label = { Text("Target number") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = text2, onValueChange = { text2 = it }, label = { Text("Caption label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            onInsert("counter 0 to ${text1.ifBlank { "100" }} \"$text2\" at ($cx, $cy) in 1.2s", false)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Insert Counter") }
                }
                CommandInsertKind.CALLOUT -> {
                    OutlinedTextField(value = text1, onValueChange = { text1 = it }, label = { Text("Callout badge text") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = text2, onValueChange = { text2 = it }, label = { Text("Target #id (e.g. hero or bars.item[2])") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            onInsert("callout \"$text1\" to ${text2.ifBlank { "hero" }} color:#E03131 in 0.6s", false)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Insert Callout") }
                }
                CommandInsertKind.CAMERA -> {
                    Button(
                        onClick = {
                            onInsert("camera zoom:1.3 pan:($cx, $cy) in 0.8s ease:cubic_out", false)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Insert Zoom In (1.3x)") }
                    OutlinedButton(
                        onClick = {
                            onInsert("camera zoom:1.0 pan:($cx, $cy) in 0.7s ease:cubic_out", false)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Insert Reset Camera (1.0x)") }
                }
                CommandInsertKind.WAIT -> {
                    OutlinedTextField(value = text1, onValueChange = { text1 = it }, label = { Text("Duration (e.g. 0.6s or 500ms)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            onInsert("wait ${text1.ifBlank { "0.5s" }}", false)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Insert Wait") }
                }
                CommandInsertKind.ICON_SVG -> Unit
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(
    presets: List<ExportPresetConfig>,
    compiled: CompiledTimeline,
    defaultCursor: CursorStyle,
    activeSceneIndex: Int = 0,
    exportStatus: ExportStatus,
    onCursorChange: (CursorStyle) -> Unit,
    onCanvasSizeChange: (Int, Int) -> Unit,
    onRefreshPresets: () -> Unit = {},
    onStartExport: (ExportPresetConfig, Boolean, Int, Boolean) -> Unit,
    onCancelExport: () -> Unit,
    onResetExport: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(presets.isEmpty()) {
        if (presets.isEmpty()) onRefreshPresets()
    }
    var selectedIdx by remember(presets) {
        val fhdIdx = presets.indexOfFirst { it.supported && it.resolution.name == "FHD_1080" && it.fps == 30 }
        val firstSupportedIdx = presets.indexOfFirst { it.supported }
        mutableIntStateOf(
            when {
                fhdIdx >= 0 -> fhdIdx
                firstSupportedIdx >= 0 -> firstSupportedIdx
                else -> 0
            }
        )
    }
    var includeAudio by remember { mutableStateOf(true) }
    var currentSceneOnly by remember { mutableStateOf(false) }
    val selectedPreset = presets.getOrNull(selectedIdx)
    var customBitrateMbps by remember(selectedIdx, presets) {
        mutableFloatStateOf(((selectedPreset?.bitrateBps ?: 12_000_000) / 1_000_000).toFloat())
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (exportStatus !is ExportStatus.Running) onDismiss()
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Export MP4 Video", style = MaterialTheme.typography.titleMedium)

            when (exportStatus) {
                is ExportStatus.Running -> {
                    Text(exportStatus.phase, style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(
                        progress = { exportStatus.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(8.dp)
                    )
                    Text(
                        "Frame ${exportStatus.currentFrame} / ${exportStatus.totalFrames} · Deterministic CFR EGL Pipeline",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onCancelExport,
                        modifier = Modifier.fillMaxWidth().testTag("cancel_export_button")
                    ) { Text("Cancel Export") }
                }
                is ExportStatus.Completed -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.CheckCircle, null, tint = Color(0xFF16A34A))
                        Column {
                            Text("Saved to Movies/ScribeForge", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${exportStatus.displayName} · ${exportStatus.totalFrames} frames in ${exportStatus.elapsedMs / 1000f}s",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(exportStatus.mediaUri, "video/mp4")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { context.startActivity(intent) }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.FileOpen, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Play")
                        }
                        Button(
                            onClick = {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "video/mp4"
                                    putExtra(Intent.EXTRA_STREAM, exportStatus.mediaUri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { context.startActivity(Intent.createChooser(share, "Share ScribeForge Video")) }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Share, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Share")
                        }
                    }
                    TextButton(onClick = onResetExport, modifier = Modifier.align(Alignment.End)) {
                        Text("Export Another")
                    }
                }
                is ExportStatus.Failed -> {
                    Text(exportStatus.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onResetExport, modifier = Modifier.fillMaxWidth()) { Text("Back to Presets") }
                }
                ExportStatus.Idle -> {
                    // Aspect Ratio & Cursor Quick Row
                    Text("ASPECT RATIO & CURSOR", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = compiled.logicalWidth == 1920 && compiled.logicalHeight == 1080,
                            onClick = { onCanvasSizeChange(1920, 1080) },
                            label = { Text("16:9") }
                        )
                        FilterChip(
                            selected = compiled.logicalWidth == 1080 && compiled.logicalHeight == 1920,
                            onClick = { onCanvasSizeChange(1080, 1920) },
                            label = { Text("9:16") }
                        )
                        FilterChip(
                            selected = compiled.logicalWidth == 1080 && compiled.logicalHeight == 1350,
                            onClick = { onCanvasSizeChange(1080, 1350) },
                            label = { Text("4:5") }
                        )
                        FilterChip(
                            selected = compiled.logicalWidth == 1080 && compiled.logicalHeight == 1080,
                            onClick = { onCanvasSizeChange(1080, 1080) },
                            label = { Text("1:1") }
                        )
                        CursorStyle.entries.forEach { cs ->
                            FilterChip(
                                selected = defaultCursor == cs,
                                onClick = { onCursorChange(cs) },
                                label = { Text(cs.displayName) }
                            )
                        }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Include SFX & Music", style = MaterialTheme.typography.titleSmall)
                            Text("48 kHz stereo procedural SFX & scene music", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = includeAudio,
                            onCheckedChange = { includeAudio = it },
                            modifier = Modifier.testTag("include_audio_switch")
                        )
                    }

                    if (compiled.scenes.size > 1) {
                        val activeScene = compiled.scenes.getOrNull(activeSceneIndex)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Export Current Scene Only", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "Render only S${activeSceneIndex + 1} · ${activeScene?.id ?: "scene"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = currentSceneOnly,
                                onCheckedChange = { currentSceneOnly = it },
                                modifier = Modifier.testTag("export_single_scene_switch")
                            )
                        }
                    }

                    // Bitrate tuning slider
                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("VIDEO BITRATE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${customBitrateMbps.roundToInt()} Mbps", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        Slider(
                            value = customBitrateMbps,
                            onValueChange = { customBitrateMbps = it },
                            valueRange = 4f..48f,
                            modifier = Modifier.fillMaxWidth().testTag("export_bitrate_slider")
                        )
                    }

                    Text("DEVICE-VERIFIED PRESETS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (presets.isEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = stringResource(R.string.probing_encoders),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            presets.forEachIndexed { idx, p ->
                                val selected = idx == selectedIdx
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.small)
                                        .clickable(enabled = p.supported) { selectedIdx = idx }
                                        .testTag("export_preset_$idx")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${p.resolution.label} · ${p.fps}fps · ${p.codec.name}",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = if (p.supported) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = p.supportNote ?: "${p.targetWidth}×${p.targetHeight}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (!p.supported) {
                                            Text("Unsupported", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        onClick = {
                            selectedPreset?.let {
                                onStartExport(it, includeAudio, customBitrateMbps.roundToInt(), currentSceneOnly)
                            }
                        },
                        enabled = selectedPreset != null && selectedPreset.supported,
                        modifier = Modifier.fillMaxWidth().testTag("start_export_button")
                    ) {
                        Icon(Icons.Filled.Movie, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (currentSceneOnly && compiled.scenes.size > 1) "Render Scene & Save" else "Render & Save to Gallery")
                    }
                }
            }
        }
    }
}
