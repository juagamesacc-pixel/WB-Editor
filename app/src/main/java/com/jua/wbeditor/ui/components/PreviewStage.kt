package com.jua.wbeditor.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jua.wbeditor.dsl.OpPayload
import com.jua.wbeditor.dsl.TimelineOp
import com.jua.wbeditor.render.BakedTimeline
import com.jua.wbeditor.render.CameraState
import com.jua.wbeditor.render.DeterministicFrameRenderer
import com.jua.wbeditor.render.Viewport
import com.jua.wbeditor.render.resolveSceneCameraState
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun PreviewStage(
    bakedTimeline: BakedTimeline,
    playheadNsFlow: StateFlow<Long>,
    isPlaying: Boolean,
    selectedOpId: String?,
    stageExpanded: Boolean,
    showGridOverlay: Boolean,
    onTogglePlay: () -> Unit,
    onSeekNs: (Long) -> Unit,
    onSelectAt: (Float, Float) -> Unit,
    onDragSelectedTo: (Float, Float) -> Unit,
    onBeginDrag: () -> Unit = {},
    onEndDrag: () -> Unit = {},
    onToggleExpanded: () -> Unit,
    onToggleGrid: () -> Unit,
    compactMode: Boolean = false,
    playbackSpeed: Float = 1.0f,
    loopScene: Boolean = false,
    audioMuted: Boolean = false,
    onCycleSpeed: () -> Unit = {},
    onToggleLoopScene: () -> Unit = {},
    onToggleMute: () -> Unit = {},
    onJumpToScene: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val renderer = remember(context) { DeterministicFrameRenderer(context) }
    val playheadNs by playheadNsFlow.collectAsStateWithLifecycle()
    val compiled = bakedTimeline.compiled
    val logicalW = compiled.logicalWidth.coerceAtLeast(1)
    val logicalH = compiled.logicalHeight.coerceAtLeast(1)
    val aspect = logicalW.toFloat() / logicalH.toFloat()
    val activeSceneIndex = remember(compiled, playheadNs) {
        compiled.sceneAt(playheadNs)?.index ?: 0
    }

    var stageSize by remember { mutableStateOf(IntSize(1, 1)) }
    var viewportZoom by remember { mutableFloatStateOf(1f) }
    var viewportPan by remember { mutableStateOf(Offset.Zero) }

    var dragLogicalCoords by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var snapGuideX by remember { mutableStateOf<Float?>(null) }
    var snapGuideY by remember { mutableStateOf<Float?>(null) }

    val selectedOp = remember(selectedOpId, compiled) {
        compiled.ops.firstOrNull { it.opId == selectedOpId }
    }

    val currentCompiled by rememberUpdatedState(compiled)
    val currentPlayheadNs by rememberUpdatedState(playheadNs)
    val currentSelectedOpId by rememberUpdatedState(selectedOpId)
    val currentOnSelectAt by rememberUpdatedState(onSelectAt)
    val currentOnDragSelectedTo by rememberUpdatedState(onDragSelectedTo)
    val currentOnBeginDrag by rememberUpdatedState(onBeginDrag)
    val currentOnEndDrag by rememberUpdatedState(onEndDrag)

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
                    .pointerInput(logicalW, logicalH) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val downPos = down.position
                            var totalMove = 0f
                            var wasMultiTouch = false
                            var draggingOp: TimelineOp? = null
                            var dragCurX = 0f
                            var dragCurY = 0f

                            fun currentCameraState(): CameraState {
                                val activeScene = currentCompiled.sceneAt(currentPlayheadNs)
                                return if (activeScene != null) {
                                    resolveSceneCameraState(currentCompiled, activeScene.index, currentPlayheadNs)
                                } else {
                                    CameraState(1f, logicalW * 0.5f, logicalH * 0.5f)
                                }
                            }

                            fun screenToLogical(pt: Offset): Pair<Float, Float> {
                                val w = stageSize.width.coerceAtLeast(1).toFloat()
                                val h = stageSize.height.coerceAtLeast(1).toFloat()
                                val ux = (pt.x - w * 0.5f - viewportPan.x) / viewportZoom + w * 0.5f
                                val uy = (pt.y - h * 0.5f - viewportPan.y) / viewportZoom + h * 0.5f
                                val baseLx = (ux / w) * logicalW
                                val baseLy = (uy / h) * logicalH
                                val cam = currentCameraState()
                                return ((baseLx - logicalW * 0.5f) / cam.zoom + cam.panX) to
                                    ((baseLy - logicalH * 0.5f) / cam.zoom + cam.panY)
                            }

                            fun findHitOp(lx: Float, ly: Float): TimelineOp? {
                                val activeScene = currentCompiled.sceneAt(currentPlayheadNs) ?: return null
                                val ops = currentCompiled.opsForScene(activeScene.index)
                                    .filter { it.payload !is OpPayload.Camera && it.payload !is OpPayload.Erase }
                                    .reversed()
                                return ops.firstOrNull { op ->
                                    val b = op.bounds
                                    val hw = maxOf(b.width * 0.55f, 48f)
                                    val hh = maxOf(b.height * 0.55f, 48f)
                                    lx in (b.cx - hw)..(b.cx + hw) && ly in (b.cy - hh)..(b.cy + hh)
                                }
                            }

                            val (startLx, startLy) = screenToLogical(downPos)

                            try {
                                do {
                                    val event = awaitPointerEvent()
                                    val pressedCount = event.changes.count { it.pressed }
                                    if (pressedCount >= 2) {
                                        wasMultiTouch = true
                                        if (draggingOp != null) {
                                            draggingOp = null
                                            currentOnEndDrag()
                                        }
                                        snapGuideX = null
                                        snapGuideY = null
                                        dragLogicalCoords = null

                                        val zoomDelta = event.calculateZoom()
                                        val panDelta = event.calculatePan()
                                        val nextZoom = (viewportZoom * zoomDelta).coerceIn(1f, 3.2f)
                                        val w = stageSize.width.coerceAtLeast(1).toFloat()
                                        val h = stageSize.height.coerceAtLeast(1).toFloat()
                                        val maxPanX = w * (nextZoom - 1f) * 0.5f
                                        val maxPanY = h * (nextZoom - 1f) * 0.5f
                                        viewportZoom = nextZoom
                                        viewportPan = if (nextZoom <= 1.02f) {
                                            Offset.Zero
                                        } else {
                                            Offset(
                                                x = (viewportPan.x + panDelta.x).coerceIn(-maxPanX, maxPanX),
                                                y = (viewportPan.y + panDelta.y).coerceIn(-maxPanY, maxPanY)
                                            )
                                        }
                                        event.changes.forEach { it.consume() }
                                    } else if (!wasMultiTouch && pressedCount == 1) {
                                        val ch = event.changes.first()
                                        val delta = ch.positionChange()
                                        totalMove += delta.getDistance()

                                        if (draggingOp == null && totalMove > viewConfiguration.touchSlop) {
                                            val hit = findHitOp(startLx, startLy)
                                                ?: currentSelectedOpId?.let { id ->
                                                    currentCompiled.ops.firstOrNull { it.opId == id }
                                                }
                                            if (hit != null) {
                                                draggingOp = hit
                                                dragCurX = hit.bounds.cx
                                                dragCurY = hit.bounds.cy
                                                currentOnBeginDrag()
                                                currentOnSelectAt(startLx, startLy)
                                            }
                                        }

                                        val activeOp = draggingOp
                                        if (activeOp != null) {
                                            ch.consume()
                                            val w = stageSize.width.coerceAtLeast(1).toFloat()
                                            val h = stageSize.height.coerceAtLeast(1).toFloat()
                                            val cam = currentCameraState()
                                            val dxLog = (delta.x / (w * viewportZoom * cam.zoom)) * logicalW
                                            val dyLog = (delta.y / (h * viewportZoom * cam.zoom)) * logicalH
                                            dragCurX = (dragCurX + dxLog).coerceIn(60f, logicalW - 60f)
                                            dragCurY = (dragCurY + dyLog).coerceIn(60f, logicalH - 60f)

                                            // Magnetic Snap Guides (center, rule of thirds, sibling centers)
                                            val snapThresh = 22f
                                            val activeScene = currentCompiled.sceneAt(currentPlayheadNs)
                                            val siblings = if (activeScene != null) {
                                                currentCompiled.opsForScene(activeScene.index).filter { it.opId != activeOp.opId }
                                            } else emptyList()

                                            val xAnchors = buildList {
                                                add(logicalW * 0.5f)
                                                add(logicalW / 3f)
                                                add(logicalW * 2f / 3f)
                                                siblings.forEach { add(it.bounds.cx) }
                                            }
                                            val yAnchors = buildList {
                                                add(logicalH * 0.5f)
                                                add(logicalH / 3f)
                                                add(logicalH * 2f / 3f)
                                                siblings.forEach { add(it.bounds.cy) }
                                            }

                                            val nearX = xAnchors.minByOrNull { abs(it - dragCurX) }
                                                ?.takeIf { abs(it - dragCurX) <= snapThresh }
                                            val nearY = yAnchors.minByOrNull { abs(it - dragCurY) }
                                                ?.takeIf { abs(it - dragCurY) <= snapThresh }

                                            val snappedX = nearX ?: dragCurX
                                            val snappedY = nearY ?: dragCurY
                                            snapGuideX = nearX
                                            snapGuideY = nearY
                                            dragLogicalCoords = snappedX.roundToInt() to snappedY.roundToInt()
                                            currentOnDragSelectedTo(snappedX, snappedY)
                                        } else if (viewportZoom > 1.02f && totalMove > viewConfiguration.touchSlop) {
                                            // 1-finger pan when zoomed in and not dragging an element
                                            ch.consume()
                                            val w = stageSize.width.coerceAtLeast(1).toFloat()
                                            val h = stageSize.height.coerceAtLeast(1).toFloat()
                                            val maxPanX = w * (viewportZoom - 1f) * 0.5f
                                            val maxPanY = h * (viewportZoom - 1f) * 0.5f
                                            viewportPan = Offset(
                                                x = (viewportPan.x + delta.x).coerceIn(-maxPanX, maxPanX),
                                                y = (viewportPan.y + delta.y).coerceIn(-maxPanY, maxPanY)
                                            )
                                        }
                                    }
                                } while (event.changes.any { it.pressed })

                                if (!wasMultiTouch && totalMove <= viewConfiguration.touchSlop) {
                                    currentOnSelectAt(startLx, startLy)
                                }
                            } finally {
                                if (draggingOp != null) {
                                    currentOnEndDrag()
                                }
                                dragLogicalCoords = null
                                snapGuideX = null
                                snapGuideY = null
                            }
                        }
                    }
                    .testTag("preview_canvas")
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = viewportZoom
                            scaleY = viewportZoom
                            translationX = viewportPan.x
                            translationY = viewportPan.y
                        }
                ) {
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

                    // Active magnetic snap guides while dragging (transformed through active @camera)
                    val sx = snapGuideX
                    val sy = snapGuideY
                    if (sx != null || sy != null) {
                        val activeScene = compiled.sceneAt(playheadNs)
                        val cam = if (activeScene != null) {
                            resolveSceneCameraState(compiled, activeScene.index, playheadNs)
                        } else {
                            CameraState(1f, logicalW * 0.5f, logicalH * 0.5f)
                        }
                        if (sx != null) {
                            val camX = (sx - cam.panX) * cam.zoom + logicalW * 0.5f
                            val px = (camX / logicalW) * size.width
                            drawLine(
                                color = Color(0xFF06B6D4),
                                start = Offset(px, 0f),
                                end = Offset(px, size.height),
                                strokeWidth = 2f / viewportZoom,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                            )
                        }
                        if (sy != null) {
                            val camY = (sy - cam.panY) * cam.zoom + logicalH * 0.5f
                            val py = (camY / logicalH) * size.height
                            drawLine(
                                color = Color(0xFF06B6D4),
                                start = Offset(0f, py),
                                end = Offset(size.width, py),
                                strokeWidth = 2f / viewportZoom,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                            )
                        }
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
                            text = "#${selectedOp.opId} · Drag or edit below",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                // Zoom reset pill when pinched > 1.0x
                if (viewportZoom > 1.02f && !isTinyViewport) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .clip(MaterialTheme.shapes.small)
                            .clickable {
                                viewportZoom = 1f
                                viewportPan = Offset.Zero
                            }
                            .testTag("reset_stage_zoom_button"),
                        color = Color(0xCC0F1115),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = String.format(Locale.US, "%.1fx", viewportZoom),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White
                            )
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = "Reset viewport zoom",
                                tint = Color.White,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }

        // Scene Jump Chips (when multiple scenes exist & not in IME compact mode)
        if (!compactMode && compiled.scenes.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                compiled.scenes.forEachIndexed { idx, scene ->
                    val isCurrent = idx == activeSceneIndex
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.extraSmall)
                            .clickable { onJumpToScene(idx) }
                            .testTag("scene_jump_chip_$idx")
                    ) {
                        Text(
                            text = "S${idx + 1} · ${scene.id}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        // Transport Scrubber Bar + Speed/Loop/Audio controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compactMode) 38.dp else 48.dp)
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { onSeekNs(0L) },
                modifier = Modifier
                    .width(if (compactMode) 34.dp else 40.dp)
                    .height(if (compactMode) 36.dp else 48.dp)
                    .testTag("rewind_button")
            ) {
                Icon(Icons.Filled.SkipPrevious, contentDescription = "Rewind to start", modifier = Modifier.size(if (compactMode) 17.dp else 20.dp))
            }

            IconButton(
                onClick = onTogglePlay,
                modifier = Modifier
                    .width(if (compactMode) 36.dp else 44.dp)
                    .height(if (compactMode) 36.dp else 48.dp)
                    .testTag("play_pause_button")
            ) {
                Box(
                    modifier = Modifier
                        .size(if (compactMode) 28.dp else 34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "Pause preview" else "Play preview",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(if (compactMode) 15.dp else 18.dp)
                    )
                }
            }

            Spacer(Modifier.width(4.dp))

            val totalMs = (compiled.totalDurationNs / 1_000_000L).coerceAtLeast(1L)
            val currentMs = (playheadNs / 1_000_000L).coerceIn(0L, totalMs)
            val fraction = currentMs.toFloat() / totalMs.toFloat()

            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Slider(
                    value = fraction,
                    onValueChange = { f -> onSeekNs((f * compiled.totalDurationNs).toLong()) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("timeline_scrubber"),
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.tertiary,
                        activeTrackColor = MaterialTheme.colorScheme.primary
                    )
                )
                // Subtle scene boundary tick dots along track
                if (compiled.scenes.size > 1 && compiled.totalDurationNs > 0L) {
                    Canvas(modifier = Modifier.fillMaxWidth().height(10.dp).padding(horizontal = 10.dp)) {
                        for (i in 1 until compiled.scenes.size) {
                            val fx = (compiled.scenes[i].startNs.toFloat() / compiled.totalDurationNs.toFloat()).coerceIn(0f, 1f)
                            drawCircle(
                                color = Color(0xAA94A3B8),
                                radius = 2.5f,
                                center = Offset(size.width * fx, size.height * 0.5f)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.width(4.dp))

            Text(
                text = "${formatSec(currentMs)}/${formatSec(totalMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!compactMode) {
                // Playback Speed toggle pill (0.5x -> 1x -> 1.5x -> 2x)
                Surface(
                    shape = MaterialTheme.shapes.extraSmall,
                    color = if (playbackSpeed != 1f) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .heightIn(min = 34.dp)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .clickable(onClick = onCycleSpeed)
                        .testTag("speed_cycle_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        val speedStr = if (playbackSpeed % 1f == 0f) "${playbackSpeed.toInt()}x" else "${playbackSpeed}x"
                        Text(
                            text = speedStr,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (playbackSpeed != 1f) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                }

                IconButton(
                    onClick = onToggleLoopScene,
                    modifier = Modifier.width(36.dp).height(48.dp).testTag("loop_scene_button")
                ) {
                    Icon(
                        imageVector = if (loopScene) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                        contentDescription = if (loopScene) "Looping active scene" else "Loop active scene",
                        tint = if (loopScene) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(
                    onClick = onToggleMute,
                    modifier = Modifier.width(36.dp).height(48.dp).testTag("mute_audio_button")
                ) {
                    Icon(
                        imageVector = if (audioMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = if (audioMuted) "Unmute SFX and music" else "Mute SFX and music",
                        tint = if (audioMuted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            IconButton(
                onClick = onToggleGrid,
                modifier = Modifier
                    .width(if (compactMode) 34.dp else 36.dp)
                    .height(if (compactMode) 36.dp else 48.dp)
                    .testTag("grid_toggle_button")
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
                modifier = Modifier
                    .width(if (compactMode) 34.dp else 36.dp)
                    .height(if (compactMode) 36.dp else 48.dp)
                    .testTag("expand_stage_button")
            ) {
                Icon(
                    imageVector = if (stageExpanded) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                    contentDescription = if (stageExpanded) "Shrink preview" else "Expand preview",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

private fun formatSec(ms: Long): String = String.format(Locale.US, "%.1fs", ms / 1000f)
