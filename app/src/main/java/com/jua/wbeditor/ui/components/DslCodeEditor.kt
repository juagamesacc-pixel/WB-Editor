package com.jua.wbeditor.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jua.wbeditor.R
import com.jua.wbeditor.dsl.Diagnostic
import com.jua.wbeditor.dsl.DiagnosticSeverity
import com.jua.wbeditor.dsl.OverlapIssue
import com.jua.wbeditor.ui.theme.LocalSyntaxColors
import com.jua.wbeditor.ui.theme.MonoFontFamily
import com.jua.wbeditor.ui.theme.SyntaxColors

enum class CommandInsertKind {
    SCENE, ICON_SVG, CHART, TEXT, COUNTER, CALLOUT, CAMERA, WAIT
}

@Composable
fun DslCodeEditor(
    scriptField: TextFieldValue,
    diagnostics: List<Diagnostic>,
    overlaps: List<OverlapIssue> = emptyList(),
    canUndo: Boolean,
    canRedo: Boolean = false,
    onScriptChange: (TextFieldValue) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit = {},
    onCommandBarClick: (CommandInsertKind) -> Unit,
    onOverlapClick: (OverlapIssue) -> Unit = {},
    jumpToLineEvent: Pair<Int, Long>? = null,
    isImeVisible: Boolean = false,
    previewCollapsed: Boolean = false,
    onTogglePreviewCollapsed: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val syntaxColors = LocalSyntaxColors.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    val vScroll = rememberScrollState()
    var overlapDrawerOpen by remember { mutableStateOf(false) }

    val lineCount = remember(scriptField.text) {
        scriptField.text.count { it == '\n' } + 1
    }
    val errorLines = remember(diagnostics) {
        diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }.map { it.line }.toSet()
    }
    val overlapsByLine = remember(overlaps) {
        overlaps.associateBy { it.line }
    }
    val overlapLines = overlapsByLine.keys
    val firstDiag = diagnostics.firstOrNull()

    val visualTransformation = remember(syntaxColors, errorLines, overlapsByLine) {
        DslSyntaxTransformation(syntaxColors, errorLines, overlapsByLine)
    }

    LaunchedEffect(jumpToLineEvent) {
        val targetLine = jumpToLineEvent?.first ?: return@LaunchedEffect
        val linePx = with(density) { 19.sp.toPx() }
        val targetScroll = ((targetLine - 2).coerceAtLeast(0) * linePx).toInt()
        vScroll.animateScrollTo(targetScroll.coerceIn(0, vScroll.maxValue))
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(syntaxColors.editorBg)
    ) {
        // Inline non-blocking diagnostic banner (tap to jump to error line)
        if (firstDiag != null) {
            val isErr = firstDiag.severity == DiagnosticSeverity.ERROR
            Surface(
                color = if (isErr) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        val targetOffset = lineStartOffset(scriptField.text, firstDiag.line)
                        onScriptChange(scriptField.copy(selection = TextRange(targetOffset)))
                    }
                    .testTag("diagnostic_jump_banner")
            ) {
                Row(
                    modifier = Modifier.padding(
                        horizontal = 10.dp,
                        vertical = if (isImeVisible) 3.dp else 5.dp
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = if (isErr) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "L${firstDiag.line}: ${firstDiag.message}" +
                            (firstDiag.hint?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Jump",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // Code surface + Right-Edge Sliding Overlap Tab Drawer
        val hScroll = rememberScrollState()
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(vScroll)
            ) {
                Column(
                    modifier = Modifier
                        .width(38.dp)
                        .fillMaxHeight()
                        .background(syntaxColors.gutterBg)
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    for (line in 1..lineCount) {
                        val hasErr = line in errorLines
                        val hasOverlap = line in overlapLines
                        val lineBg = if (hasOverlap) syntaxColors.overlapHighlightBg else Color.Transparent
                        Text(
                            text = "$line",
                            style = TextStyle(
                                fontFamily = MonoFontFamily,
                                fontSize = 12.sp,
                                lineHeight = 19.sp,
                                color = when {
                                    hasErr -> syntaxColors.errorUnderline
                                    hasOverlap -> syntaxColors.overlapGutterAccent
                                    else -> syntaxColors.gutterText
                                },
                                fontWeight = if (hasErr || hasOverlap) FontWeight.Bold else FontWeight.Normal
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(lineBg)
                                .padding(end = 6.dp)
                        )
                    }
                }

                BoxWithConstraints(modifier = Modifier.weight(1f)) {
                    val viewportMinWidth = this@BoxWithConstraints.maxWidth
                    val textFieldMinWidth = (viewportMinWidth - 20.dp).coerceAtLeast(120.dp)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(hScroll)
                            .widthIn(min = viewportMinWidth)
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                    ) {
                        BasicTextField(
                            value = scriptField,
                            onValueChange = { next: TextFieldValue ->
                                onScriptChange(applyAutoIndentIfNewline(scriptField, next))
                            },
                            textStyle = TextStyle(
                                fontFamily = MonoFontFamily,
                                fontSize = 12.5.sp,
                                lineHeight = 19.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                autoCorrectEnabled = false,
                                capitalization = KeyboardCapitalization.None
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            visualTransformation = visualTransformation,
                            modifier = Modifier
                                .widthIn(min = textFieldMinWidth)
                                .testTag("dsl_code_editor")
                        )
                    }
                }
            }

            // Right-edge pull/tap Sliding Tab handle for Smart Overlap Inspector
            if (!overlapDrawerOpen) {
                val hasOverlaps = overlaps.isNotEmpty()
                val handleDragState = rememberDraggableState { delta ->
                    if (delta < -14f) overlapDrawerOpen = true
                }
                Surface(
                    shape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp),
                    color = if (hasOverlaps) Color(0xFFFACC15) else MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = if (hasOverlaps) Color(0xFF1F1600) else MaterialTheme.colorScheme.onSurfaceVariant,
                    border = BorderStroke(
                        1.dp,
                        if (hasOverlaps) Color(0xFFEAB308) else MaterialTheme.colorScheme.outline
                    ),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 56.dp)
                        .clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
                        .draggable(state = handleDragState, orientation = Orientation.Horizontal)
                        .clickable { overlapDrawerOpen = true }
                        .testTag("overlap_sliding_tab")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ChevronLeft,
                            contentDescription = stringResource(R.string.overlap_tab_handle),
                            modifier = Modifier.size(16.dp)
                        )
                        Icon(
                            imageVector = if (hasOverlaps) Icons.Filled.WarningAmber else Icons.Filled.Layers,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "${overlaps.size}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                }
            }

            // Slide-out Overlap Inspector Panel (one highlighted line per row across entire script)
            androidx.compose.animation.AnimatedVisibility(
                visible = overlapDrawerOpen,
                enter = slideInHorizontally(initialOffsetX = { it }),
                exit = slideOutHorizontally(targetOffsetX = { it }),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
            ) {
                val drawerDragState = rememberDraggableState { delta ->
                    if (delta > 18f) overlapDrawerOpen = false
                }
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    shape = RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .widthIn(min = 248.dp, max = 328.dp)
                        .fillMaxHeight()
                        .draggable(state = drawerDragState, orientation = Orientation.Horizontal)
                        .testTag("overlap_drawer")
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (overlaps.isNotEmpty()) syntaxColors.overlapHighlightBg
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.WarningAmber,
                                contentDescription = null,
                                tint = syntaxColors.overlapGutterAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.overlap_tab_title, overlaps.size),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { overlapDrawerOpen = false },
                                modifier = Modifier.size(48.dp).testTag("close_overlap_drawer_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.overlap_close_cd)
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        if (overlaps.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(18.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.overlap_tab_none),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(overlaps, key = { it.line }) { issue ->
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        border = BorderStroke(1.dp, syntaxColors.overlapGutterAccent.copy(alpha = 0.5f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(MaterialTheme.shapes.small)
                                            .clickable {
                                                onOverlapClick(issue)
                                                overlapDrawerOpen = false
                                            }
                                            .testTag("overlap_item_line_${issue.line}")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(4.dp),
                                                    color = Color(0xFFFACC15)
                                                ) {
                                                    Text(
                                                        text = "L${issue.line}",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                        color = Color(0xFF1F1600),
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                    )
                                                }
                                                Text(
                                                    text = "S${issue.sceneIndex + 1}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                                Text(
                                                    text = issue.summary,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            val highlightedCode = remember(issue, syntaxColors) {
                                                buildAnnotatedString {
                                                    append(issue.lineCode)
                                                    issue.causeSpans.forEach { cs ->
                                                        val s = cs.startCol.coerceIn(0, issue.lineCode.length)
                                                        val e = cs.endCol.coerceIn(s, issue.lineCode.length)
                                                        if (e > s) {
                                                            addStyle(
                                                                SpanStyle(
                                                                    background = syntaxColors.overlapCauseBg,
                                                                    fontWeight = FontWeight.Bold,
                                                                    textDecoration = TextDecoration.Underline
                                                                ),
                                                                s,
                                                                e
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            Text(
                                                text = highlightedCode,
                                                style = TextStyle(
                                                    fontFamily = MonoFontFamily,
                                                    fontSize = 11.5.sp,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                ),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(syntaxColors.overlapHighlightBg, RoundedCornerShape(4.dp))
                                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                                            )
                                            if (issue.causeSpans.isNotEmpty()) {
                                                val causeSummary = issue.causeSpans.joinToString(" · ") { it.snippet }
                                                Text(
                                                    text = stringResource(R.string.overlap_culprit_prefix, causeSummary),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = syntaxColors.overlapGutterAccent,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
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

        // Context-aware inline DSL autocomplete strip while typing
        if (isImeVisible) {
            val suggestions = remember(scriptField.text, scriptField.selection.start) {
                computeDslSuggestions(scriptField.text, scriptField.selection.start)
            }
            if (suggestions.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .background(syntaxColors.gutterBg)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    suggestions.forEach { (label, insertText) ->
                        Surface(
                            shape = MaterialTheme.shapes.extraSmall,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .clickable {
                                    onScriptChange(insertSuggestionAtCursor(scriptField, insertText))
                                }
                                .testTag("autocomplete_${label.replace(":", "").replace(" ", "_")}")
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }

        // Sleek Above-Keyboard Command Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isImeVisible) 40.dp else 48.dp)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (isImeVisible) {
                    IconButton(
                        onClick = {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                        },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 40.dp).testTag("hide_keyboard_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.KeyboardHide,
                            contentDescription = "Hide keyboard",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    if (onTogglePreviewCollapsed != null) {
                        IconButton(
                            onClick = onTogglePreviewCollapsed,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 40.dp).testTag("toggle_preview_while_typing_button")
                        ) {
                            Icon(
                                imageVector = if (previewCollapsed) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                                contentDescription = if (previewCollapsed) "Show preview" else "Hide preview while typing",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onUndo,
                    enabled = canUndo,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("undo_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Undo,
                        contentDescription = "Undo edit",
                        tint = if (canUndo) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(
                    onClick = onRedo,
                    enabled = canRedo,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("redo_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Redo,
                        contentDescription = "Redo edit",
                        tint = if (canRedo) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(18.dp)
                    )
                }

                CommandChip("Scene", Icons.Outlined.Movie) { onCommandBarClick(CommandInsertKind.SCENE) }
                CommandChip("Icon/SVG", Icons.Filled.Image) { onCommandBarClick(CommandInsertKind.ICON_SVG) }
                CommandChip("Chart", Icons.Filled.BarChart) { onCommandBarClick(CommandInsertKind.CHART) }
                CommandChip("Text", Icons.Filled.TextFields) { onCommandBarClick(CommandInsertKind.TEXT) }
                CommandChip("Counter", Icons.Filled.Pin) { onCommandBarClick(CommandInsertKind.COUNTER) }
                CommandChip("Callout", Icons.Outlined.ChatBubbleOutline) { onCommandBarClick(CommandInsertKind.CALLOUT) }
                CommandChip("Camera", Icons.Filled.Videocam) { onCommandBarClick(CommandInsertKind.CAMERA) }
                CommandChip("Wait", Icons.Filled.Schedule) { onCommandBarClick(CommandInsertKind.WAIT) }
            }
        }
    }
}

@Composable
private fun CommandChip(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .clickable(onClick = onClick)
            .testTag("cmd_chip_${label.lowercase().replace("/", "_")}")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary)
            Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurface)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

internal class DslSyntaxTransformation(
    private val colors: SyntaxColors,
    private val errorLines: Set<Int>,
    private val overlapsByLine: Map<Int, OverlapIssue> = emptyMap()
) : VisualTransformation {

    private val directiveRegex = Regex("@(?:canvas|fps|theme|hand|font|version|scene|override)\\b")
    private val commandRegex = Regex("\\b(?:draw|chart|counter|text|callout|connect|wait|erase|camera|transition|sfx|row|col|grid|card|panel|shape|formula|animate|override)\\b")
    private val stringRegex = Regex("\"([^\"\\\\]|\\\\.)*\"")
    private val idRegex = Regex("#id:[A-Za-z0-9_\\-]+")
    private val numDurRegex = Regex("(?:\\+|-|@)?\\b\\d+(?:\\.\\d+)?(?:ms|s|%|x\\d*|px)?(?:\\.\\.\\d+(?:\\.\\d+)?(?:ms|s|%|x\\d*|px)?)?\\b|\\.\\.")
    private val propRegex = Regex("\\b[a-zA-Z_]+:")
    private val commentRegex = Regex("#(?![0-9a-fA-F]{3,8}\\b|id:).*$")

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val highlighted = buildAnnotatedString {
            append(raw)

            val lines = raw.split('\n')
            var lineStart = 0
            lines.forEachIndexed { idx, line ->
                val lineNum = idx + 1
                if (overlapsByLine.containsKey(lineNum) && line.isNotBlank()) {
                    addStyle(
                        SpanStyle(background = colors.overlapHighlightBg),
                        lineStart,
                        lineStart + line.length
                    )
                }
                lineStart += line.length + 1
            }

            directiveRegex.findAll(raw).forEach {
                addStyle(SpanStyle(color = colors.directive, fontWeight = FontWeight.SemiBold), it.range.first, it.range.last + 1)
            }
            commandRegex.findAll(raw).forEach {
                addStyle(SpanStyle(color = colors.command, fontWeight = FontWeight.SemiBold), it.range.first, it.range.last + 1)
            }
            propRegex.findAll(raw).forEach {
                addStyle(SpanStyle(color = colors.propertyKey), it.range.first, it.range.last + 1)
            }
            idRegex.findAll(raw).forEach {
                addStyle(SpanStyle(color = colors.idRef, fontWeight = FontWeight.Medium), it.range.first, it.range.last + 1)
            }
            numDurRegex.findAll(raw).forEach {
                addStyle(SpanStyle(color = colors.numberOrUnit), it.range.first, it.range.last + 1)
            }
            stringRegex.findAll(raw).forEach {
                addStyle(SpanStyle(color = colors.stringLiteral), it.range.first, it.range.last + 1)
            }

            var offset = 0
            lines.forEachIndexed { idx, line ->
                val lineNum = idx + 1
                commentRegex.find(line)?.let { m ->
                    addStyle(SpanStyle(color = colors.comment), offset + m.range.first, offset + m.range.last + 1)
                }
                val overlapIssue = overlapsByLine[lineNum]
                if (overlapIssue != null && line.isNotBlank()) {
                    overlapIssue.causeSpans.forEach { cs ->
                        val s = (offset + cs.lineOffsetStart).coerceIn(offset, offset + line.length)
                        val e = (offset + cs.lineOffsetEnd).coerceIn(s, offset + line.length)
                        if (e > s) {
                            addStyle(
                                SpanStyle(
                                    background = colors.overlapCauseBg,
                                    fontWeight = FontWeight.Bold,
                                    textDecoration = TextDecoration.Underline
                                ),
                                s,
                                e
                            )
                        }
                    }
                }
                if (lineNum in errorLines && line.isNotBlank()) {
                    addStyle(
                        SpanStyle(textDecoration = TextDecoration.Underline, color = colors.errorUnderline),
                        offset,
                        offset + line.length
                    )
                }
                offset += line.length + 1
            }
        }
        return TransformedText(highlighted, OffsetMapping.Identity)
    }
}

private fun lineStartOffset(text: String, oneBasedLine: Int): Int {
    if (oneBasedLine <= 1) return 0
    var curLine = 1
    for (i in text.indices) {
        if (text[i] == '\n') {
            curLine++
            if (curLine == oneBasedLine) return (i + 1).coerceAtMost(text.length)
        }
    }
    return text.length
}

private fun applyAutoIndentIfNewline(old: TextFieldValue, next: TextFieldValue): TextFieldValue {
    if (next.text.length != old.text.length + 1) return next
    val cursor = next.selection.start
    if (cursor <= 0 || cursor > next.text.length) return next
    if (next.text[cursor - 1] != '\n') return next

    val prevBreak = next.text.lastIndexOf('\n', startIndex = (cursor - 2).coerceAtLeast(0))
    val prevLine = next.text.substring(if (prevBreak < 0) 0 else prevBreak + 1, cursor - 1)
    val leadingSpaces = prevLine.takeWhile { it == ' ' || it == '\t' }
    val trimmed = prevLine.trim()
    val extraIndent = if (
        trimmed.startsWith("@scene") ||
        trimmed.startsWith("row") ||
        trimmed.startsWith("col") ||
        trimmed.startsWith("grid")
    ) {
        if (leadingSpaces.isEmpty()) "  " else ""
    } else ""
    val indent = leadingSpaces + extraIndent
    if (indent.isEmpty()) return next

    val updated = next.text.substring(0, cursor) + indent + next.text.substring(cursor)
    return TextFieldValue(updated, selection = TextRange(cursor + indent.length))
}

private fun computeDslSuggestions(text: String, cursor: Int): List<Pair<String, String>> {
    val safeCursor = cursor.coerceIn(0, text.length)
    val lineStart = text.lastIndexOf('\n', startIndex = (safeCursor - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
    val linePrefix = text.substring(lineStart, safeCursor)
    val trimmed = linePrefix.trimStart()

    return when {
        trimmed.startsWith("override") || trimmed.startsWith("@override") -> listOf(
            "icon_scale:0.5..2.0" to "icon_scale:0.5..2.0",
            "font_size:24..96" to "font_size:24..96",
            "speed:0.4..2.5" to "speed:0.4..2.5",
            "move:0.5..1.5" to "move:0.5..1.5",
            "zoom:0.7..2.2" to "zoom:0.7..2.2",
            "duration:0.4s..2.0s" to "duration:0.4s..2.0s",
            "in:0.4..2.0" to "in:0.4..2.0",
            "theme:dark_slate" to "theme:dark_slate",
            "color:#3B5BDB" to "color:#3B5BDB",
            "anim:pop" to "anim:pop",
            "ease:spring" to "ease:spring"
        )
        trimmed.startsWith("@font") -> listOf(
            "sans" to "sans",
            "serif" to "serif",
            "mono" to "mono",
            "hand" to "hand",
            "condensed" to "condensed"
        )
        trimmed.startsWith("@theme") -> listOf(
            "notebook_paper" to "notebook_paper",
            "notebook_dark" to "notebook_dark",
            "whiteboard_modern" to "whiteboard_modern",
            "dark_slate" to "dark_slate",
            "warm_paper" to "warm_paper",
            "chalkboard" to "chalkboard"
        )
        trimmed.startsWith("@") -> listOf(
            "@scene" to "@scene s1 | bg:#FAFAFA",
            "@override" to "@override icon_scale:0.6..1.8 speed:1.0x",
            "@font" to "@font hand",
            "@theme" to "@theme dark_slate",
            "@hand" to "@hand stylus"
        )
        trimmed.startsWith("transition") -> listOf(
            "push_left" to "push_left in 0.5s",
            "push_right" to "push_right in 0.5s",
            "wipe_left" to "wipe_left in 0.5s",
            "zoom_out" to "zoom_out in 0.6s",
            "sfx:whoosh" to "sfx:whoosh"
        )
        trimmed.startsWith("sfx") -> listOf(
            "whoosh" to "whoosh",
            "pop" to "pop",
            "chime" to "chime",
            "scribble" to "scribble",
            "swipe" to "swipe",
            "erase" to "erase"
        )
        trimmed.startsWith("text") -> listOf(
            "style:write" to "style:write",
            "style:highlight" to "style:highlight",
            "style:pop" to "style:pop",
            "hand:stylus" to "hand:stylus",
            "color:#0F172A" to "color:#0F172A",
            "in 1.2s" to "in 1.2s"
        )
        trimmed.startsWith("draw") || trimmed.startsWith("chart") || trimmed.startsWith("connect") -> listOf(
            "at (50%, 50%)" to "at (50%, 50%)",
            "scale:1.3" to "scale:1.3",
            "color:#3B5BDB" to "color:#3B5BDB",
            "hand:marker" to "hand:marker",
            "sfx:pop" to "sfx:pop",
            "dashed:true" to "dashed:true",
            "in 1.0s" to "in 1.0s"
        )
        trimmed.isEmpty() -> listOf(
            "draw icon:" to "draw icon:rocket at (50%, 50%) in 1.0s",
            "text \"...\"" to "text \"Key Point\" at (50%, 25%) style:write in 1.2s",
            "override ..." to "override icon_scale:0.5..2.0 font_size:24..96 speed:0.4..2.5 move:0.5..1.5 zoom:0.7..2.2",
            "sfx whoosh" to "sfx whoosh",
            "erase all" to "erase all in 0.6s",
            "transition" to "transition push_left in 0.5s"
        )
        else -> listOf(
            "at (50%, 50%)" to "at (50%, 50%)",
            "in 1.0s" to "in 1.0s",
            "color:#3B5BDB" to "color:#3B5BDB",
            "sfx:pop" to "sfx:pop",
            "ease:spring" to "ease:spring"
        )
    }
}

private fun insertSuggestionAtCursor(current: TextFieldValue, insert: String): TextFieldValue {
    val text = current.text
    val pos = current.selection.end.coerceIn(0, text.length)
    val needsLeadingSpace = pos > 0 && !text[pos - 1].isWhitespace()
    val payload = (if (needsLeadingSpace) " " else "") + insert + " "
    val nextText = text.substring(0, pos) + payload + text.substring(pos)
    return TextFieldValue(nextText, selection = TextRange((pos + payload.length).coerceAtMost(nextText.length)))
}


