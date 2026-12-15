package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.render.BakedTimeline
import com.example.render.DeterministicFrameRenderer
import com.example.render.Viewport
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun PreviewStage(
    bakedTimeline: BakedTimeline,
    playheadNs: Long,
    isPlaying: Boolean,
    selectedOpId: String?,
    stageExpanded: Boolean,
    showGridOverlay: Boolean,
    onTogglePlay: () -> Unit,
    onSeekNs: (Long) -> Unit,
    onSelectAt: (Float, Float) -> Unit,
    onDragSelectedTo: (Float, Float) -> Unit,
    onToggleExpanded: () -> Unit,
    onToggleGrid: () -> Unit,
    compactMode: Boolean = false,
    modifier: Modifier = Modifier
) {
    val renderer = remember { DeterministicFrameRenderer() }
    val compiled = bakedTimeline.compiled
    val logicalW = compiled.logicalWidth.coerceAtLeast(1)
    val logicalH = compiled.logicalHeight.coerceAtLeast(1)
    val aspect = logicalW.toFloat() / logicalH.toFloat()

    var stageSize by remember { mutableStateOf(IntSize(1, 1)) }
    var dragLogicalCoords by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    val selectedOp = remember(selectedOpId, compiled) {
        compiled.ops.firstOrNull { it.opId == selectedOpId }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
    ) {
        // Stage Viewport
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(MaterialTheme.colorScheme.background)
                .padding(
                    horizontal = if (compactMode) 6.dp else 10.dp,
                    vertical = if (compactMode) 2.dp else 6.dp
                ),
            contentAlignment = Alignment.Center
        ) {
            val isTinyViewport = compactMode || maxHeight < 110.dp
            val containerRatio = maxWidth.value / maxHeight.value.coerceAtLeast(1f)
            val frameModifier = if (containerRatio > aspect) {
                Modifier.fillMaxHeight().aspectRatio(aspect)
            } else {
                Modifier.fillMaxWidth().aspectRatio(aspect)
            }

            Box(
                modifier = frameModifier
                    .clip(MaterialTheme.shapes.small)
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                    .onSizeChanged { stageSize = it }
                    .pointerInput(logicalW, logicalH, stageSize) {
                        detectTapGestures { offset ->
                            val lx = (offset.x / stageSize.width.coerceAtLeast(1)) * logicalW
                            val ly = (offset.y / stageSize.height.coerceAtLeast(1)) * logicalH
                            onSelectAt(lx, ly)
                        }
                    }
                    .pointerInput(selectedOpId, logicalW, logicalH, stageSize) {
                        detectDragGestures(
                            onDragStart = { startOffset ->
                                val lx = (startOffset.x / stageSize.width.coerceAtLeast(1)) * logicalW
                                val ly = (startOffset.y / stageSize.height.coerceAtLeast(1)) * logicalH
                                onSelectAt(lx, ly)
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val op = selectedOp ?: return@detectDragGestures
                                val dxLogical = (dragAmount.x / stageSize.width.coerceAtLeast(1)) * logicalW
                                val dyLogical = (dragAmount.y / stageSize.height.coerceAtLeast(1)) * logicalH
                                val nx = (op.bounds.cx + dxLogical).coerceIn(60f, logicalW - 60f)
                                val ny = (op.bounds.cy + dyLogical).coerceIn(60f, logicalH - 60f)
                                dragLogicalCoords = nx.roundToInt() to ny.roundToInt()
                                onDragSelectedTo(nx, ny)
                            },
                            onDragEnd = { dragLogicalCoords = null },
                            onDragCancel = { dragLogicalCoords = null }
                        )
                    }
                    .testTag("preview_canvas")
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val vp = Viewport(size.width.roundToInt(), size.height.roundToInt())
                    drawIntoCanvas { canvas ->
                        renderer.render(
                            canvas = canvas.nativeCanvas,
                            timeline = bakedTimeline,
                            timeNs = playheadNs,
                            viewport = vp,
                            selectedOpId = selectedOpId
                        )
                    }

                    if (showGridOverlay) {
                        val gridColor = Color(0x405B7CFA)
                        drawLine(gridColor, Offset(size.width / 3f, 0f), Offset(size.width / 3f, size.height), 1f)
                        drawLine(gridColor, Offset(size.width * 2f / 3f, 0f), Offset(size.width * 2f / 3f, size.height), 1f)
                        drawLine(gridColor, Offset(0f, size.height / 3f), Offset(size.width, size.height / 3f), 1f)
                        drawLine(gridColor, Offset(0f, size.height * 2f / 3f), Offset(size.width, size.height * 2f / 3f), 1f)
                    }
                }

                // Live coordinate badge while dragging
                val activeDrag = dragLogicalCoords
                if (activeDrag != null) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(if (isTinyViewport) 4.dp else 8.dp),
                        color = Color(0xCC0F1115),
                        shape = MaterialTheme.shapes.extraSmall
                    ) {
                        Text(
                            text = "at (${activeDrag.first}, ${activeDrag.second})",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                } else if (selectedOp != null && !isTinyViewport) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                        shape = MaterialTheme.shapes.extraSmall
                    ) {
                        Text(
                            text = "#${selectedOp.opId} · Drag to move",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                if (compiled.hasEstimatedVoice && !isTinyViewport) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                        color = Color(0xAA0F1115),
                        shape = MaterialTheme.shapes.extraSmall
                    ) {
                        Text(
                            text = "Voice timing est.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFFBBF24),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }

        // Compact Transport Scrubber Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compactMode) 34.dp else 44.dp)
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { onSeekNs(0L) },
                modifier = Modifier.size(if (compactMode) 30.dp else 38.dp).testTag("rewind_button")
            ) {
                Icon(Icons.Filled.SkipPrevious, contentDescription = "Rewind to start", modifier = Modifier.size(if (compactMode) 17.dp else 20.dp))
            }

            IconButton(
                onClick = onTogglePlay,
                modifier = Modifier
                    .size(if (compactMode) 28.dp else 34.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .testTag("play_pause_button")
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "Pause preview" else "Play preview",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(if (compactMode) 15.dp else 18.dp)
                )
            }

            Spacer(Modifier.width(8.dp))

            val totalMs = (compiled.totalDurationNs / 1_000_000L).coerceAtLeast(1L)
            val currentMs = (playheadNs / 1_000_000L).coerceIn(0L, totalMs)
            val fraction = currentMs.toFloat() / totalMs.toFloat()

            Slider(
                value = fraction,
                onValueChange = { f -> onSeekNs((f * compiled.totalDurationNs).toLong()) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("timeline_scrubber"),
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.tertiary,
                    activeTrackColor = MaterialTheme.colorScheme.primary
                )
            )

            Spacer(Modifier.width(6.dp))

            Text(
                text = "${formatSec(currentMs)}/${formatSec(totalMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            IconButton(
                onClick = onToggleGrid,
                modifier = Modifier.size(36.dp).testTag("grid_toggle_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.GridOn,
                    contentDescription = "Toggle grid guides",
                    tint = if (showGridOverlay) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }

            IconButton(
                onClick = onToggleExpanded,
                modifier = Modifier.size(36.dp).testTag("expand_stage_button")
            ) {
                Icon(
                    imageVector = if (stageExpanded) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                    contentDescription = if (stageExpanded) "Shrink preview" else "Expand preview",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

private fun formatSec(ms: Long): String = String.format(Locale.US, "%.1fs", ms / 1000f)
