package com.jua.wbeditor.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.util.LruCache
import androidx.core.content.res.ResourcesCompat
import com.jua.wbeditor.R
import com.jua.wbeditor.dsl.BoardPattern
import com.jua.wbeditor.dsl.ChartKind
import com.jua.wbeditor.dsl.CompiledTimeline
import com.jua.wbeditor.dsl.CursorStyle
import com.jua.wbeditor.dsl.EasingType
import com.jua.wbeditor.dsl.FormulaNode
import com.jua.wbeditor.dsl.IconLayoutMetrics
import com.jua.wbeditor.dsl.MaterialKind
import com.jua.wbeditor.dsl.OpPayload
import com.jua.wbeditor.dsl.RichTextParser
import com.jua.wbeditor.dsl.SceneIR
import com.jua.wbeditor.dsl.ShadowStyle
import com.jua.wbeditor.dsl.ShapeKind
import com.jua.wbeditor.dsl.SvgFillMode
import com.jua.wbeditor.dsl.TextAnimStyle
import com.jua.wbeditor.dsl.TimelineOp
import com.jua.wbeditor.dsl.TransitionKind
import com.jua.wbeditor.svg.BakedSvg
import com.jua.wbeditor.svg.SvgDrawKind
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class Viewport(val widthPx: Int, val heightPx: Int)

data class CameraState(
    val zoom: Float,
    val panX: Float,
    val panY: Float,
    val tiltXDeg: Float = 0f,
    val tiltYDeg: Float = 0f,
    val rollDeg: Float = 0f,
    val drift: Float = 0f
)

fun resolveSceneCameraState(
    compiled: CompiledTimeline,
    sceneIndex: Int,
    timeNs: Long
): CameraState {
    val logW = compiled.logicalWidth.toFloat().coerceAtLeast(1f)
    val logH = compiled.logicalHeight.toFloat().coerceAtLeast(1f)
    val motionScale = (compiled.overrideSpec.movement?.apply(1.0f) ?: 1.0f).coerceIn(0f, 3.5f)
    var camZoom = 1.0f
    var camPanX = logW * 0.5f
    var camPanY = logH * 0.5f
    var camTiltX = 0f
    var camTiltY = 0f
    var camRoll = 0f
    var camDrift = 0f
    val sceneOps = compiled.opsForScene(sceneIndex)
    for (op in sceneOps) {
        val payload = op.payload
        if (payload is OpPayload.Camera && timeNs >= op.startNs) {
            val rawT = ((timeNs - op.startNs).toFloat() / (op.endNs - op.startNs).coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            val eased = op.easing.apply(rawT)
            val scaledZoomTarget = 1.0f + (payload.targetZoom - 1.0f) * motionScale
            val scaledPanXTarget = logW * 0.5f + (payload.targetPanX - logW * 0.5f) * motionScale
            val scaledPanYTarget = logH * 0.5f + (payload.targetPanY - logH * 0.5f) * motionScale
            camZoom += (scaledZoomTarget - camZoom) * eased
            camPanX += (scaledPanXTarget - camPanX) * eased
            camPanY += (scaledPanYTarget - camPanY) * eased
            camTiltX += (payload.targetTiltXDeg - camTiltX) * eased
            camTiltY += (payload.targetTiltYDeg - camTiltY) * eased
            camRoll += (payload.targetRollDeg - camRoll) * eased
            camDrift += (payload.targetDrift - camDrift) * eased
        }
    }
    if (camDrift > 0.005f) {
        val sec = timeNs / 1_000_000_000.0
        camPanX += (sin(sec * 0.9) * 14.0 * camDrift).toFloat()
        camPanY += (cos(sec * 0.7) * 10.0 * camDrift).toFloat()
    }
    return CameraState(camZoom.coerceAtLeast(0.05f), camPanX, camPanY, camTiltX, camTiltY, camRoll, camDrift)
}

data class BakedTimeline(
    val compiled: CompiledTimeline,
    val svgs: Map<String, BakedSvg>,
    val images: Map<String, Bitmap> = emptyMap()
)

data class TextCacheKey(
    val text: String,
    val size: Float,
    val maxW: Int,
    val alignCenter: Boolean,
    val fontName: String = "sans"
)

class RenderScratchpad {
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    val layerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF5B7CFA.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }
    val scratchPath = Path()
    val measurePath = Path()
    val pathMeasure = PathMeasure()
    val matrix = Matrix()
    val rectF = RectF()
    val srcRect = Rect()
    val pos = FloatArray(2)
    val tan = FloatArray(2)
    val handDrawer = HandCursorDrawer()
    val textCache = LruCache<TextCacheKey, StaticLayout>(128)
    val bakedTextCache = LruCache<TextCacheKey, BakedTextLayout>(64)
}

interface FrameRenderer {
    fun render(
        canvas: Canvas,
        timeline: BakedTimeline,
        timeNs: Long,
        viewport: Viewport,
        selectedOpId: String? = null
    )
}

class DeterministicFrameRenderer(
    private val context: Context? = null
) : FrameRenderer {

    private val scratch = RenderScratchpad()
    private val appContext = context?.applicationContext

    private val chartPalette = intArrayOf(
        0xFF3B5BDB.toInt(),
        0xFF0284C7.toInt(),
        0xFFE03131.toInt(),
        0xFF15803D.toInt(),
        0xFFD97706.toInt(),
        0xFF7C3AED.toInt()
    )

    override fun render(
        canvas: Canvas,
        timeline: BakedTimeline,
        timeNs: Long,
        viewport: Viewport,
        selectedOpId: String?
    ) {
        val compiled = timeline.compiled
        if (viewport.widthPx <= 0 || viewport.heightPx <= 0) return
        val scene = compiled.sceneAt(timeNs) ?: return

        scratch.textPaint.typeface = resolveTypeface(compiled.fontName, bold = true)
        scratch.labelPaint.typeface = resolveTypeface(compiled.fontName, bold = false)

        val logW = compiled.logicalWidth.toFloat().coerceAtLeast(1f)
        val logH = compiled.logicalHeight.toFloat().coerceAtLeast(1f)
        val scaleX = viewport.widthPx / logW
        val scaleY = viewport.heightPx / logH
        val uniformScale = min(scaleX, scaleY)
        val offsetX = (viewport.widthPx - logW * uniformScale) * 0.5f
        val offsetY = (viewport.heightPx - logH * uniformScale) * 0.5f

        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(uniformScale, uniformScale)
        canvas.clipRect(0f, 0f, logW, logH)

        // Check if we are inside a scene-end transition into the next scene
        val sceneIdx = scene.index
        val nextScene = compiled.scenes.getOrNull(sceneIdx + 1)
        val transDur = scene.transitionDurationNs
        val inTransition = nextScene != null &&
            scene.transitionKind != TransitionKind.NONE &&
            transDur > 0L &&
            timeNs >= (scene.endNs - transDur)

        if (inTransition && nextScene != null) {
            val rawT = ((timeNs - (scene.endNs - transDur)).toFloat() / transDur.toFloat()).coerceIn(0f, 1f)
            val easedT = EasingType.CUBIC_IN_OUT.apply(rawT)
            renderSceneTransition(
                canvas = canvas,
                timeline = timeline,
                outgoing = scene,
                incoming = nextScene,
                timeNs = timeNs,
                kind = scene.transitionKind,
                progress = easedT,
                logW = logW,
                logH = logH,
                viewportScale = uniformScale,
                selectedOpId = selectedOpId
            )
        } else {
            renderSceneContent(canvas, timeline, scene, timeNs, logW, logH, uniformScale, selectedOpId)
        }

        canvas.restore()
    }

    private fun resolveTypeface(fontName: String, bold: Boolean): Typeface {
        val style = if (bold) Typeface.BOLD else Typeface.NORMAL
        return when (fontName.lowercase(Locale.US)) {
            "serif" -> Typeface.create(Typeface.SERIF, style)
            "mono", "monospace", "code" -> {
                val base = loadBundledFont(R.font.jetbrains_mono) ?: Typeface.MONOSPACE
                Typeface.create(base, style)
            }
            "hand", "cursive", "script" -> Typeface.create("cursive", style)
            "condensed", "narrow" -> Typeface.create("sans-serif-condensed", style)
            "inter" -> {
                val base = loadBundledFont(R.font.inter) ?: Typeface.SANS_SERIF
                Typeface.create(base, style)
            }
            else -> {
                val base = loadBundledFont(R.font.plus_jakarta_sans) ?: Typeface.SANS_SERIF
                Typeface.create(base, style)
            }
        }
    }

    private fun loadBundledFont(resId: Int): Typeface? {
        val ctx = appContext ?: return null
        return bundledFontCache.getOrPut(resId) {
            try {
                ResourcesCompat.getFont(ctx, resId)
            } catch (_: Exception) {
                null
            }
        }
    }

    companion object {
        private val bundledFontCache = java.util.concurrent.ConcurrentHashMap<Int, Typeface?>()
    }

    private fun renderSceneTransition(
        canvas: Canvas,
        timeline: BakedTimeline,
        outgoing: SceneIR,
        incoming: SceneIR,
        timeNs: Long,
        kind: TransitionKind,
        progress: Float,
        logW: Float,
        logH: Float,
        viewportScale: Float,
        selectedOpId: String?
    ) {
        val incomingTimeNs = incoming.startNs
        when (kind) {
            TransitionKind.WIPE_LEFT -> {
                renderSceneContent(canvas, timeline, outgoing, timeNs, logW, logH, viewportScale, selectedOpId)
                val splitX = logW * (1f - progress)
                canvas.save()
                canvas.clipRect(splitX, 0f, logW, logH)
                renderSceneContent(canvas, timeline, incoming, incomingTimeNs, logW, logH, viewportScale, null)
                canvas.restore()
            }
            TransitionKind.WIPE_RIGHT -> {
                renderSceneContent(canvas, timeline, outgoing, timeNs, logW, logH, viewportScale, selectedOpId)
                val splitX = logW * progress
                canvas.save()
                canvas.clipRect(0f, 0f, splitX, logH)
                renderSceneContent(canvas, timeline, incoming, incomingTimeNs, logW, logH, viewportScale, null)
                canvas.restore()
            }
            TransitionKind.WIPE_UP -> {
                renderSceneContent(canvas, timeline, outgoing, timeNs, logW, logH, viewportScale, selectedOpId)
                val splitY = logH * (1f - progress)
                canvas.save()
                canvas.clipRect(0f, splitY, logW, logH)
                renderSceneContent(canvas, timeline, incoming, incomingTimeNs, logW, logH, viewportScale, null)
                canvas.restore()
            }
            TransitionKind.WIPE_DOWN -> {
                renderSceneContent(canvas, timeline, outgoing, timeNs, logW, logH, viewportScale, selectedOpId)
                val splitY = logH * progress
                canvas.save()
                canvas.clipRect(0f, 0f, logW, splitY)
                renderSceneContent(canvas, timeline, incoming, incomingTimeNs, logW, logH, viewportScale, null)
                canvas.restore()
            }
            TransitionKind.PUSH_LEFT -> {
                canvas.save()
                canvas.translate(-logW * progress, 0f)
                renderSceneContent(canvas, timeline, outgoing, timeNs, logW, logH, viewportScale, selectedOpId)
                canvas.restore()

                canvas.save()
                canvas.translate(logW * (1f - progress), 0f)
                renderSceneContent(canvas, timeline, incoming, incomingTimeNs, logW, logH, viewportScale, null)
                canvas.restore()
            }
            TransitionKind.PUSH_RIGHT -> {
                canvas.save()
                canvas.translate(logW * progress, 0f)
                renderSceneContent(canvas, timeline, outgoing, timeNs, logW, logH, viewportScale, selectedOpId)
                canvas.restore()

                canvas.save()
                canvas.translate(-logW * (1f - progress), 0f)
                renderSceneContent(canvas, timeline, incoming, incomingTimeNs, logW, logH, viewportScale, null)
                canvas.restore()
            }
            TransitionKind.PUSH_UP -> {
                canvas.save()
                canvas.translate(0f, -logH * progress)
                renderSceneContent(canvas, timeline, outgoing, timeNs, logW, logH, viewportScale, selectedOpId)
                canvas.restore()

                canvas.save()
                canvas.translate(0f, logH * (1f - progress))
                renderSceneContent(canvas, timeline, incoming, incomingTimeNs, logW, logH, viewportScale, null)
                canvas.restore()
            }
            TransitionKind.PUSH_DOWN -> {
                canvas.save()
                canvas.translate(0f, logH * progress)
                renderSceneContent(canvas, timeline, outgoing, timeNs, logW, logH, viewportScale, selectedOpId)
                canvas.restore()

                canvas.save()
                canvas.translate(0f, -logH * (1f - progress))
                renderSceneContent(canvas, timeline, incoming, incomingTimeNs, logW, logH, viewportScale, null)
                canvas.restore()
            }
            TransitionKind.ZOOM_IN -> {
                val outScale = lerp(1f, 1.18f, progress)
                canvas.save()
                canvas.translate(logW * 0.5f, logH * 0.5f)
                canvas.scale(outScale, outScale)
                canvas.translate(-logW * 0.5f, -logH * 0.5f)
                renderSceneContent(canvas, timeline, outgoing, timeNs, logW, logH, viewportScale * outScale, selectedOpId)
                canvas.restore()

                val inAlpha = (255 * progress).roundToInt().coerceIn(0, 255)
                if (inAlpha > 2) {
                    val inScale = lerp(0.84f, 1.0f, progress)
                    scratch.layerPaint.alpha = inAlpha
                    canvas.saveLayer(0f, 0f, logW, logH, scratch.layerPaint)
                    canvas.translate(logW * 0.5f, logH * 0.5f)
                    canvas.scale(inScale, inScale)
                    canvas.translate(-logW * 0.5f, -logH * 0.5f)
                    renderSceneContent(canvas, timeline, incoming, incomingTimeNs, logW, logH, viewportScale * inScale, null)
                    canvas.restore()
                }
            }
            TransitionKind.IRIS -> {
                renderSceneContent(canvas, timeline, outgoing, timeNs, logW, logH, viewportScale, selectedOpId)
                val maxR = kotlin.math.hypot(logW * 0.5f, logH * 0.5f)
                val r = maxR * progress
                if (r > 1f) {
                    scratch.scratchPath.rewind()
                    scratch.scratchPath.addCircle(logW * 0.5f, logH * 0.5f, r, Path.Direction.CW)
                    canvas.save()
                    canvas.clipPath(scratch.scratchPath)
                    renderSceneContent(canvas, timeline, incoming, incomingTimeNs, logW, logH, viewportScale, null)
                    canvas.restore()
                }
            }
            TransitionKind.ZOOM_OUT -> {
                val outScale = lerp(1f, 0.84f, progress)
                canvas.save()
                canvas.translate(logW * 0.5f, logH * 0.5f)
                canvas.scale(outScale, outScale)
                canvas.translate(-logW * 0.5f, -logH * 0.5f)
                renderSceneContent(canvas, timeline, outgoing, timeNs, logW, logH, viewportScale * outScale, selectedOpId)
                canvas.restore()

                val inAlpha = (255 * progress).roundToInt().coerceIn(0, 255)
                if (inAlpha > 2) {
                    val inScale = lerp(1.08f, 1.0f, progress)
                    scratch.layerPaint.alpha = inAlpha
                    canvas.saveLayer(0f, 0f, logW, logH, scratch.layerPaint)
                    canvas.translate(logW * 0.5f, logH * 0.5f)
                    canvas.scale(inScale, inScale)
                    canvas.translate(-logW * 0.5f, -logH * 0.5f)
                    renderSceneContent(canvas, timeline, incoming, incomingTimeNs, logW, logH, viewportScale * inScale, null)
                    canvas.restore()
                }
            }
            TransitionKind.FADE -> {
                renderSceneContent(canvas, timeline, outgoing, timeNs, logW, logH, viewportScale, selectedOpId)
                val inAlpha = (255 * progress).roundToInt().coerceIn(0, 255)
                if (inAlpha > 2) {
                    scratch.layerPaint.alpha = inAlpha
                    canvas.saveLayer(0f, 0f, logW, logH, scratch.layerPaint)
                    renderSceneContent(canvas, timeline, incoming, incomingTimeNs, logW, logH, viewportScale, null)
                    canvas.restore()
                }
            }
            TransitionKind.NONE -> {
                renderSceneContent(canvas, timeline, outgoing, timeNs, logW, logH, viewportScale, selectedOpId)
            }
        }
    }

    private fun renderSceneContent(
        canvas: Canvas,
        timeline: BakedTimeline,
        scene: SceneIR,
        timeNs: Long,
        logW: Float,
        logH: Float,
        viewportScale: Float,
        selectedOpId: String?
    ) {
        // Tactile board/notebook surface with procedural grain, dot-grid/grid pattern, and subtle vignette
        MaterialEffects.drawBoardSurface(canvas, scene, logW, logH, scratch.fillPaint, scratch.strokePaint)

        val sceneOps = timeline.compiled.opsForScene(scene.index)

        // Resolve virtual 2D camera state at timeNs
        val cam = resolveSceneCameraState(timeline.compiled, scene.index, timeNs)
        val camZoom = cam.zoom
        val camPanX = cam.panX
        val camPanY = cam.panY

        canvas.save()
        canvas.translate(logW * 0.5f, logH * 0.5f)
        if (kotlin.math.abs(cam.tiltXDeg) > 0.05f || kotlin.math.abs(cam.tiltYDeg) > 0.05f || kotlin.math.abs(cam.rollDeg) > 0.05f) {
            val cam3d = Camera()
            cam3d.save()
            cam3d.setLocation(0f, 0f, -24f)
            cam3d.rotateX(cam.tiltXDeg)
            cam3d.rotateY(cam.tiltYDeg)
            cam3d.rotateZ(cam.rollDeg)
            cam3d.getMatrix(scratch.matrix)
            cam3d.restore()
            canvas.concat(scratch.matrix)
        }
        canvas.scale(camZoom, camZoom)
        canvas.translate(-camPanX, -camPanY)

        val animateTransforms = resolveAnimateTransforms(sceneOps, timeNs)

        // Compute erase cutoffs per target
        var eraseAllProgress = 0f
        val erasedOps = mutableMapOf<String, Float>()
        for (op in sceneOps) {
            val payload = op.payload
            if (payload is OpPayload.Erase && timeNs >= op.startNs) {
                val p = ((timeNs - op.startNs).toFloat() / (op.endNs - op.startNs).coerceAtLeast(1L)).coerceIn(0f, 1f)
                if (payload.eraseAll) eraseAllProgress = maxOf(eraseAllProgress, p)
                else payload.targetOpId?.let { tid -> erasedOps[tid] = maxOf(erasedOps[tid] ?: 0f, p) }
            }
        }

        // Per-op active hand cursors (1 op drawing -> 1 cursor, 2 -> 2, N -> N)
        val activeHands = mutableListOf<ActiveHandCursor>()
        val activeErasers = mutableListOf<Triple<Float, Float, Float>>()

        var lastCompletedEndX: Float? = null
        var lastCompletedEndY: Float? = null
        var lastCompletedEndNs = Long.MIN_VALUE

        var nextPendingOpStartPt: Pair<Float, Float>? = null
        var nextPendingOpStartNs = Long.MAX_VALUE
        var nextPendingOpHand = CursorStyle.NONE
        var nextPendingOpColor = 0xFF181C24.toInt()

        for (op in sceneOps) {
            if (op.payload is OpPayload.Camera || op.payload is OpPayload.Erase || op.payload is OpPayload.Animate) continue
            if (timeNs < op.startNs) {
                val candHand = opHandStyle(op, scene)
                if (candHand != CursorStyle.NONE && op.startNs < nextPendingOpStartNs) {
                    nextPendingOpStartNs = op.startNs
                    nextPendingOpStartPt = estimateOpStartPoint(op, timeline)
                    nextPendingOpHand = candHand
                    nextPendingOpColor = opInkColor(op)
                }
                continue
            }

            val eraseProgress = erasedOps[op.opId] ?: 0f
            val eraseAlpha = 1f - eraseProgress
            if (eraseAlpha <= 0.01f) continue

            val durNs = (op.endNs - op.startNs).coerceAtLeast(1L)
            val dur = durNs.toFloat()
            val rawProgress = ((timeNs - op.startNs).toFloat() / dur).coerceIn(0f, 1f)
            val effectiveScale = viewportScale * camZoom
            val opHand = opHandStyle(op, scene)

            // If this op finished recently, record its end point for smooth sequential inter-op travel
            if (rawProgress >= 0.999f) {
                val endPt = estimateOpEndPoint(op, timeline)
                if (opHand != CursorStyle.NONE && op.endNs >= lastCompletedEndNs) {
                    lastCompletedEndNs = op.endNs
                    lastCompletedEndX = endPt.first
                    lastCompletedEndY = endPt.second
                }
            }

            // Smooth touch-down glide only when strictly sequential (not overlapping another active hand op)
            val overlapsAnother = opHand != CursorStyle.NONE && sceneOps.any { other ->
                other.opId != op.opId &&
                    opHandStyle(other, scene) != CursorStyle.NONE &&
                    (op.startNs in other.startNs until other.endNs ||
                        other.startNs in op.startNs..(op.startNs + 140_000_000L))
            }
            val hasRecentPrev = !overlapsAnother &&
                lastCompletedEndX != null && lastCompletedEndY != null &&
                opHand != CursorStyle.NONE &&
                (op.startNs - lastCompletedEndNs) in 0L..250_000_000L
            val glideSpanNs = if (hasRecentPrev) minOf(140_000_000L, (durNs * 0.12f).toLong()) else 0L
            val elapsedNs = (timeNs - op.startNs).coerceAtLeast(0L)
            val inArrivalGlide = hasRecentPrev && elapsedNs < glideSpanNs && rawProgress < 0.999f
            val drawProgress = if (glideSpanNs > 0L && elapsedNs >= glideSpanNs) {
                ((elapsedNs - glideSpanNs).toFloat() / (durNs - glideSpanNs).coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            } else if (inArrivalGlide) {
                0f
            } else {
                rawProgress
            }

            val isActivelyDrawing = rawProgress in 0.0001f..0.9985f

            fun recordOpHand(sample: HandSample?, fallbackVel: Float = 0f) {
                if (!isActivelyDrawing || opHand == CursorStyle.NONE) return
                if (inArrivalGlide) {
                    val gt = (elapsedNs.toFloat() / glideSpanNs.toFloat()).coerceIn(0f, 1f)
                    val easeGt = gt * gt * (3f - 2f * gt)
                    val startPt = estimateOpStartPoint(op, timeline)
                    activeHands.add(
                        ActiveHandCursor(
                            style = opHand,
                            x = lerp(lastCompletedEndX!!, startPt.first, easeGt),
                            y = lerp(lastCompletedEndY!!, startPt.second, easeGt),
                            inkColor = opInkColor(op),
                            lift = gt,
                            velX = if (fallbackVel != 0f) fallbackVel else ((startPt.first - lastCompletedEndX!!) / 300f).coerceIn(-1f, 1f)
                        )
                    )
                } else if (sample != null) {
                    activeHands.add(
                        ActiveHandCursor(
                            style = opHand,
                            x = sample.x,
                            y = sample.y,
                            inkColor = opInkColor(op),
                            lift = sample.lift,
                            velX = sample.velX
                        )
                    )
                }
            }

            val isActivelyErasing = eraseProgress in 0.001f..0.99f
            if (isActivelyErasing) {
                val eb = op.bounds
                val wipeLeft = eb.cx - eb.width * 0.56f
                val wipeRight = eb.cx + eb.width * 0.56f
                val cutX = lerp(wipeLeft, wipeRight, eraseProgress)
                canvas.save()
                canvas.clipRect(cutX, eb.cy - eb.height * 0.72f, logW * 2f, eb.cy + eb.height * 0.72f)
                activeErasers.add(Triple(cutX, eb.cy, eraseProgress))
            }

            val motionScale = (timeline.compiled.overrideSpec.movement?.apply(1.0f) ?: 1.0f).coerceIn(0f, 3.5f)
            val vs = op.visualStyle
            val anim = animateTransforms[op.opId]
            val parentAnim = op.parentId?.let { animateTransforms[it] }
            val parentBounds = op.parentId?.let { pid -> sceneOps.firstOrNull { it.opId == pid }?.bounds }
            val styledAlpha = (eraseAlpha * vs.opacity * (anim?.opacity ?: 1f) * (parentAnim?.opacity ?: 1f)).coerceIn(0f, 1f)
            val totalRot = vs.rotationDeg + (anim?.rotateDeg ?: 0f)
            val hasTransform = anim != null || parentAnim != null || kotlin.math.abs(totalRot) > 0.05f
            if (hasTransform) {
                canvas.save()
                if (parentAnim != null && parentBounds != null) {
                    canvas.translate(parentAnim.dx, parentAnim.dy)
                    if (kotlin.math.abs(parentAnim.scale - 1f) > 0.002f) {
                        canvas.scale(parentAnim.scale, parentAnim.scale, parentBounds.cx, parentBounds.cy)
                    }
                    if (kotlin.math.abs(parentAnim.rotateDeg) > 0.05f) {
                        canvas.rotate(parentAnim.rotateDeg, parentBounds.cx, parentBounds.cy)
                    }
                }
                if (anim != null) {
                    canvas.translate(anim.dx, anim.dy)
                }
                val s = anim?.scale ?: 1f
                if (kotlin.math.abs(s - 1f) > 0.002f) {
                    canvas.scale(s, s, op.bounds.cx, op.bounds.cy)
                }
                if (kotlin.math.abs(totalRot) > 0.05f) {
                    canvas.rotate(totalRot, op.bounds.cx, op.bounds.cy)
                }
            }

            when (val p = op.payload) {
                is OpPayload.DrawSvg -> {
                    val key = "${p.asset}:${p.naturalOrder}"
                    val baked = timeline.svgs[key] ?: timeline.svgs.values.firstOrNull()
                    if (baked != null) {
                        val handState = drawSvgOp(canvas, op, p, baked, drawProgress, styledAlpha, effectiveScale, motionScale)
                        recordOpHand(handState)
                    }
                }
                is OpPayload.DrawImage -> {
                    val handState = drawImageOp(canvas, op, p, timeline.images[p.path], drawProgress, styledAlpha, motionScale)
                    recordOpHand(handState)
                }
                is OpPayload.Chart -> {
                    val handPt = drawChartOp(canvas, op, p, drawProgress, styledAlpha, effectiveScale)
                    recordOpHand(handPt)
                }
                is OpPayload.Counter -> drawCounterOp(canvas, op, p, op.easing.apply(rawProgress), styledAlpha)
                is OpPayload.Text -> {
                    val useOrganic = vs.material == MaterialKind.WATERCOLOR || scene.pattern == BoardPattern.DOTS_DENSE
                    val tip = drawTextOp(canvas, op, p, timeline.compiled.fontName, drawProgress, styledAlpha, effectiveScale, motionScale, useOrganic)
                    if (p.style == TextAnimStyle.WRITE || p.style == TextAnimStyle.HIGHLIGHT) {
                        recordOpHand(tip, fallbackVel = 0.2f)
                    }
                }
                is OpPayload.Callout -> {
                    val tip = drawCalloutOp(canvas, p, op.easing.apply(drawProgress), styledAlpha, effectiveScale, motionScale)
                    recordOpHand(tip)
                }
                is OpPayload.Connect -> {
                    val tip = drawConnectOp(canvas, p, op.easing.apply(drawProgress), styledAlpha, effectiveScale, motionScale, timeNs, timeline.compiled.fontName)
                    recordOpHand(tip)
                }
                is OpPayload.Card -> {
                    drawCardOp(canvas, op, p, op.easing.apply(drawProgress), styledAlpha, timeline.compiled.fontName)
                }
                is OpPayload.Shape -> {
                    val tip = drawShapeOp(canvas, op, p, op.easing.apply(drawProgress), styledAlpha, effectiveScale)
                    recordOpHand(tip)
                }
                is OpPayload.Formula -> {
                    val tip = drawFormulaOp(canvas, op, p, op.easing.apply(drawProgress), styledAlpha, timeline.compiled.fontName)
                    recordOpHand(tip)
                }
                is OpPayload.Camera, is OpPayload.Erase, is OpPayload.Animate -> Unit
            }

            if (hasTransform) {
                canvas.restore()
            }

            if (isActivelyErasing) {
                canvas.restore()
            }

            // Preview-only selection outline for drag positioning
            if (selectedOpId != null && selectedOpId == op.opId) {
                val b = op.bounds
                scratch.rectF.set(
                    b.cx - b.width * 0.52f,
                    b.cy - b.height * 0.52f,
                    b.cx + b.width * 0.52f,
                    b.cy + b.height * 0.52f
                )
                canvas.drawRoundRect(scratch.rectF, 14f, 14f, scratch.selectionPaint)
            }
        }

        // Smooth inter-op bridge during short gaps/waits between two sequential hand-drawn ops
        if (activeHands.isEmpty() &&
            lastCompletedEndX != null &&
            lastCompletedEndY != null &&
            nextPendingOpStartPt != null &&
            nextPendingOpHand != CursorStyle.NONE &&
            timeNs in lastCompletedEndNs..nextPendingOpStartNs
        ) {
            val gap = (nextPendingOpStartNs - lastCompletedEndNs).coerceAtLeast(1L)
            if (gap <= 900_000_000L) {
                val gt = ((timeNs - lastCompletedEndNs).toFloat() / gap.toFloat()).coerceIn(0f, 1f)
                val easeGt = gt * gt * (3f - 2f * gt)
                activeHands.add(
                    ActiveHandCursor(
                        style = nextPendingOpHand,
                        x = lerp(lastCompletedEndX!!, nextPendingOpStartPt!!.first, easeGt),
                        y = lerp(lastCompletedEndY!!, nextPendingOpStartPt!!.second, easeGt),
                        inkColor = nextPendingOpColor,
                        lift = gt,
                        velX = ((nextPendingOpStartPt!!.first - lastCompletedEndX!!) / 400f).coerceIn(-1f, 1f)
                    )
                )
            }
        }

        // Erase-all whiteboard wipe overlay + animated eraser
        if (eraseAllProgress > 0f) {
            scratch.fillPaint.color = scene.bgColorArgb
            scratch.fillPaint.alpha = 255
            val wipeEdgeX = logW * eraseAllProgress
            canvas.drawRect(0f, 0f, wipeEdgeX, logH, scratch.fillPaint)
            if (eraseAllProgress < 0.99f) {
                val baseHandScale = (min(logW, logH) / 1080f).coerceIn(0.65f, 1.6f)
                scratch.handDrawer.drawEraser(
                    canvas = canvas,
                    centerX = wipeEdgeX,
                    centerY = logH * 0.5f,
                    sweepProgress = eraseAllProgress,
                    scaleFactor = baseHandScale * 1.35f
                )
            }
        }

        // Draw active selective erasers
        if (activeErasers.isNotEmpty() && eraseAllProgress <= 0f) {
            val baseHandScale = (min(logW, logH) / 1080f).coerceIn(0.65f, 1.6f)
            for ((ex, ey, ep) in activeErasers) {
                scratch.handDrawer.drawEraser(
                    canvas = canvas,
                    centerX = ex,
                    centerY = ey,
                    sweepProgress = ep,
                    scaleFactor = baseHandScale
                )
            }
        }

        // Draw all 1..N active hand cursors last so they float cleanly above strokes
        if (activeHands.isNotEmpty() && eraseAllProgress <= 0f) {
            val baseHandScale = (min(logW, logH) / 1080f).coerceIn(0.65f, 1.6f)
            val handScale = when {
                activeHands.size >= 3 -> baseHandScale * 0.78f
                activeHands.size == 2 -> baseHandScale * 0.88f
                else -> baseHandScale
            }
            for (cursor in activeHands) {
                scratch.handDrawer.draw(
                    canvas = canvas,
                    style = cursor.style,
                    tipX = cursor.x,
                    tipY = cursor.y,
                    inkColor = cursor.inkColor,
                    liftProgress = cursor.lift,
                    horizontalVelocity = cursor.velX,
                    scaleFactor = handScale
                )
            }
        }

        canvas.restore()
    }

    private data class ActiveHandCursor(
        val style: CursorStyle,
        val x: Float,
        val y: Float,
        val inkColor: Int,
        val lift: Float,
        val velX: Float
    )

    private fun opHandStyle(op: TimelineOp, scene: SceneIR): CursorStyle = when (val p = op.payload) {
        is OpPayload.DrawSvg -> p.hand
        is OpPayload.DrawImage -> p.hand
        is OpPayload.Chart -> p.hand
        is OpPayload.Text -> if (p.style == TextAnimStyle.WRITE || p.style == TextAnimStyle.HIGHLIGHT) p.hand else CursorStyle.NONE
        is OpPayload.Callout -> p.hand
        is OpPayload.Connect -> p.hand
        is OpPayload.Card -> p.hand
        is OpPayload.Shape -> p.hand
        is OpPayload.Formula -> p.hand
        else -> CursorStyle.NONE
    }

    private fun opInkColor(op: TimelineOp): Int = when (val p = op.payload) {
        is OpPayload.DrawSvg -> p.colorArgb
        is OpPayload.DrawImage -> 0xFF3B5BDB.toInt()
        is OpPayload.Chart -> p.colorArgb
        is OpPayload.Text -> p.colorArgb
        is OpPayload.Callout -> p.colorArgb
        is OpPayload.Connect -> p.colorArgb
        is OpPayload.Card -> p.borderArgb
        is OpPayload.Shape -> p.strokeArgb
        is OpPayload.Formula -> p.colorArgb
        else -> 0xFF181C24.toInt()
    }

    private fun estimateOpStartPoint(op: TimelineOp, timeline: BakedTimeline): Pair<Float, Float> {
        val b = op.bounds
        return when (val p = op.payload) {
            is OpPayload.DrawSvg -> {
                val key = "${p.asset}:${p.naturalOrder}"
                val baked = timeline.svgs[key] ?: timeline.svgs.values.firstOrNull()
                val first = baked?.contours?.firstOrNull()
                if (first != null) {
                    val s = min(b.width, b.height) / com.jua.wbeditor.svg.SvgAssetRepository.CANONICAL_SIZE
                    (b.cx + first.startX * s) to (b.cy + first.startY * s)
                } else b.cx to b.cy
            }
            is OpPayload.DrawImage -> (b.cx - b.width * 0.5f) to (b.cy - b.height * 0.5f)
            is OpPayload.Chart -> {
                val left = b.cx - b.width / 2f
                val top = b.cy - b.height / 2f
                val bottom = b.cy + b.height / 2f
                when (p.kind) {
                    ChartKind.BAR -> left to (bottom - b.height * 0.14f - b.height * 0.74f)
                    ChartKind.HBAR -> (left + b.width * 0.24f) to (top + b.height * 0.06f)
                    ChartKind.LINE, ChartKind.AREA, ChartKind.SCATTER -> left to (top + b.height * 0.1f)
                    ChartKind.HISTOGRAM -> left to (bottom - b.height * 0.14f - b.height * 0.74f)
                    ChartKind.BOX_PLOT -> (left + b.width * 0.12f) to b.cy
                    ChartKind.DONUT, ChartKind.PIE -> b.cx to (b.cy - min(b.width, b.height) * 0.36f)
                    ChartKind.TABLE -> left to top
                    ChartKind.GAUGE -> (b.cx - min(b.width, b.height) * 0.3f) to b.cy
                    ChartKind.FUNNEL -> b.cx to top
                    ChartKind.TIMELINE -> left to b.cy
                    ChartKind.KPI -> left to top
                }
            }
            is OpPayload.Callout -> p.fromX to p.fromY
            is OpPayload.Connect -> p.fromX to p.fromY
            is OpPayload.Text -> {
                val baked = getBakedText(p, timeline.compiled.fontName)
                val left = b.cx - baked.layout.width / 2f
                val top = b.cy - baked.layout.height / 2f
                (left + baked.firstStartX) to (top + baked.firstStartY)
            }
            else -> b.cx to b.cy
        }
    }

    private fun estimateOpEndPoint(op: TimelineOp, timeline: BakedTimeline): Pair<Float, Float> {
        val b = op.bounds
        return when (val p = op.payload) {
            is OpPayload.DrawSvg -> {
                val key = "${p.asset}:${p.naturalOrder}"
                val baked = timeline.svgs[key] ?: timeline.svgs.values.firstOrNull()
                val last = baked?.contours?.lastOrNull()
                if (last != null) {
                    val s = min(b.width, b.height) / com.jua.wbeditor.svg.SvgAssetRepository.CANONICAL_SIZE
                    (b.cx + last.endX * s) to (b.cy + last.endY * s)
                } else b.cx to b.cy
            }
            is OpPayload.DrawImage -> (b.cx + b.width * 0.5f) to (b.cy + b.height * 0.5f)
            is OpPayload.Chart -> {
                val right = b.cx + b.width / 2f
                val bottom = b.cy + b.height / 2f
                when (p.kind) {
                    ChartKind.BAR -> right to (bottom - b.height * 0.14f)
                    ChartKind.HBAR -> (b.cx + b.width * 0.12f) to (bottom - b.height * 0.08f)
                    ChartKind.LINE, ChartKind.AREA, ChartKind.SCATTER -> right to (bottom - b.height * 0.14f)
                    ChartKind.HISTOGRAM -> right to (bottom - b.height * 0.14f)
                    ChartKind.BOX_PLOT -> (right - b.width * 0.12f) to b.cy
                    ChartKind.DONUT, ChartKind.PIE -> b.cx to (b.cy - min(b.width, b.height) * 0.36f)
                    ChartKind.TABLE -> right to bottom
                    ChartKind.GAUGE -> (b.cx + min(b.width, b.height) * 0.3f) to b.cy
                    ChartKind.FUNNEL -> b.cx to bottom
                    ChartKind.TIMELINE -> right to b.cy
                    ChartKind.KPI -> right to bottom
                }
            }
            is OpPayload.Callout -> p.toX to p.toY
            is OpPayload.Connect -> p.toX to p.toY
            is OpPayload.Text -> {
                val baked = getBakedText(p, timeline.compiled.fontName)
                val left = b.cx - baked.layout.width / 2f
                val top = b.cy - baked.layout.height / 2f
                (left + baked.lastEndX) to (top + baked.lastEndY)
            }
            else -> b.cx to b.cy
        }
    }

    private data class HandSample(val x: Float, val y: Float, val lift: Float, val velX: Float)

    private fun drawSvgOp(
        canvas: Canvas,
        op: TimelineOp,
        payload: OpPayload.DrawSvg,
        baked: BakedSvg,
        progress: Float,
        eraseAlpha: Float,
        effectiveScale: Float,
        motionScale: Float,
        useOrganicHighlight: Boolean = false
    ): HandSample? {
        val b = op.bounds
        val drawSize = min(b.width, b.height)
        val normToLogical = drawSize / com.jua.wbeditor.svg.SvgAssetRepository.CANONICAL_SIZE
        var handSample: HandSample? = null

        canvas.save()
        canvas.translate(b.cx, b.cy)

        if (baked.kind == SvgDrawKind.RASTER_WIPE && baked.rasterFallback != null) {
            val revealW = drawSize * progress
            canvas.save()
            canvas.clipRect(-drawSize / 2f, -drawSize / 2f, -drawSize / 2f + revealW, drawSize / 2f)
            scratch.rectF.set(-drawSize / 2f, -drawSize / 2f, drawSize / 2f, drawSize / 2f)
            scratch.fillPaint.alpha = (255 * eraseAlpha).roundToInt()
            canvas.drawBitmap(baked.rasterFallback, null, scratch.rectF, scratch.fillPaint)
            canvas.restore()
            if (progress < 1f) {
                val wy = sin(progress * 24f) * (drawSize * 0.25f * motionScale)
                handSample = HandSample(b.cx - drawSize / 2f + revealW, b.cy + wy, 0f, 0.3f)
            }
        } else {
            val strokePhaseEnd = when (baked.kind) {
                SvgDrawKind.PURE_STROKE -> 1.0f
                SvgDrawKind.FILLED_SYNTHETIC_OUTLINE -> 0.86f
                SvgDrawKind.HYBRID -> 0.88f
                SvgDrawKind.RASTER_WIPE -> 1.0f
            }
            val strokeProg = (progress / strokePhaseEnd).coerceIn(0f, 1f)
            val fillStart = if (baked.kind == SvgDrawKind.PURE_STROKE) 1.0f else 0.58f
            val fillProg = if (progress > fillStart) {
                ((progress - fillStart) / (1f - fillStart)).coerceIn(0f, 1f)
            } else 0f

            val targetLen = baked.totalLength * strokeProg
            val minLogicalStroke = (1.6f / effectiveScale.coerceAtLeast(0.2f))
            val scaleDampener = IconLayoutMetrics.scaleDampener(payload.scale)

            canvas.save()
            canvas.scale(normToLogical, normToLogical)

            for (i in baked.contours.indices) {
                val c = baked.contours[i]
                if (targetLen <= c.travelStartCumulative) break

                // Pen gliding along lifted parabolic arc between previous contour end and this contour start
                if (targetLen < c.drawStartCumulative) {
                    val travelSpan = (c.drawStartCumulative - c.travelStartCumulative).coerceAtLeast(1f)
                    val t = ((targetLen - c.travelStartCumulative) / travelSpan).coerceIn(0f, 1f)
                    val easeT = t * t * (3f - 2f * t)
                    val gx = lerp(c.prevEndX, c.startX, easeT)
                    val gy = lerp(c.prevEndY, c.startY, easeT)
                    handSample = HandSample(
                        x = b.cx + gx * normToLogical,
                        y = b.cy + gy * normToLogical,
                        lift = t,
                        velX = ((c.startX - c.prevEndX) / 500f).coerceIn(-1f, 1f)
                    )
                    break
                }

                val localLen = (targetLen - c.drawStartCumulative).coerceIn(0f, c.length)
                val complete = localLen >= c.length - 0.5f

                // Draw fill smoothly as stroke phase completes
                if (c.hasFill && fillProg > 0f) {
                    scratch.fillPaint.color = c.fillColor
                    scratch.fillPaint.alpha = (Color.alpha(c.fillColor) * fillProg * eraseAlpha).roundToInt()
                    canvas.drawPath(c.path, scratch.fillPaint)
                }

                // Draw stroke (or synthetic outline for filled SVGs)
                val shouldDrawStroke = c.hasStroke ||
                    baked.kind == SvgDrawKind.FILLED_SYNTHETIC_OUTLINE ||
                    payload.fillMode == SvgFillMode.OUTLINE_KEEP

                if (shouldDrawStroke) {
                    val outlineFade = if (!c.hasStroke && payload.fillMode != SvgFillMode.OUTLINE_KEEP) {
                        1f - ((progress - strokePhaseEnd) / (1f - strokePhaseEnd).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
                    } else 1f
                    if (outlineFade > 0.02f) {
                        val baseColor = if (c.hasStroke && c.strokeColor != 0) c.strokeColor else payload.colorArgb
                        scratch.strokePaint.color = baseColor
                        scratch.strokePaint.alpha = (255 * outlineFade * eraseAlpha).roundToInt()
                        val scaledContourNorm = c.strokeWidthNormalized * scaleDampener
                        val sw = maxOf(
                            payload.strokeWidth / normToLogical,
                            scaledContourNorm,
                            minLogicalStroke / normToLogical
                        )
                        scratch.strokePaint.strokeWidth = sw

                        if (complete) {
                            canvas.drawPath(c.path, scratch.strokePaint)
                        } else {
                            scratch.scratchPath.rewind()
                            scratch.pathMeasure.setPath(c.path, false)
                            scratch.pathMeasure.getSegment(0f, localLen, scratch.scratchPath, true)
                            canvas.drawPath(scratch.scratchPath, scratch.strokePaint)

                            scratch.pathMeasure.getPosTan(localLen, scratch.pos, scratch.tan)
                            val tipX = b.cx + scratch.pos[0] * normToLogical
                            val tipY = b.cy + scratch.pos[1] * normToLogical
                            handSample = HandSample(tipX, tipY, lift = 0f, velX = scratch.tan[0])
                        }
                    }
                }
            }
            canvas.restore()

            // Smooth lift-off during final fill fade instead of abrupt disappearance
            if (handSample == null && progress < 1f && baked.contours.isNotEmpty()) {
                val last = baked.contours.last()
                val tailT = ((progress - strokePhaseEnd) / (1f - strokePhaseEnd).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
                handSample = HandSample(
                    x = b.cx + last.endX * normToLogical,
                    y = b.cy + last.endY * normToLogical,
                    lift = tailT,
                    velX = 0f
                )
            }
        }

        // Optional icon caption label — placed cleanly below true visual bottom + rounded stroke cap overhang
        if (!payload.label.isNullOrBlank() && progress > 0.45f) {
            val labelAlpha = (((progress - 0.45f) / 0.35f).coerceIn(0f, 1f) * eraseAlpha * 255).roundToInt()
            val minLogicalStroke = (1.6f / effectiveScale.coerceAtLeast(0.2f))
            val scaleDampener = IconLayoutMetrics.scaleDampener(payload.scale)
            val maxContourStroke = if (baked.kind == SvgDrawKind.RASTER_WIPE) {
                0f
            } else {
                baked.contours.maxOfOrNull { it.strokeWidthNormalized * scaleDampener * normToLogical } ?: 0f
            }
            val effectiveStroke = if (baked.kind == SvgDrawKind.RASTER_WIPE) {
                0f
            } else {
                maxOf(payload.strokeWidth, maxContourStroke, minLogicalStroke)
            }
            val actualMaxY = maxOf(drawSize * 0.5f, baked.contentMaxY * normToLogical)
            val iconVisualBottom = actualMaxY + IconLayoutMetrics.svgStrokePad(effectiveStroke)
            val textSize = IconLayoutMetrics.svgLabelTextSize(drawSize)
            scratch.labelPaint.color = payload.colorArgb
            scratch.labelPaint.alpha = labelAlpha
            scratch.labelPaint.textSize = textSize
            val fm = scratch.labelPaint.fontMetrics
            val topAscent = -minOf(fm.ascent, fm.top)
            val captionGap = IconLayoutMetrics.svgCaptionGap(drawSize, effectiveStroke)
            val baselineY = iconVisualBottom + captionGap + topAscent
            canvas.drawText(payload.label, 0f, baselineY, scratch.labelPaint)
        }

        canvas.restore()
        return handSample
    }

    private fun drawImageOp(
        canvas: Canvas,
        op: TimelineOp,
        payload: OpPayload.DrawImage,
        bitmap: Bitmap?,
        progress: Float,
        eraseAlpha: Float,
        motionScale: Float
    ): HandSample? {
        val b = op.bounds
        val halfW = b.width * 0.5f
        val halfH = b.height * 0.5f
        val radius = payload.cornerRadius
        val alphaInt = (255 * eraseAlpha).roundToInt()

        val revealP = (progress / 0.85f).coerceIn(0f, 1f)
        val borderP = ((progress - 0.1f) / 0.7f).coerceIn(0f, 1f)

        canvas.save()
        canvas.translate(b.cx, b.cy)

        scratch.scratchPath.rewind()
        scratch.rectF.set(-halfW, -halfH, halfW, halfH)
        scratch.scratchPath.addRoundRect(scratch.rectF, radius, radius, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(scratch.scratchPath)
        val wipeW = b.width * revealP
        canvas.clipRect(-halfW, -halfH, -halfW + wipeW, halfH)

        if (bitmap != null && !bitmap.isRecycled) {
            val bmpRatio = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()
            val boxRatio = b.width / b.height.coerceAtLeast(1f)
            val drawW: Float
            val drawH: Float
            if (bmpRatio > boxRatio) {
                drawW = b.width
                drawH = b.width / bmpRatio
            } else {
                drawH = b.height
                drawW = b.height * bmpRatio
            }
            scratch.rectF.set(-drawW * 0.5f, -drawH * 0.5f, drawW * 0.5f, drawH * 0.5f)
            scratch.fillPaint.alpha = alphaInt
            canvas.drawBitmap(bitmap, null, scratch.rectF, scratch.fillPaint)
        } else {
            scratch.fillPaint.color = 0xFFE2E8F0.toInt()
            scratch.fillPaint.alpha = alphaInt
            canvas.drawRect(-halfW, -halfH, halfW, halfH, scratch.fillPaint)
            scratch.labelPaint.color = 0xFF475569.toInt()
            scratch.labelPaint.alpha = alphaInt
            scratch.labelPaint.textSize = 26f
            canvas.drawText(payload.path.substringAfterLast('/'), 0f, 10f, scratch.labelPaint)
        }
        canvas.restore()

        // Frame border
        scratch.strokePaint.color = 0xFFCBD5E1.toInt()
        scratch.strokePaint.alpha = (alphaInt * borderP).roundToInt()
        scratch.strokePaint.strokeWidth = 4f
        canvas.drawRoundRect(-halfW, -halfH, halfW, halfH, radius, radius, scratch.strokePaint)

        // Optional caption below photo — positioned cleanly below frame border using FontMetrics
        if (!payload.label.isNullOrBlank() && progress > 0.45f) {
            val labelAlpha = (((progress - 0.45f) / 0.35f).coerceIn(0f, 1f) * alphaInt).roundToInt()
            val minDim = min(b.width, b.height)
            val textSize = IconLayoutMetrics.imageLabelTextSize(minDim)
            scratch.labelPaint.color = 0xFF1E293B.toInt()
            scratch.labelPaint.alpha = labelAlpha
            scratch.labelPaint.textSize = textSize
            val fm = scratch.labelPaint.fontMetrics
            val topAscent = -minOf(fm.ascent, fm.top)
            val captionGap = IconLayoutMetrics.imageCaptionGap(minDim)
            val baselineY = halfH + 3f + captionGap + topAscent
            canvas.drawText(payload.label, 0f, baselineY, scratch.labelPaint)
        }

        canvas.restore()
        return if (progress < 0.98f) {
            val waveY = sin(revealP * 18f) * (halfH * 0.55f * motionScale)
            HandSample(b.cx - halfW + wipeW, b.cy + waveY, lift = 0f, velX = 0.4f)
        } else null
    }

    private fun traceMeasureSegment(
        path: Path,
        fraction: Float,
        paint: Paint,
        canvas: Canvas
    ): HandSample? {
        scratch.pathMeasure.setPath(path, false)
        val total = scratch.pathMeasure.length
        if (total <= 0.01f) return null
        val len = total * fraction.coerceIn(0f, 1f)
        scratch.scratchPath.rewind()
        scratch.pathMeasure.getSegment(0f, len, scratch.scratchPath, true)
        canvas.drawPath(scratch.scratchPath, paint)
        return if (fraction in 0.001f..0.999f) {
            scratch.pathMeasure.getPosTan(len, scratch.pos, scratch.tan)
            HandSample(scratch.pos[0], scratch.pos[1], lift = 0f, velX = scratch.tan[0])
        } else null
    }

    private fun drawChartOp(
        canvas: Canvas,
        op: TimelineOp,
        payload: OpPayload.Chart,
        progress: Float,
        eraseAlpha: Float,
        effectiveScale: Float
    ): HandSample? {
        val entries = payload.entries
        if (entries.isEmpty()) return null

        val b = op.bounds
        val left = b.cx - b.width / 2f
        val titleReserve = if (!payload.title.isNullOrBlank()) 46f else 0f
        val top = b.cy - b.height / 2f + titleReserve
        val effectiveH = (b.height - titleReserve).coerceAtLeast(120f)
        val right = b.cx + b.width / 2f
        val bottom = b.cy + b.height / 2f
        val maxVal = (entries.maxOfOrNull { it.value } ?: 1f).coerceAtLeast(0.001f)
        val alphaInt = (255 * eraseAlpha).roundToInt()
        var handPt: HandSample? = null

        if (!payload.title.isNullOrBlank()) {
            scratch.textPaint.color = payload.textColorArgb
            scratch.textPaint.alpha = (alphaInt * (progress * 2.2f).coerceIn(0f, 1f)).roundToInt()
            scratch.textPaint.textSize = (b.height * 0.085f).coerceIn(24f, 36f)
            scratch.textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(payload.title, b.cx, (b.cy - b.height / 2f) + 28f, scratch.textPaint)
            scratch.textPaint.textAlign = Paint.Align.LEFT
        }

        val axisStroke = maxOf(3.8f, 1.6f / effectiveScale.coerceAtLeast(0.2f))
        scratch.strokePaint.color = payload.textColorArgb
        scratch.strokePaint.alpha = (200 * eraseAlpha).roundToInt()
        scratch.strokePaint.strokeWidth = axisStroke

        when (payload.kind) {
            ChartKind.BAR -> {
                val baseY = bottom - effectiveH * 0.14f
                val chartH = effectiveH * 0.74f
                val step = b.width / entries.size
                val barW = step * 0.56f
                val firstBx = left + (step - barW) / 2f

                // Phase 1 (0..0.16): trace Y-axis down to origin and X-axis across
                val axisP = (progress / 0.16f).coerceIn(0f, 1f)
                scratch.measurePath.rewind()
                scratch.measurePath.moveTo(left, baseY - chartH)
                scratch.measurePath.lineTo(left, baseY)
                scratch.measurePath.lineTo(right, baseY)
                val axisHand = traceMeasureSegment(scratch.measurePath, axisP, scratch.strokePaint, canvas)
                if (progress < 0.16f) handPt = axisHand

                // Phase 1b (0.16..0.20): smooth lifted return from axis right end to bar 0 start
                if (progress in 0.16f..0.20f) {
                    val gt = ((progress - 0.16f) / 0.04f).coerceIn(0f, 1f)
                    val easeGt = gt * gt * (3f - 2f * gt)
                    handPt = HandSample(lerp(right, firstBx, easeGt), baseY, lift = gt, velX = -1f)
                }

                // Phase 2 (0.20..1.00): sequential per-bar vector outline trace + fill + glide to next bar
                val barSpan = 0.80f / entries.size
                entries.forEachIndexed { idx, entry ->
                    val bStart = 0.20f + idx * barSpan
                    val localP = ((progress - bStart) / barSpan).coerceIn(0f, 1f)
                    if (localP <= 0f) return@forEachIndexed

                    val fullH = (entry.value / maxVal).coerceIn(0f, 1f) * chartH
                    val bx = left + step * idx + (step - barW) / 2f
                    val color = if (idx == entries.lastIndex) payload.accentArgb else payload.colorArgb
                    scratch.rectF.set(bx, baseY - fullH, bx + barW, baseY)

                    val outlineP = (localP / 0.72f).coerceIn(0f, 1f)
                    val fillP = ((localP - 0.72f) / 0.28f).coerceIn(0f, 1f)

                    if (fillP > 0f) {
                        scratch.fillPaint.color = color
                        scratch.fillPaint.alpha = (alphaInt * fillP).roundToInt()
                        canvas.drawRoundRect(scratch.rectF, 10f, 10f, scratch.fillPaint)
                    }

                    scratch.measurePath.rewind()
                    scratch.measurePath.moveTo(bx, baseY)
                    scratch.measurePath.lineTo(bx, baseY - fullH + 10f)
                    scratch.measurePath.quadTo(bx, baseY - fullH, bx + 10f, baseY - fullH)
                    scratch.measurePath.lineTo(bx + barW - 10f, baseY - fullH)
                    scratch.measurePath.quadTo(bx + barW, baseY - fullH, bx + barW, baseY - fullH + 10f)
                    scratch.measurePath.lineTo(bx + barW, baseY)

                    scratch.strokePaint.color = color
                    scratch.strokePaint.alpha = alphaInt
                    scratch.strokePaint.strokeWidth = axisStroke * 1.15f
                    val barHand = traceMeasureSegment(scratch.measurePath, outlineP, scratch.strokePaint, canvas)

                    if (localP < 1f) {
                        if (outlineP < 1f && barHand != null) {
                            handPt = barHand
                        } else if (idx + 1 < entries.size) {
                            val nextBx = left + step * (idx + 1) + (step - barW) / 2f
                            val easeFill = fillP * fillP * (3f - 2f * fillP)
                            handPt = HandSample(lerp(bx + barW, nextBx, easeFill), baseY, lift = fillP, velX = 1f)
                        } else {
                            handPt = HandSample(bx + barW, baseY, lift = fillP, velX = 0f)
                        }
                    }

                    scratch.labelPaint.color = payload.textColorArgb
                    scratch.labelPaint.alpha = (alphaInt * (localP * 2f).coerceIn(0f, 1f)).roundToInt()
                    val labelSize = (effectiveH * 0.07f).coerceIn(18f, 32f)
                    scratch.labelPaint.textSize = labelSize
                    val fittedLabel = TextUtils.ellipsize(
                        entry.label,
                        scratch.labelPaint,
                        (step * 0.88f).coerceAtLeast(40f),
                        TextUtils.TruncateAt.END
                    ).toString()
                    canvas.drawText(fittedLabel, bx + barW / 2f, baseY + labelSize * 1.25f, scratch.labelPaint)
                    if (fillP > 0.1f) {
                        scratch.labelPaint.alpha = (alphaInt * fillP).roundToInt()
                        canvas.drawText(formatCompactNumber(entry.value), bx + barW / 2f, baseY - fullH - 12f, scratch.labelPaint)
                    }
                }
            }
            ChartKind.HBAR -> {
                val labelW = b.width * 0.24f
                val maxBarW = b.width * 0.64f
                val step = (effectiveH * 0.86f) / entries.size
                val barH = step * 0.55f
                val firstBy = top + effectiveH * 0.08f + (step - barH) / 2f

                // Phase 1 (0..0.14): trace vertical baseline
                val axisP = (progress / 0.14f).coerceIn(0f, 1f)
                scratch.measurePath.rewind()
                scratch.measurePath.moveTo(left + labelW, top + effectiveH * 0.06f)
                scratch.measurePath.lineTo(left + labelW, bottom - effectiveH * 0.06f)
                val axisHand = traceMeasureSegment(scratch.measurePath, axisP, scratch.strokePaint, canvas)
                if (progress < 0.14f) handPt = axisHand

                // Phase 1b (0.14..0.18): lifted glide back up to first bar
                if (progress in 0.14f..0.18f) {
                    val gt = ((progress - 0.14f) / 0.04f).coerceIn(0f, 1f)
                    val easeGt = gt * gt * (3f - 2f * gt)
                    handPt = HandSample(left + labelW, lerp(bottom - effectiveH * 0.06f, firstBy, easeGt), lift = gt, velX = 0f)
                }

                val barSpan = 0.82f / entries.size
                entries.forEachIndexed { idx, entry ->
                    val bStart = 0.18f + idx * barSpan
                    val localP = ((progress - bStart) / barSpan).coerceIn(0f, 1f)
                    if (localP <= 0f) return@forEachIndexed

                    val bw = (entry.value / maxVal).coerceIn(0f, 1f) * maxBarW
                    val by = top + effectiveH * 0.08f + step * idx + (step - barH) / 2f
                    val color = chartPalette[idx % chartPalette.size]
                    val outlineP = (localP / 0.72f).coerceIn(0f, 1f)
                    val fillP = ((localP - 0.72f) / 0.28f).coerceIn(0f, 1f)

                    if (fillP > 0f) {
                        scratch.fillPaint.color = color
                        scratch.fillPaint.alpha = (alphaInt * fillP).roundToInt()
                        scratch.rectF.set(left + labelW, by, left + labelW + bw, by + barH)
                        canvas.drawRoundRect(scratch.rectF, 10f, 10f, scratch.fillPaint)
                    }

                    scratch.measurePath.rewind()
                    scratch.measurePath.moveTo(left + labelW, by)
                    scratch.measurePath.lineTo(left + labelW + bw, by)
                    scratch.measurePath.lineTo(left + labelW + bw, by + barH)
                    scratch.measurePath.lineTo(left + labelW, by + barH)

                    scratch.strokePaint.color = color
                    scratch.strokePaint.alpha = alphaInt
                    scratch.strokePaint.strokeWidth = axisStroke
                    val barHand = traceMeasureSegment(scratch.measurePath, outlineP, scratch.strokePaint, canvas)
                    if (localP < 1f) {
                        if (outlineP < 1f && barHand != null) {
                            handPt = barHand
                        } else if (idx + 1 < entries.size) {
                            val nextBy = top + effectiveH * 0.08f + step * (idx + 1) + (step - barH) / 2f
                            val easeFill = fillP * fillP * (3f - 2f * fillP)
                            handPt = HandSample(left + labelW, lerp(by + barH, nextBy, easeFill), lift = fillP, velX = 0f)
                        } else {
                            handPt = HandSample(left + labelW, by + barH, lift = fillP, velX = 0f)
                        }
                    }

                    scratch.labelPaint.color = payload.textColorArgb
                    scratch.labelPaint.alpha = alphaInt
                    scratch.labelPaint.textSize = (barH * 0.52f).coerceIn(20f, 30f)
                    canvas.drawText(entry.label, left + labelW * 0.45f, by + barH * 0.65f, scratch.labelPaint)
                    if (fillP > 0.1f) {
                        scratch.labelPaint.alpha = (alphaInt * fillP).roundToInt()
                        canvas.drawText(formatCompactNumber(entry.value), left + labelW + bw + 38f, by + barH * 0.65f, scratch.labelPaint)
                    }
                }
            }
            ChartKind.DONUT, ChartKind.PIE -> {
                val total = entries.sumOf { it.value.toDouble() }.toFloat().coerceAtLeast(0.001f)
                val cols = entries.size.coerceIn(1, 3)
                val legendRows = ceil(entries.size / cols.toFloat()).toInt().coerceAtLeast(1)
                val legendSpace = legendRows * 34f + 22f
                val pieCenterY = top + (effectiveH - legendSpace) * 0.5f
                val radius = min(b.width, (effectiveH - legendSpace).coerceAtLeast(80f)) * 0.40f
                scratch.rectF.set(b.cx - radius, pieCenterY - radius, b.cx + radius, pieCenterY + radius)
                val sweepLimit = 360f * progress
                var curAngle = -90f

                entries.forEachIndexed { idx, entry ->
                    val fullSweep = (entry.value / total) * 360f
                    val drawn = (sweepLimit - (curAngle + 90f)).coerceIn(0f, fullSweep)
                    if (drawn > 0.2f) {
                        val color = if (idx == 0) payload.colorArgb else chartPalette[idx % chartPalette.size]
                        if (payload.kind == ChartKind.DONUT) {
                            scratch.strokePaint.color = color
                            scratch.strokePaint.alpha = alphaInt
                            scratch.strokePaint.strokeWidth = radius * 0.36f
                            scratch.strokePaint.strokeCap = Paint.Cap.BUTT
                            canvas.drawArc(scratch.rectF, curAngle, drawn - 1.5f.coerceAtMost(drawn * 0.2f), false, scratch.strokePaint)
                            scratch.strokePaint.strokeCap = Paint.Cap.ROUND
                        } else {
                            scratch.fillPaint.color = color
                            scratch.fillPaint.alpha = alphaInt
                            canvas.drawArc(scratch.rectF, curAngle, drawn, true, scratch.fillPaint)
                            scratch.strokePaint.color = Color.WHITE
                            scratch.strokePaint.alpha = (180 * eraseAlpha).roundToInt()
                            scratch.strokePaint.strokeWidth = 3.5f
                            canvas.drawArc(scratch.rectF, curAngle, drawn, true, scratch.strokePaint)
                        }
                        if (drawn < fullSweep || idx == entries.lastIndex) {
                            val rad = Math.toRadians((curAngle + drawn).toDouble())
                            handPt = HandSample(
                                x = b.cx + cos(rad).toFloat() * radius,
                                y = pieCenterY + sin(rad).toFloat() * radius,
                                lift = 0f,
                                velX = -sin(rad).toFloat()
                            )
                        }
                    }
                    curAngle += fullSweep
                }

                val legendTopY = pieCenterY + radius + 34f
                val colW = b.width / cols
                val legendAlpha = (alphaInt * (progress * 1.5f).coerceIn(0f, 1f)).roundToInt()
                scratch.labelPaint.textSize = if (entries.size > 4) 20f else 23f
                entries.forEachIndexed { idx, entry ->
                    val row = idx / cols
                    val col = idx % cols
                    val cellCenterX = left + colW * col + colW * 0.5f
                    val ly = legendTopY + row * 34f
                    val color = if (idx == 0) payload.colorArgb else chartPalette[idx % chartPalette.size]
                    val labelStr = TextUtils.ellipsize(
                        "${entry.label} (${formatCompactNumber(entry.value)})",
                        scratch.labelPaint,
                        (colW - 26f).coerceAtLeast(48f),
                        TextUtils.TruncateAt.END
                    ).toString()
                    val textW = scratch.labelPaint.measureText(labelStr)
                    val dotX = (cellCenterX - textW * 0.5f - 12f).coerceAtLeast(left + 8f)
                    scratch.fillPaint.color = color
                    scratch.fillPaint.alpha = legendAlpha
                    canvas.drawCircle(dotX, ly - 7f, 6.5f, scratch.fillPaint)

                    scratch.labelPaint.color = payload.textColorArgb
                    scratch.labelPaint.alpha = legendAlpha
                    canvas.drawText(labelStr, cellCenterX + 4f, ly, scratch.labelPaint)
                }
            }
            ChartKind.LINE, ChartKind.AREA -> {
                val baseY = bottom - effectiveH * 0.14f
                val chartH = effectiveH * 0.72f
                val firstPtY = baseY - (entries[0].value / maxVal).coerceIn(0f, 1f) * chartH

                // Phase 1 (0..0.16): trace Y-axis + X-axis with PathMeasure
                val axisP = (progress / 0.16f).coerceIn(0f, 1f)
                scratch.measurePath.rewind()
                scratch.measurePath.moveTo(left, top + effectiveH * 0.1f)
                scratch.measurePath.lineTo(left, baseY)
                scratch.measurePath.lineTo(right, baseY)
                val axisHand = traceMeasureSegment(scratch.measurePath, axisP, scratch.strokePaint, canvas)
                if (progress < 0.16f) handPt = axisHand

                // Phase 1b (0.16..0.22): lifted glide from axis end (right, baseY) to first data point (left, firstPtY)
                if (progress in 0.16f..0.22f) {
                    val gt = ((progress - 0.16f) / 0.06f).coerceIn(0f, 1f)
                    val easeGt = gt * gt * (3f - 2f * gt)
                    handPt = HandSample(lerp(right, left, easeGt), lerp(baseY, firstPtY, easeGt), lift = gt, velX = -1f)
                }

                // Phase 2 (0.22..1.0): trace data line sequentially with PathMeasure
                val lineP = ((progress - 0.22f) / 0.78f).coerceIn(0f, 1f)
                val step = b.width / (entries.size - 1).coerceAtLeast(1)
                if (lineP > 0f) {
                    scratch.measurePath.rewind()
                    entries.forEachIndexed { idx, entry ->
                        val px = left + step * idx
                        val py = baseY - (entry.value / maxVal).coerceIn(0f, 1f) * chartH
                        if (idx == 0) scratch.measurePath.moveTo(px, py) else scratch.measurePath.lineTo(px, py)
                    }

                    scratch.pathMeasure.setPath(scratch.measurePath, false)
                    val len = scratch.pathMeasure.length
                    val targetLen = len * lineP
                    scratch.scratchPath.rewind()
                    scratch.pathMeasure.getSegment(0f, targetLen, scratch.scratchPath, true)

                    if (payload.kind == ChartKind.AREA && targetLen > 1f) {
                        scratch.pathMeasure.getPosTan(targetLen, scratch.pos, null)
                        val areaPath = Path(scratch.scratchPath).apply {
                            lineTo(scratch.pos[0], baseY)
                            lineTo(left, baseY)
                            close()
                        }
                        scratch.fillPaint.color = payload.colorArgb
                        scratch.fillPaint.alpha = (60 * eraseAlpha).roundToInt()
                        canvas.drawPath(areaPath, scratch.fillPaint)
                    }

                    scratch.strokePaint.color = payload.colorArgb
                    scratch.strokePaint.alpha = alphaInt
                    scratch.strokePaint.strokeWidth = maxOf(6f, axisStroke * 1.5f)
                    canvas.drawPath(scratch.scratchPath, scratch.strokePaint)

                    if (lineP < 1f) {
                        scratch.pathMeasure.getPosTan(targetLen, scratch.pos, scratch.tan)
                        handPt = HandSample(scratch.pos[0], scratch.pos[1], lift = 0f, velX = scratch.tan[0])
                    }
                }

                entries.forEachIndexed { idx, entry ->
                    val px = left + step * idx
                    val py = baseY - (entry.value / maxVal).coerceIn(0f, 1f) * chartH
                    val dotThreshold = idx.toFloat() / (entries.size - 1).coerceAtLeast(1)
                    if (lineP >= dotThreshold && lineP > 0f) {
                        scratch.fillPaint.color = payload.accentArgb
                        scratch.fillPaint.alpha = alphaInt
                        canvas.drawCircle(px, py, 9f, scratch.fillPaint)
                    }
                    scratch.labelPaint.color = payload.textColorArgb
                    scratch.labelPaint.alpha = alphaInt
                    scratch.labelPaint.textSize = (effectiveH * 0.068f).coerceIn(18f, 24f)
                    val fitted = TextUtils.ellipsize(
                        entry.label,
                        scratch.labelPaint,
                        (step * 0.90f).coerceAtLeast(36f),
                        TextUtils.TruncateAt.END
                    ).toString()
                    canvas.drawText(fitted, px, baseY + 34f, scratch.labelPaint)
                }
            }
            ChartKind.TABLE -> {
                val totalRows = entries.size + 1
                val rowH = effectiveH / totalRows
                val rowSpan = 1f / totalRows
                for (r in 0 until totalRows) {
                    val rStart = r * rowSpan
                    val localP = ((progress - rStart) / rowSpan).coerceIn(0f, 1f)
                    if (localP <= 0f) break

                    val ry = top + r * rowH
                    val lineP = (localP / 0.80f).coerceIn(0f, 1f)
                    val returnP = ((localP - 0.80f) / 0.20f).coerceIn(0f, 1f)

                    scratch.strokePaint.color = payload.textColorArgb
                    scratch.strokePaint.alpha = (130 * eraseAlpha).roundToInt()
                    scratch.strokePaint.strokeWidth = 2.5f
                    val lineEndX = lerp(left, right, lineP)
                    canvas.drawLine(left, ry + rowH, lineEndX, ry + rowH, scratch.strokePaint)
                    if (localP < 1f) {
                        if (lineP < 1f) {
                            handPt = HandSample(lineEndX, ry + rowH, lift = 0f, velX = 1f)
                        } else if (r + 1 < totalRows) {
                            val easeRet = returnP * returnP * (3f - 2f * returnP)
                            handPt = HandSample(
                                lerp(right, left, easeRet),
                                lerp(ry + rowH, ry + rowH * 2f, easeRet),
                                lift = returnP,
                                velX = -1f
                            )
                        } else {
                            handPt = HandSample(right, ry + rowH, lift = returnP, velX = 0f)
                        }
                    }

                    scratch.labelPaint.color = if (r == 0) payload.colorArgb else payload.textColorArgb
                    scratch.labelPaint.alpha = (alphaInt * (lineP * 1.4f).coerceIn(0f, 1f)).roundToInt()
                    scratch.labelPaint.textSize = (rowH * 0.44f).coerceIn(22f, 34f)
                    if (r == 0) {
                        canvas.drawText("Metric", left + b.width * 0.25f, ry + rowH * 0.65f, scratch.labelPaint)
                        canvas.drawText("Value", left + b.width * 0.75f, ry + rowH * 0.65f, scratch.labelPaint)
                    } else {
                        val e = entries[r - 1]
                        canvas.drawText(e.label, left + b.width * 0.25f, ry + rowH * 0.65f, scratch.labelPaint)
                        canvas.drawText(formatCompactNumber(e.value), left + b.width * 0.75f, ry + rowH * 0.65f, scratch.labelPaint)
                    }
                }
            }
            ChartKind.GAUGE -> {
                val first = entries.first()
                val pct = (first.value / 100f).coerceIn(0f, 1f) * progress
                val radius = (min(b.width, effectiveH) * 0.38f).coerceAtLeast(48f)
                val gaugeCy = top + effectiveH * 0.60f
                val strokeW = (radius * 0.22f).coerceIn(12f, 34f)
                scratch.rectF.set(b.cx - radius, gaugeCy - radius, b.cx + radius, gaugeCy + radius)

                scratch.strokePaint.reset()
                scratch.strokePaint.isAntiAlias = true
                scratch.strokePaint.style = Paint.Style.STROKE
                scratch.strokePaint.strokeCap = Paint.Cap.ROUND
                scratch.strokePaint.strokeWidth = strokeW
                scratch.strokePaint.color = payload.textColorArgb
                scratch.strokePaint.alpha = (38 * eraseAlpha).roundToInt()
                canvas.drawArc(scratch.rectF, 150f, 240f, false, scratch.strokePaint)

                scratch.strokePaint.color = payload.colorArgb
                scratch.strokePaint.alpha = alphaInt
                val sweep = 240f * pct
                canvas.drawArc(scratch.rectF, 150f, sweep, false, scratch.strokePaint)

                val endAngleRad = Math.toRadians((150f + sweep).toDouble())
                handPt = HandSample(
                    b.cx + cos(endAngleRad).toFloat() * radius,
                    gaugeCy + sin(endAngleRad).toFloat() * radius,
                    lift = 0f,
                    velX = 0.5f
                )

                scratch.textPaint.color = payload.textColorArgb
                scratch.textPaint.alpha = alphaInt
                scratch.textPaint.textSize = (radius * 0.44f).coerceIn(24f, 64f)
                scratch.textPaint.textAlign = Paint.Align.CENTER
                canvas.drawText("${(first.value * progress).roundToInt()}%", b.cx, gaugeCy + 10f, scratch.textPaint)
                scratch.labelPaint.color = payload.textColorArgb
                scratch.labelPaint.alpha = (200 * eraseAlpha).roundToInt()
                scratch.labelPaint.textSize = (radius * 0.22f).coerceIn(18f, 28f)
                scratch.labelPaint.textAlign = Paint.Align.CENTER
                canvas.drawText(first.label, b.cx, gaugeCy + radius * 0.58f, scratch.labelPaint)
            }
            ChartKind.FUNNEL -> {
                val n = entries.size
                val stepH = effectiveH / n
                val padY = stepH * 0.10f
                val sliceSpan = 1f / n
                val palette = intArrayOf(payload.colorArgb, payload.accentArgb, 0xFF0D9488.toInt(), 0xFFD97706.toInt(), 0xFF7C3AED.toInt())
                entries.forEachIndexed { i, e ->
                    val localP = ((progress - i * sliceSpan) / sliceSpan).coerceIn(0f, 1f)
                    if (localP <= 0f) return@forEachIndexed
                    val topRatio = (e.value / maxVal).coerceIn(0.26f, 1f)
                    val nextVal = if (i + 1 < n) entries[i + 1].value else e.value * 0.72f
                    val botRatio = (nextVal / maxVal).coerceIn(0.22f, topRatio)
                    val topW = b.width * 0.86f * topRatio * localP
                    val botW = b.width * 0.86f * botRatio * localP
                    val y1 = top + i * stepH + padY
                    val y2 = top + (i + 1) * stepH - padY
                    scratch.scratchPath.rewind()
                    scratch.scratchPath.moveTo(b.cx - topW * 0.5f, y1)
                    scratch.scratchPath.lineTo(b.cx + topW * 0.5f, y1)
                    scratch.scratchPath.lineTo(b.cx + botW * 0.5f, y2)
                    scratch.scratchPath.lineTo(b.cx - botW * 0.5f, y2)
                    scratch.scratchPath.close()

                    scratch.fillPaint.reset()
                    scratch.fillPaint.isAntiAlias = true
                    scratch.fillPaint.style = Paint.Style.FILL
                    scratch.fillPaint.color = palette[i % palette.size]
                    scratch.fillPaint.alpha = (225 * eraseAlpha * localP).roundToInt().coerceIn(0, 255)
                    canvas.drawPath(scratch.scratchPath, scratch.fillPaint)

                    if (localP > 0.45f) {
                        scratch.labelPaint.color = 0xFFFFFFFF.toInt()
                        scratch.labelPaint.alpha = (255 * eraseAlpha).roundToInt()
                        scratch.labelPaint.textSize = (stepH * 0.34f).coerceIn(18f, 28f)
                        scratch.labelPaint.textAlign = Paint.Align.CENTER
                        canvas.drawText("${e.label}: ${formatCompactNumber(e.value)}", b.cx, (y1 + y2) * 0.5f + 8f, scratch.labelPaint)
                    }
                    if (localP < 1f) {
                        handPt = HandSample(b.cx + topW * 0.4f, (y1 + y2) * 0.5f, lift = 0f, velX = 0.5f)
                    }
                }
            }
            ChartKind.TIMELINE -> {
                val n = entries.size
                val lineY = top + effectiveH * 0.44f
                val step = b.width / n
                val startX = left + step * 0.5f
                val endX = right - step * 0.5f
                val lineEnd = lerp(startX, endX, progress)

                scratch.strokePaint.color = payload.colorArgb
                scratch.strokePaint.alpha = alphaInt
                scratch.strokePaint.strokeWidth = 5f
                canvas.drawLine(startX, lineY, lineEnd, lineY, scratch.strokePaint)

                entries.forEachIndexed { i, e ->
                    val threshold = if (n <= 1) 0f else i.toFloat() / (n - 1).toFloat()
                    val localP = ((progress - threshold * 0.85f) / 0.15f).coerceIn(0f, 1f)
                    if (localP <= 0f) return@forEachIndexed
                    val nx = left + step * i + step * 0.5f
                    val r = 18f * localP
                    scratch.fillPaint.reset()
                    scratch.fillPaint.isAntiAlias = true
                    scratch.fillPaint.style = Paint.Style.FILL
                    scratch.fillPaint.color = if (i % 2 == 0) payload.colorArgb else payload.accentArgb
                    scratch.fillPaint.alpha = alphaInt
                    canvas.drawCircle(nx, lineY, r, scratch.fillPaint)

                    scratch.labelPaint.color = payload.textColorArgb
                    scratch.labelPaint.alpha = (alphaInt * localP).roundToInt()
                    scratch.labelPaint.textSize = 24f
                    scratch.labelPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText(e.label, nx, lineY - 34f, scratch.labelPaint)
                    canvas.drawText(formatCompactNumber(e.value), nx, lineY + 48f, scratch.labelPaint)
                }
                if (progress < 1f) {
                    handPt = HandSample(lineEnd, lineY, lift = 0f, velX = 1f)
                }
            }
            ChartKind.KPI -> {
                val cols = entries.size.coerceIn(1, 3)
                val rows = ceil(entries.size / cols.toFloat()).toInt().coerceAtLeast(1)
                val cellW = b.width / cols
                val cellH = effectiveH / rows
                val palette = intArrayOf(payload.colorArgb, payload.accentArgb, 0xFF0D9488.toInt(), 0xFFD97706.toInt())
                entries.forEachIndexed { i, e ->
                    val localP = ((progress - i * 0.12f) / 0.45f).coerceIn(0f, 1f)
                    if (localP <= 0f) return@forEachIndexed
                    val r = i / cols
                    val c = i % cols
                    val cxCell = left + c * cellW + cellW * 0.5f
                    val cyCell = top + r * cellH + cellH * 0.5f
                    val cw = cellW * 0.88f
                    val ch = cellH * 0.82f
                    scratch.rectF.set(cxCell - cw * 0.5f, cyCell - ch * 0.5f, cxCell + cw * 0.5f, cyCell + ch * 0.5f)

                    val tileColor = palette[i % palette.size]
                    scratch.fillPaint.reset()
                    scratch.fillPaint.isAntiAlias = true
                    scratch.fillPaint.style = Paint.Style.FILL
                    scratch.fillPaint.color = tileColor
                    scratch.fillPaint.alpha = (28 * eraseAlpha * localP).roundToInt()
                    canvas.drawRoundRect(scratch.rectF, 18f, 18f, scratch.fillPaint)

                    scratch.strokePaint.color = tileColor
                    scratch.strokePaint.alpha = (180 * eraseAlpha * localP).roundToInt()
                    scratch.strokePaint.strokeWidth = 2.5f
                    canvas.drawRoundRect(scratch.rectF, 18f, 18f, scratch.strokePaint)

                    scratch.textPaint.color = tileColor
                    scratch.textPaint.alpha = (255 * eraseAlpha * localP).roundToInt()
                    scratch.textPaint.textSize = (ch * 0.36f).coerceIn(26f, 52f)
                    scratch.textPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText(formatCompactNumber(e.value * localP), cxCell, cyCell + 4f, scratch.textPaint)

                    scratch.labelPaint.color = payload.textColorArgb
                    scratch.labelPaint.alpha = (220 * eraseAlpha * localP).roundToInt()
                    scratch.labelPaint.textSize = (ch * 0.16f).coerceIn(18f, 26f)
                    scratch.labelPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText(e.label, cxCell, cyCell + ch * 0.32f, scratch.labelPaint)
                }
            }
            ChartKind.SCATTER -> {
                val padL = b.width * 0.12f
                val padR = b.width * 0.06f
                val padT = b.height * 0.08f
                val padB = b.height * 0.14f
                val plotL = left + padL
                val plotR = right - padR
                val plotT = top + padT
                val plotB = bottom - padB
                val plotW = (plotR - plotL).coerceAtLeast(10f)
                val plotH = (plotB - plotT).coerceAtLeast(10f)

                scratch.strokePaint.color = payload.textColorArgb
                scratch.strokePaint.alpha = (160 * eraseAlpha).roundToInt()
                scratch.strokePaint.strokeWidth = 3f
                canvas.drawLine(plotL, plotT, plotL, plotB, scratch.strokePaint)
                canvas.drawLine(plotL, plotB, plotR, plotB, scratch.strokePaint)

                val n = entries.size.coerceAtLeast(1)
                val xs = entries.mapIndexed { i, e -> e.label.toFloatOrNull() ?: i.toFloat() }
                val minX = xs.minOrNull() ?: 0f
                val maxX = xs.maxOrNull() ?: 1f
                val spanX = (maxX - minX).let { if (it < 1e-4f) 1f else it }
                val ys = entries.map { it.value }
                val minY = min(0f, ys.minOrNull() ?: 0f)
                val maxY = (ys.maxOrNull() ?: 1f).let { if (it <= minY) minY + 1f else it }
                val spanY = (maxY - minY).coerceAtLeast(1e-4f)

                val pts = entries.mapIndexed { i, e ->
                    val px = plotL + ((xs[i] - minX) / spanX) * plotW
                    val py = plotB - ((e.value - minY) / spanY) * plotH
                    px to py
                }

                if (pts.size >= 2) {
                    val meanX = pts.map { it.first }.average().toFloat()
                    val meanY = pts.map { it.second }.average().toFloat()
                    var num = 0f
                    var den = 0f
                    pts.forEach { (px, py) ->
                        val dx = px - meanX
                        num += dx * (py - meanY)
                        den += dx * dx
                    }
                    if (den > 1e-3f) {
                        val slope = num / den
                        val yStart = (meanY + slope * (plotL - meanX)).coerceIn(plotT, plotB)
                        val yEnd = (meanY + slope * (plotR - meanX)).coerceIn(plotT, plotB)
                        val trendP = ((progress - 0.55f) / 0.45f).coerceIn(0f, 1f)
                        if (trendP > 0f) {
                            scratch.strokePaint.color = payload.accentArgb
                            scratch.strokePaint.alpha = (200 * eraseAlpha).roundToInt()
                            scratch.strokePaint.strokeWidth = 3f
                            canvas.drawLine(plotL, yStart, lerp(plotL, plotR, trendP), lerp(yStart, yEnd, trendP), scratch.strokePaint)
                        }
                    }
                }

                pts.forEachIndexed { i, (px, py) ->
                    val threshold = if (n <= 1) 0f else i.toFloat() / (n - 1).toFloat()
                    val localP = ((progress - threshold * 0.65f) / 0.35f).coerceIn(0f, 1f)
                    if (localP <= 0f) return@forEachIndexed
                    scratch.fillPaint.reset()
                    scratch.fillPaint.isAntiAlias = true
                    scratch.fillPaint.style = Paint.Style.FILL
                    scratch.fillPaint.color = payload.colorArgb
                    scratch.fillPaint.alpha = (230 * eraseAlpha * localP).roundToInt()
                    canvas.drawCircle(px, py, 10f * localP, scratch.fillPaint)
                    if (localP > 0.7f && n <= 8) {
                        scratch.labelPaint.color = payload.textColorArgb
                        scratch.labelPaint.alpha = (200 * eraseAlpha * localP).roundToInt()
                        scratch.labelPaint.textSize = 20f
                        scratch.labelPaint.textAlign = Paint.Align.CENTER
                        canvas.drawText(entries[i].label, px, plotB + 28f, scratch.labelPaint)
                    }
                    if (progress < 1f) handPt = HandSample(px, py, lift = 0f, velX = 1f)
                }
            }
            ChartKind.HISTOGRAM -> {
                val n = entries.size.coerceAtLeast(1)
                val chartH = effectiveH * 0.74f
                val baseline = bottom - effectiveH * 0.14f
                val plotL = left + b.width * 0.08f
                val plotW = b.width * 0.86f
                val binW = plotW / n

                scratch.strokePaint.color = payload.textColorArgb
                scratch.strokePaint.alpha = (160 * eraseAlpha).roundToInt()
                scratch.strokePaint.strokeWidth = 3f
                canvas.drawLine(plotL, baseline - chartH, plotL, baseline, scratch.strokePaint)
                canvas.drawLine(plotL, baseline, plotL + plotW, baseline, scratch.strokePaint)

                entries.forEachIndexed { i, e ->
                    val localP = ((progress - i * 0.06f) / 0.55f).coerceIn(0f, 1f)
                    if (localP <= 0f) return@forEachIndexed
                    val h = (e.value / maxVal).coerceIn(0f, 1f) * chartH * localP
                    val x0 = plotL + i * binW
                    val x1 = x0 + binW
                    val y0 = baseline - h
                    scratch.fillPaint.reset()
                    scratch.fillPaint.isAntiAlias = true
                    scratch.fillPaint.style = Paint.Style.FILL
                    scratch.fillPaint.color = payload.colorArgb
                    scratch.fillPaint.alpha = (210 * eraseAlpha).roundToInt()
                    canvas.drawRect(x0, y0, x1, baseline, scratch.fillPaint)

                    scratch.strokePaint.color = payload.textColorArgb
                    scratch.strokePaint.alpha = (180 * eraseAlpha).roundToInt()
                    scratch.strokePaint.strokeWidth = 2f
                    canvas.drawRect(x0, y0, x1, baseline, scratch.strokePaint)

                    scratch.labelPaint.color = payload.textColorArgb
                    scratch.labelPaint.alpha = (220 * eraseAlpha * localP).roundToInt()
                    scratch.labelPaint.textSize = 20f
                    scratch.labelPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText(e.label, (x0 + x1) * 0.5f, baseline + 28f, scratch.labelPaint)
                    if (localP > 0.7f) {
                        canvas.drawText(formatCompactNumber(e.value), (x0 + x1) * 0.5f, y0 - 10f, scratch.labelPaint)
                    }
                    if (localP < 1f) handPt = HandSample(x1, y0, lift = 0f, velX = 1f)
                }
            }
            ChartKind.BOX_PLOT -> {
                val sorted = entries.map { it.value }.sorted()
                val minV = sorted.firstOrNull() ?: 0f
                val maxV = sorted.lastOrNull() ?: 100f
                val span = (maxV - minV).let { if (it < 1e-4f) 1f else it }
                fun quantile(q: Float): Float {
                    if (sorted.isEmpty()) return 0f
                    val idx = q * (sorted.size - 1)
                    val lo = idx.toInt().coerceIn(0, sorted.lastIndex)
                    val hi = (lo + 1).coerceIn(0, sorted.lastIndex)
                    return lerp(sorted[lo], sorted[hi], idx - lo)
                }
                val q1 = quantile(0.25f)
                val med = quantile(0.50f)
                val q3 = quantile(0.75f)

                val plotL = left + b.width * 0.10f
                val plotR = right - b.width * 0.10f
                val plotW = (plotR - plotL).coerceAtLeast(10f)
                fun mapX(v: Float) = plotL + ((v - minV) / span) * plotW

                val boxY = b.cy
                val boxH = effectiveH * 0.34f
                val axisY = boxY + boxH * 0.85f

                scratch.strokePaint.color = payload.textColorArgb
                scratch.strokePaint.alpha = (180 * eraseAlpha).roundToInt()
                scratch.strokePaint.strokeWidth = 3f
                canvas.drawLine(plotL, axisY, lerp(plotL, plotR, progress), axisY, scratch.strokePaint)

                val xMin = mapX(minV)
                val xQ1 = mapX(q1)
                val xMed = mapX(med)
                val xQ3 = mapX(q3)
                val xMax = mapX(maxV)

                val pWhisk = (progress / 0.5f).coerceIn(0f, 1f)
                val pBox = ((progress - 0.3f) / 0.7f).coerceIn(0f, 1f)
                if (pWhisk > 0f) {
                    scratch.strokePaint.color = payload.textColorArgb
                    scratch.strokePaint.alpha = (230 * eraseAlpha * pWhisk).roundToInt()
                    scratch.strokePaint.strokeWidth = 4f
                    canvas.drawLine(xMin, boxY, xQ1, boxY, scratch.strokePaint)
                    canvas.drawLine(xQ3, boxY, xMax, boxY, scratch.strokePaint)
                    canvas.drawLine(xMin, boxY - boxH * 0.25f, xMin, boxY + boxH * 0.25f, scratch.strokePaint)
                    canvas.drawLine(xMax, boxY - boxH * 0.25f, xMax, boxY + boxH * 0.25f, scratch.strokePaint)
                }
                if (pBox > 0f) {
                    scratch.rectF.set(xQ1, boxY - boxH * 0.5f, xQ3, boxY + boxH * 0.5f)
                    scratch.fillPaint.reset()
                    scratch.fillPaint.isAntiAlias = true
                    scratch.fillPaint.style = Paint.Style.FILL
                    scratch.fillPaint.color = payload.colorArgb
                    scratch.fillPaint.alpha = (110 * eraseAlpha * pBox).roundToInt()
                    canvas.drawRect(scratch.rectF, scratch.fillPaint)

                    scratch.strokePaint.color = payload.colorArgb
                    scratch.strokePaint.alpha = (240 * eraseAlpha * pBox).roundToInt()
                    scratch.strokePaint.strokeWidth = 4f
                    canvas.drawRect(scratch.rectF, scratch.strokePaint)

                    scratch.strokePaint.color = payload.accentArgb
                    scratch.strokePaint.strokeWidth = 5f
                    canvas.drawLine(xMed, boxY - boxH * 0.5f, xMed, boxY + boxH * 0.5f, scratch.strokePaint)

                    scratch.labelPaint.color = payload.textColorArgb
                    scratch.labelPaint.alpha = (220 * eraseAlpha * pBox).roundToInt()
                    scratch.labelPaint.textSize = 20f
                    scratch.labelPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText(formatCompactNumber(minV), xMin, axisY + 26f, scratch.labelPaint)
                    canvas.drawText("Q1 ${formatCompactNumber(q1)}", xQ1, boxY - boxH * 0.62f, scratch.labelPaint)
                    canvas.drawText("Med ${formatCompactNumber(med)}", xMed, axisY + 26f, scratch.labelPaint)
                    canvas.drawText("Q3 ${formatCompactNumber(q3)}", xQ3, boxY - boxH * 0.62f, scratch.labelPaint)
                    canvas.drawText(formatCompactNumber(maxV), xMax, axisY + 26f, scratch.labelPaint)
                }
                if (progress < 1f) handPt = HandSample(lerp(xMin, xMax, progress), boxY, lift = 0f, velX = 1f)
            }
        }
        return handPt
    }

    private fun drawCounterOp(
        canvas: Canvas,
        op: TimelineOp,
        payload: OpPayload.Counter,
        progress: Float,
        eraseAlpha: Float
    ) {
        val current = lerp(payload.fromValue, payload.toValue, progress)
        val formatted = if (payload.decimals == 0) {
            "${payload.prefix}${current.roundToInt()}${payload.suffix}"
        } else {
            val fmt = String.format(Locale.US, "%.${payload.decimals}f", current)
            "${payload.prefix}$fmt${payload.suffix}"
        }
        val b = op.bounds
        scratch.textPaint.color = payload.colorArgb
        scratch.textPaint.alpha = (255 * eraseAlpha).roundToInt()
        scratch.textPaint.textSize = payload.fontSize
        scratch.textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(formatted, b.cx, b.cy, scratch.textPaint)

        if (!payload.label.isNullOrBlank()) {
            scratch.labelPaint.color = payload.colorArgb
            scratch.labelPaint.alpha = (200 * eraseAlpha).roundToInt()
            scratch.labelPaint.textSize = (payload.fontSize * 0.34f).coerceIn(24f, 40f)
            canvas.drawText(payload.label, b.cx, b.cy + payload.fontSize * 0.52f, scratch.labelPaint)
        }
    }

    private fun getBakedText(payload: OpPayload.Text, fontName: String = "sans"): BakedTextLayout {
        val maxW = payload.maxWidth.roundToInt().coerceAtLeast(100)
        val plainContent = RichTextParser.parse(payload.content).plainText
        val key = TextCacheKey(plainContent, payload.fontSize, maxW, payload.alignCenter, fontName)
        scratch.bakedTextCache.get(key)?.let { return it }
        return TextPathBaker.bake(
            content = plainContent,
            textPaint = scratch.textPaint,
            fontSize = payload.fontSize,
            maxWidth = maxW,
            alignCenter = payload.alignCenter
        ).also { scratch.bakedTextCache.put(key, it) }
    }

    private fun drawTextOp(
        canvas: Canvas,
        op: TimelineOp,
        payload: OpPayload.Text,
        fontName: String,
        progress: Float,
        eraseAlpha: Float,
        effectiveScale: Float,
        motionScale: Float,
        useOrganicHighlight: Boolean = false
    ): HandSample? {
        val b = op.bounds
        val maxW = payload.maxWidth.roundToInt().coerceAtLeast(100)

        if (payload.style == TextAnimStyle.WRITE) {
            if (payload.content.isBlank()) return null
            val baked = getBakedText(payload, fontName)
            val layout = baked.layout
            val left = b.cx - layout.width / 2f
            val top = b.cy - layout.height / 2f
            val baseAlpha = (255 * eraseAlpha).roundToInt()

            if (baked.totalLength <= 0.1f || baked.glyphs.isEmpty() || progress >= 0.999f) {
                scratch.textPaint.textSize = payload.fontSize
                scratch.textPaint.color = payload.colorArgb
                scratch.textPaint.alpha = baseAlpha
                scratch.textPaint.textAlign = Paint.Align.LEFT
                canvas.save()
                canvas.translate(left, top)
                layout.draw(canvas)
                canvas.restore()
                return null
            }

            val targetLen = baked.totalLength * progress.coerceIn(0f, 1f)
            val outlineStrokeW = maxOf(
                (payload.fontSize * 0.042f).coerceIn(1.8f, 4.2f),
                1.4f / effectiveScale.coerceAtLeast(0.2f)
            )
            var penTip: HandSample? = null

            canvas.save()
            canvas.translate(left, top)

            for (glyph in baked.glyphs) {
                if (targetLen <= glyph.travelStartCumulative) break

                // Lifted glide between letters / spaces / line breaks
                if (targetLen < glyph.drawStartCumulative) {
                    val travelSpan = (glyph.drawStartCumulative - glyph.travelStartCumulative).coerceAtLeast(1f)
                    val t = ((targetLen - glyph.travelStartCumulative) / travelSpan).coerceIn(0f, 1f)
                    val easeT = t * t * (3f - 2f * t)
                    val gx = lerp(glyph.prevEndX, glyph.firstStartX, easeT)
                    val gy = lerp(glyph.prevEndY, glyph.firstStartY, easeT)
                    penTip = HandSample(
                        x = left + gx,
                        y = top + gy,
                        lift = t,
                        velX = ((glyph.firstStartX - glyph.prevEndX) / 240f).coerceIn(-1f, 1f)
                    )
                    break
                }

                // Fallback for bitmap/color emoji glyphs without vector outlines
                if (glyph.fallbackText != null) {
                    val glyphProg = ((targetLen - glyph.drawStartCumulative) / glyph.drawLength.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    scratch.textPaint.textSize = payload.fontSize
                    scratch.textPaint.color = payload.colorArgb
                    scratch.textPaint.alpha = (baseAlpha * glyphProg).roundToInt()
                    scratch.textPaint.textAlign = Paint.Align.LEFT
                    canvas.drawText(glyph.fallbackText, glyph.fallbackX, glyph.fallbackBaselineY, scratch.textPaint)
                    if (glyphProg < 1f) {
                        val px = lerp(glyph.firstStartX, glyph.lastEndX, glyphProg)
                        penTip = HandSample(left + px, top + glyph.firstStartY, lift = 0f, velX = 0.4f)
                    }
                    continue
                }

                // Finished letter -> solid crisp glyph fill
                if (targetLen >= glyph.drawEndCumulative - 0.1f) {
                    scratch.fillPaint.color = payload.colorArgb
                    scratch.fillPaint.alpha = baseAlpha
                    canvas.drawPath(glyph.fullPath, scratch.fillPaint)
                    continue
                }

                // Actively tracing this letter's actual glyph contours with PathMeasure
                val glyphProg = ((targetLen - glyph.drawStartCumulative) / glyph.drawLength.coerceAtLeast(1f)).coerceIn(0f, 1f)
                val fillStart = 0.72f
                val fillProg = if (glyphProg > fillStart) {
                    ((glyphProg - fillStart) / (1f - fillStart)).coerceIn(0f, 1f)
                } else 0f

                if (fillProg > 0f) {
                    scratch.fillPaint.color = payload.colorArgb
                    scratch.fillPaint.alpha = (baseAlpha * fillProg).roundToInt()
                    canvas.drawPath(glyph.fullPath, scratch.fillPaint)
                }

                val strokeAlpha = (baseAlpha * (1f - fillProg * 0.85f)).roundToInt()
                scratch.strokePaint.color = payload.colorArgb
                scratch.strokePaint.alpha = strokeAlpha
                scratch.strokePaint.strokeWidth = outlineStrokeW

                for (c in glyph.contours) {
                    if (targetLen <= c.travelStartCumulative) break

                    if (targetLen < c.drawStartCumulative) {
                        val cSpan = (c.drawStartCumulative - c.travelStartCumulative).coerceAtLeast(1f)
                        val t = ((targetLen - c.travelStartCumulative) / cSpan).coerceIn(0f, 1f)
                        val easeT = t * t * (3f - 2f * t)
                        val gx = lerp(c.prevEndX, c.startX, easeT)
                        val gy = lerp(c.prevEndY, c.startY, easeT)
                        penTip = HandSample(
                            x = left + gx,
                            y = top + gy,
                            lift = t,
                            velX = ((c.startX - c.prevEndX) / 200f).coerceIn(-1f, 1f)
                        )
                        break
                    }

                    val localLen = (targetLen - c.drawStartCumulative).coerceIn(0f, c.length)
                    if (localLen >= c.length - 0.5f) {
                        if (strokeAlpha > 2) {
                            canvas.drawPath(c.path, scratch.strokePaint)
                        }
                    } else {
                        if (strokeAlpha > 2) {
                            scratch.scratchPath.rewind()
                            scratch.pathMeasure.setPath(c.path, false)
                            scratch.pathMeasure.getSegment(0f, localLen, scratch.scratchPath, true)
                            canvas.drawPath(scratch.scratchPath, scratch.strokePaint)
                        } else {
                            scratch.pathMeasure.setPath(c.path, false)
                        }

                        scratch.pathMeasure.getPosTan(localLen, scratch.pos, scratch.tan)
                        penTip = HandSample(
                            x = left + scratch.pos[0],
                            y = top + scratch.pos[1],
                            lift = 0f,
                            velX = scratch.tan[0]
                        )
                        break
                    }
                }
            }

            canvas.restore()
            return penTip
        }

        val parsed = RichTextParser.parse(payload.content)
        val displayPlain = if (payload.style == TextAnimStyle.TYPE) {
            val count = (parsed.plainText.length * progress).roundToInt().coerceIn(0, parsed.plainText.length)
            parsed.plainText.substring(0, count)
        } else {
            parsed.plainText
        }
        if (displayPlain.isEmpty()) return HandSample(b.cx, b.cy, 0f, 0f)

        val charSeq: CharSequence = if (!parsed.hasMarkup) {
            displayPlain
        } else {
            buildRichSpannable(parsed.runs, displayPlain.length)
        }

        scratch.textPaint.textSize = payload.fontSize
        scratch.textPaint.color = payload.colorArgb
        scratch.textPaint.textAlign = Paint.Align.LEFT

        val key = TextCacheKey(payload.content + ":" + displayPlain.length, payload.fontSize, maxW, payload.alignCenter, fontName)
        val layout = scratch.textCache.get(key) ?: StaticLayout.Builder
            .obtain(charSeq, 0, charSeq.length, scratch.textPaint, maxW)
            .setAlignment(if (payload.alignCenter) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .build()
            .also { scratch.textCache.put(key, it) }

        val lw = layout.width.toFloat()
        val lh = layout.height.toFloat()
        val left = b.cx - lw / 2f
        val top = b.cy - lh / 2f

        val alpha = when (payload.style) {
            TextAnimStyle.FADE, TextAnimStyle.POP -> (255 * progress * eraseAlpha).roundToInt()
            else -> (255 * eraseAlpha).roundToInt()
        }
        scratch.textPaint.alpha = alpha

        canvas.save()
        if (payload.style == TextAnimStyle.POP) {
            val bounceDelta = (0.3f * motionScale).coerceIn(0f, 0.75f)
            val s = (1f - bounceDelta) + bounceDelta * op.easing.apply(progress)
            canvas.translate(b.cx, b.cy)
            canvas.scale(s, s)
            canvas.translate(-b.cx, -b.cy)
        }

        var highlightTip: HandSample? = null
        if (payload.style == TextAnimStyle.HIGHLIGHT && layout.lineCount > 0) {
            val padX = payload.fontSize * 0.16f
            val lineWidths = FloatArray(layout.lineCount) { i ->
                (layout.getLineRight(i) - layout.getLineLeft(i)).coerceAtLeast(1f)
            }
            val totalSpanW = lineWidths.sum().coerceAtLeast(1f)
            var targetSpan = totalSpanW * progress.coerceIn(0f, 1f)

            scratch.fillPaint.color = payload.highlightArgb
            scratch.fillPaint.alpha = (165 * eraseAlpha).roundToInt()

            for (i in 0 until layout.lineCount) {
                if (targetSpan <= 0f) break
                val lineW = lineWidths[i]
                val frac = (targetSpan / lineW).coerceIn(0f, 1f)
                val lx = left + layout.getLineLeft(i) - padX
                val rx = left + layout.getLineLeft(i) + (lineW + padX * 2f) * frac
                val lTop = top + layout.getLineTop(i) + 4f
                val lBot = top + layout.getLineBottom(i) - 4f
                scratch.rectF.set(lx, lTop, rx, lBot)
                if (useOrganicHighlight) {
                    MaterialEffects.drawWatercolorWash(
                        canvas = canvas,
                        rect = scratch.rectF,
                        colorArgb = payload.highlightArgb,
                        seed = op.opId.hashCode().toLong() + i * 31L,
                        paint = scratch.fillPaint
                    )
                } else {
                    canvas.drawRoundRect(scratch.rectF, 8f, 8f, scratch.fillPaint)
                }
                if (frac < 1f || i == layout.lineCount - 1) {
                    if (progress < 1f) {
                        highlightTip = HandSample(rx, (lTop + lBot) * 0.5f, lift = 0f, velX = 0.7f)
                    }
                }
                targetSpan -= lineW
            }
        }

        canvas.translate(left, top)
        layout.draw(canvas)
        canvas.restore()
        return highlightTip
    }

    private fun drawCalloutOp(
        canvas: Canvas,
        payload: OpPayload.Callout,
        progress: Float,
        eraseAlpha: Float,
        effectiveScale: Float,
        motionScale: Float,
        useOrganicHighlight: Boolean = false
    ): HandSample? {
        val alphaInt = (255 * eraseAlpha).roundToInt()

        // Measure badge pill first so the arrow tail begins cleanly outside the pill border
        scratch.labelPaint.textSize = 32f
        val tw = scratch.labelPaint.measureText(payload.content) + 42f
        val pillHalfW = tw * 0.5f
        val pillHalfH = 28f
        val pillPad = 6f

        val rawDx = payload.toX - payload.fromX
        val rawDy = payload.toY - payload.fromY
        val rawDist = kotlin.math.hypot(rawDx, rawDy)
        val (startX, startY) = if (rawDist > 1f) {
            val ux = rawDx / rawDist
            val uy = rawDy / rawDist
            val tx = if (kotlin.math.abs(ux) > 1e-5f) (pillHalfW + pillPad) / kotlin.math.abs(ux) else Float.POSITIVE_INFINITY
            val ty = if (kotlin.math.abs(uy) > 1e-5f) (pillHalfH + pillPad) / kotlin.math.abs(uy) else Float.POSITIVE_INFINITY
            val exitDist = minOf(tx, ty).coerceAtMost((rawDist - 20f).coerceAtLeast(0f))
            (payload.fromX + ux * exitDist) to (payload.fromY + uy * exitDist)
        } else {
            payload.fromX to payload.fromY
        }

        val dx = payload.toX - startX
        val dy = payload.toY - startY
        val chord = kotlin.math.hypot(dx, dy).coerceAtLeast(1f)
        val bow = minOf(36f, chord * 0.20f) * motionScale
        val (ctrlX, ctrlY) = if (kotlin.math.abs(dx) >= kotlin.math.abs(dy)) {
            ((startX + payload.toX) * 0.5f) to ((startY + payload.toY) * 0.5f - bow)
        } else {
            val sideSign = if (dx >= 0f) 1f else -1f
            ((startX + payload.toX) * 0.5f + sideSign * bow) to ((startY + payload.toY) * 0.5f)
        }

        scratch.measurePath.rewind()
        scratch.measurePath.moveTo(startX, startY)
        scratch.measurePath.quadTo(ctrlX, ctrlY, payload.toX, payload.toY)

        val arrowProg = ((progress - 0.15f) / 0.85f).coerceIn(0f, 1f)
        scratch.pathMeasure.setPath(scratch.measurePath, false)
        val total = scratch.pathMeasure.length
        val curLen = total * arrowProg
        scratch.scratchPath.rewind()
        scratch.pathMeasure.getSegment(0f, curLen, scratch.scratchPath, true)

        scratch.strokePaint.color = payload.colorArgb
        scratch.strokePaint.alpha = alphaInt
        scratch.strokePaint.strokeWidth = maxOf(5.5f, 1.8f / effectiveScale.coerceAtLeast(0.2f))
        canvas.drawPath(scratch.scratchPath, scratch.strokePaint)

        scratch.pathMeasure.getPosTan(curLen, scratch.pos, scratch.tan)
        if (arrowProg > 0.82f) {
            drawArrowHead(canvas, scratch.pos[0], scratch.pos[1], scratch.tan[0], scratch.tan[1], payload.colorArgb, alphaInt, 20f)
        }

        // Badge pill at callout origin
        val badgeProg = (progress / 0.35f).coerceIn(0f, 1f)
        val badgeAlpha = (alphaInt * badgeProg).roundToInt()
        scratch.fillPaint.color = payload.colorArgb
        scratch.fillPaint.alpha = badgeAlpha
        scratch.rectF.set(payload.fromX - pillHalfW, payload.fromY - pillHalfH, payload.fromX + pillHalfW, payload.fromY + pillHalfH)
        canvas.drawRoundRect(scratch.rectF, 24f, 24f, scratch.fillPaint)

        scratch.labelPaint.color = Color.WHITE
        scratch.labelPaint.alpha = badgeAlpha
        canvas.drawText(payload.content, payload.fromX, payload.fromY + 11f, scratch.labelPaint)

        return HandSample(scratch.pos[0], scratch.pos[1], lift = 0f, velX = scratch.tan[0])
    }

    private fun drawConnectOp(
        canvas: Canvas,
        payload: OpPayload.Connect,
        progress: Float,
        eraseAlpha: Float,
        effectiveScale: Float,
        motionScale: Float,
        timeNs: Long,
        fontName: String
    ): HandSample? {
        val alphaInt = (255 * eraseAlpha).roundToInt()
        scratch.measurePath.rewind()
        scratch.measurePath.moveTo(payload.fromX, payload.fromY)
        when (payload.routeMode) {
            "elbow" -> {
                val midX = (payload.fromX + payload.toX) * 0.5f
                scratch.measurePath.lineTo(midX, payload.fromY)
                scratch.measurePath.lineTo(midX, payload.toY)
                scratch.measurePath.lineTo(payload.toX, payload.toY)
            }
            "curved", "arc" -> {
                val dx = payload.toX - payload.fromX
                val dy = payload.toY - payload.fromY
                val chord = kotlin.math.hypot(dx, dy).coerceAtLeast(1f)
                val bowFactor = if (payload.routeMode == "arc") 0.30f else 0.18f
                val maxBow = if (payload.routeMode == "arc") 110f else 56f
                val bow = minOf(maxBow, chord * bowFactor) * motionScale
                if (kotlin.math.abs(dx) >= kotlin.math.abs(dy) * 0.5f) {
                    val midX = (payload.fromX + payload.toX) * 0.5f
                    val midY = (payload.fromY + payload.toY) * 0.5f - bow
                    scratch.measurePath.quadTo(midX, midY, payload.toX, payload.toY)
                } else {
                    val sideSign = if (dx >= 0f) 1f else -1f
                    val midX = (payload.fromX + payload.toX) * 0.5f + sideSign * bow
                    val midY = (payload.fromY + payload.toY) * 0.5f
                    scratch.measurePath.quadTo(midX, midY, payload.toX, payload.toY)
                }
            }
            else -> scratch.measurePath.lineTo(payload.toX, payload.toY)
        }

        scratch.pathMeasure.setPath(scratch.measurePath, false)
        val totalLen = scratch.pathMeasure.length
        val curLen = totalLen * progress
        scratch.scratchPath.rewind()
        scratch.pathMeasure.getSegment(0f, curLen, scratch.scratchPath, true)

        scratch.strokePaint.color = payload.colorArgb
        scratch.strokePaint.alpha = alphaInt
        scratch.strokePaint.strokeWidth = maxOf(5f, 1.6f / effectiveScale.coerceAtLeast(0.2f))
        val useDash = payload.dashed || payload.flow
        if (useDash) {
            val phase = if (payload.flow) -((timeNs / 1_000_000_000.0) * 60.0).toFloat() % 30f else 0f
            scratch.strokePaint.pathEffect = DashPathEffect(floatArrayOf(18f, 12f), phase)
        }
        canvas.drawPath(scratch.scratchPath, scratch.strokePaint)
        if (useDash) {
            scratch.strokePaint.pathEffect = null
        }

        if ((payload.arrowMode == "both" || payload.arrowMode == "start") && progress > 0.12f) {
            scratch.pathMeasure.getPosTan(0f, scratch.pos, scratch.tan)
            drawConnectHead(canvas, scratch.pos[0], scratch.pos[1], -scratch.tan[0], -scratch.tan[1], payload.colorArgb, alphaInt, 18f, payload.headStyle)
        }

        scratch.pathMeasure.getPosTan(curLen, scratch.pos, scratch.tan)
        if ((payload.arrowMode == "end" || payload.arrowMode == "both") && progress > 0.78f) {
            drawConnectHead(canvas, scratch.pos[0], scratch.pos[1], scratch.tan[0], scratch.tan[1], payload.colorArgb, alphaInt, 18f, payload.headStyle)
        }

        if (!payload.label.isNullOrBlank() && progress > 0.45f) {
            val lblAlpha = (((progress - 0.45f) / 0.35f).coerceIn(0f, 1f) * alphaInt).roundToInt()
            val midPos = FloatArray(2)
            scratch.pathMeasure.getPosTan(totalLen * 0.5f, midPos, null)
            scratch.labelPaint.reset()
            scratch.labelPaint.isAntiAlias = true
            scratch.labelPaint.typeface = Typeface.create(resolveTypeface(fontName, bold = true), Typeface.BOLD)
            scratch.labelPaint.textSize = 24f
            scratch.labelPaint.textAlign = Paint.Align.CENTER
            val tw = scratch.labelPaint.measureText(payload.label)
            val padX = 16f
            val pillH = 38f
            scratch.rectF.set(midPos[0] - tw * 0.5f - padX, midPos[1] - pillH * 0.5f, midPos[0] + tw * 0.5f + padX, midPos[1] + pillH * 0.5f)
            scratch.fillPaint.reset()
            scratch.fillPaint.isAntiAlias = true
            scratch.fillPaint.style = Paint.Style.FILL
            scratch.fillPaint.color = 0xFFFBF8F1.toInt()
            scratch.fillPaint.alpha = lblAlpha
            canvas.drawRoundRect(scratch.rectF, 14f, 14f, scratch.fillPaint)
            scratch.strokePaint.color = payload.colorArgb
            scratch.strokePaint.alpha = lblAlpha
            scratch.strokePaint.strokeWidth = 2.2f
            canvas.drawRoundRect(scratch.rectF, 14f, 14f, scratch.strokePaint)
            scratch.labelPaint.color = payload.colorArgb
            scratch.labelPaint.alpha = lblAlpha
            canvas.drawText(payload.label, midPos[0], midPos[1] + 8f, scratch.labelPaint)
        }
        return HandSample(scratch.pos[0], scratch.pos[1], lift = 0f, velX = scratch.tan[0])
    }

    private fun drawConnectHead(
        canvas: Canvas,
        x: Float,
        y: Float,
        tx: Float,
        ty: Float,
        colorArgb: Int,
        alphaInt: Int,
        size: Float,
        headStyle: String
    ) {
        when (headStyle) {
            "dot" -> {
                scratch.fillPaint.reset()
                scratch.fillPaint.isAntiAlias = true
                scratch.fillPaint.style = Paint.Style.FILL
                scratch.fillPaint.color = colorArgb
                scratch.fillPaint.alpha = alphaInt
                canvas.drawCircle(x, y, size * 0.42f, scratch.fillPaint)
            }
            "diamond" -> {
                val len = kotlin.math.hypot(tx, ty).coerceAtLeast(1e-4f)
                val ux = tx / len
                val uy = ty / len
                val px = -uy
                val py = ux
                val backX = x - ux * size * 0.65f
                val backY = y - uy * size * 0.65f
                val tailX = x - ux * size * 1.3f
                val tailY = y - uy * size * 1.3f
                val wing = size * 0.45f
                scratch.scratchPath.rewind()
                scratch.scratchPath.moveTo(x, y)
                scratch.scratchPath.lineTo(backX + px * wing, backY + py * wing)
                scratch.scratchPath.lineTo(tailX, tailY)
                scratch.scratchPath.lineTo(backX - px * wing, backY - py * wing)
                scratch.scratchPath.close()
                scratch.fillPaint.reset()
                scratch.fillPaint.isAntiAlias = true
                scratch.fillPaint.style = Paint.Style.FILL
                scratch.fillPaint.color = colorArgb
                scratch.fillPaint.alpha = alphaInt
                canvas.drawPath(scratch.scratchPath, scratch.fillPaint)
            }
            "open" -> {
                val len = kotlin.math.hypot(tx, ty).coerceAtLeast(1e-4f)
                val ux = tx / len
                val uy = ty / len
                val px = -uy
                val py = ux
                val backX = x - ux * size
                val backY = y - uy * size
                val wing = size * 0.55f
                scratch.scratchPath.rewind()
                scratch.scratchPath.moveTo(backX + px * wing, backY + py * wing)
                scratch.scratchPath.lineTo(x, y)
                scratch.scratchPath.lineTo(backX - px * wing, backY - py * wing)
                scratch.strokePaint.color = colorArgb
                scratch.strokePaint.alpha = alphaInt
                canvas.drawPath(scratch.scratchPath, scratch.strokePaint)
            }
            else -> drawArrowHead(canvas, x, y, tx, ty, colorArgb, alphaInt, size)
        }
    }

    private fun drawCardOp(
        canvas: Canvas,
        op: TimelineOp,
        payload: OpPayload.Card,
        progress: Float,
        eraseAlpha: Float,
        fontName: String
    ) {
        val alphaF = (progress * eraseAlpha).coerceIn(0f, 1f)
        if (alphaF <= 0.01f) return
        val b = op.bounds
        val left = b.cx - b.width * 0.5f
        val top = b.cy - b.height * 0.5f
        val right = b.cx + b.width * 0.5f
        val bottom = b.cy + b.height * 0.5f
        val scale = 0.94f + 0.06f * progress

        canvas.save()
        canvas.scale(scale, scale, b.cx, b.cy)
        scratch.rectF.set(left, top, right, bottom)

        if (alphaF > 0.35f && Color.alpha(payload.fillArgb) > 10) {
            MaterialEffects.drawShadowForRect(canvas, scratch.rectF, payload.cornerRadius, op.visualStyle.shadow, payload.fillArgb, scratch.fillPaint)
        }

        val isTorn = op.visualStyle.material == MaterialKind.TORN_PAPER
        val tornPath = if (isTorn) MaterialEffects.tornPaperRectPath(scratch.rectF, op.opId.hashCode().toLong()) else null

        if (Color.alpha(payload.fillArgb) > 0) {
            scratch.fillPaint.reset()
            scratch.fillPaint.isAntiAlias = true
            scratch.fillPaint.style = Paint.Style.FILL
            scratch.fillPaint.color = payload.fillArgb
            val matAlpha = if (op.visualStyle.material == MaterialKind.GLASS) 0.58f else 1f
            scratch.fillPaint.alpha = (Color.alpha(payload.fillArgb) * alphaF * matAlpha).roundToInt().coerceIn(0, 255)
            if (tornPath != null) {
                canvas.drawPath(tornPath, scratch.fillPaint)
            } else {
                canvas.drawRoundRect(scratch.rectF, payload.cornerRadius, payload.cornerRadius, scratch.fillPaint)
            }
            when (op.visualStyle.material) {
                MaterialKind.PAPER, MaterialKind.TORN_PAPER -> MaterialEffects.applyPaperTextureOverlay(canvas, scratch.rectF, payload.cornerRadius, isOval = false, paint = scratch.fillPaint)
                MaterialKind.CHALK -> MaterialEffects.applyChalkTextureOverlay(canvas, scratch.rectF, payload.cornerRadius, isOval = false, paint = scratch.fillPaint)
                MaterialKind.GLASS -> MaterialEffects.drawGlassHighlight(canvas, scratch.rectF, payload.cornerRadius, isOval = false, paint = scratch.strokePaint)
                else -> Unit
            }
        }

        if (payload.borderWidth > 0.1f) {
            scratch.strokePaint.reset()
            scratch.strokePaint.isAntiAlias = true
            scratch.strokePaint.style = Paint.Style.STROKE
            scratch.strokePaint.strokeWidth = payload.borderWidth
            scratch.strokePaint.color = payload.borderArgb
            scratch.strokePaint.alpha = (255 * alphaF).roundToInt()
            if (tornPath != null) {
                canvas.drawPath(tornPath, scratch.strokePaint)
            } else {
                canvas.drawRoundRect(scratch.rectF, payload.cornerRadius, payload.cornerRadius, scratch.strokePaint)
            }
        }

        if (!payload.title.isNullOrBlank()) {
            val titlePaint = scratch.textPaint
            titlePaint.reset()
            titlePaint.isAntiAlias = true
            titlePaint.typeface = Typeface.create(resolveTypeface(fontName, bold = true), Typeface.BOLD)
            titlePaint.textSize = 30f
            titlePaint.color = payload.titleColorArgb
            titlePaint.alpha = (255 * alphaF).roundToInt()
            titlePaint.textAlign = Paint.Align.CENTER
            canvas.drawText(payload.title, b.cx, top + 46f, titlePaint)

            if (payload.headerDivider) {
                scratch.strokePaint.reset()
                scratch.strokePaint.isAntiAlias = true
                scratch.strokePaint.style = Paint.Style.STROKE
                scratch.strokePaint.strokeWidth = 2f
                scratch.strokePaint.color = payload.borderArgb
                scratch.strokePaint.alpha = (95 * alphaF).roundToInt()
                canvas.drawLine(left + 24f, top + 62f, right - 24f, top + 62f, scratch.strokePaint)
            }
        }
        canvas.restore()
    }

    private fun drawShapeOp(
        canvas: Canvas,
        op: TimelineOp,
        payload: OpPayload.Shape,
        progress: Float,
        eraseAlpha: Float,
        effectiveScale: Float
    ): HandSample? {
        val alphaF = (progress * eraseAlpha).coerceIn(0f, 1f)
        if (alphaF <= 0.01f) return null
        val b = op.bounds
        val left = b.cx - b.width * 0.5f
        val top = b.cy - b.height * 0.5f
        val right = b.cx + b.width * 0.5f
        val bottom = b.cy + b.height * 0.5f
        val alphaInt = (255 * alphaF).roundToInt()

        scratch.rectF.set(left, top, right, bottom)
        val isOval = payload.kind == ShapeKind.CIRCLE || payload.kind == ShapeKind.ELLIPSE || payload.kind == ShapeKind.DOT
        val baseFill = payload.fillArgb ?: payload.strokeArgb

        if (op.visualStyle.shadow != ShadowStyle.NONE && alphaF > 0.35f && payload.kind != ShapeKind.DIVIDER && payload.kind != ShapeKind.BRACE) {
            if (isOval) {
                MaterialEffects.drawShadowForOval(canvas, scratch.rectF, op.visualStyle.shadow, baseFill, scratch.fillPaint)
            } else {
                val r = if (payload.kind == ShapeKind.PILL) minOf(b.width, b.height) * 0.5f else payload.cornerRadius
                MaterialEffects.drawShadowForRect(canvas, scratch.rectF, r, op.visualStyle.shadow, baseFill, scratch.fillPaint)
            }
        }

        scratch.strokePaint.reset()
        scratch.strokePaint.isAntiAlias = true
        scratch.strokePaint.style = Paint.Style.STROKE
        scratch.strokePaint.strokeWidth = payload.strokeWidth
        scratch.strokePaint.strokeCap = Paint.Cap.ROUND
        scratch.strokePaint.strokeJoin = Paint.Join.ROUND
        scratch.strokePaint.color = payload.strokeArgb
        scratch.strokePaint.alpha = alphaInt
        if (payload.dashed) {
            scratch.strokePaint.pathEffect = DashPathEffect(floatArrayOf(16f, 12f), 0f)
        }

        when (payload.kind) {
            ShapeKind.RECT, ShapeKind.PILL -> {
                val r = if (payload.kind == ShapeKind.PILL) minOf(b.width, b.height) * 0.5f else payload.cornerRadius
                val tornPath = if (op.visualStyle.material == MaterialKind.TORN_PAPER) {
                    MaterialEffects.tornPaperRectPath(scratch.rectF, op.opId.hashCode().toLong())
                } else null
                payload.fillArgb?.let { fc ->
                    if (op.visualStyle.material == MaterialKind.WATERCOLOR) {
                        MaterialEffects.drawWatercolorWash(canvas, scratch.rectF, fc, op.opId.hashCode().toLong(), scratch.fillPaint, progress)
                    } else {
                        scratch.fillPaint.reset()
                        scratch.fillPaint.isAntiAlias = true
                        scratch.fillPaint.style = Paint.Style.FILL
                        scratch.fillPaint.color = fc
                        val matAlpha = if (op.visualStyle.material == MaterialKind.GLASS) 0.58f else 1f
                        scratch.fillPaint.alpha = (Color.alpha(fc) * alphaF * matAlpha).roundToInt().coerceIn(0, 255)
                        if (tornPath != null) {
                            canvas.drawPath(tornPath, scratch.fillPaint)
                        } else {
                            canvas.drawRoundRect(scratch.rectF, r, r, scratch.fillPaint)
                        }
                        when (op.visualStyle.material) {
                            MaterialKind.PAPER, MaterialKind.TORN_PAPER -> MaterialEffects.applyPaperTextureOverlay(canvas, scratch.rectF, r, isOval = false, paint = scratch.fillPaint)
                            MaterialKind.CHALK -> MaterialEffects.applyChalkTextureOverlay(canvas, scratch.rectF, r, isOval = false, paint = scratch.fillPaint)
                            MaterialKind.GLASS -> MaterialEffects.drawGlassHighlight(canvas, scratch.rectF, r, isOval = false, paint = scratch.strokePaint)
                            else -> Unit
                        }
                    }
                }
                if (payload.strokeWidth > 0.1f) {
                    if (tornPath != null) {
                        canvas.drawPath(tornPath, scratch.strokePaint)
                    } else {
                        canvas.drawRoundRect(scratch.rectF, r, r, scratch.strokePaint)
                    }
                }
            }
            ShapeKind.CIRCLE, ShapeKind.ELLIPSE, ShapeKind.DOT -> {
                payload.fillArgb?.let { fc ->
                    scratch.fillPaint.reset()
                    scratch.fillPaint.isAntiAlias = true
                    scratch.fillPaint.style = Paint.Style.FILL
                    scratch.fillPaint.color = fc
                    val matAlpha = if (op.visualStyle.material == MaterialKind.GLASS) 0.58f else 1f
                    scratch.fillPaint.alpha = (Color.alpha(fc) * alphaF * matAlpha).roundToInt().coerceIn(0, 255)
                    canvas.drawOval(scratch.rectF, scratch.fillPaint)
                    when (op.visualStyle.material) {
                        MaterialKind.PAPER, MaterialKind.TORN_PAPER -> MaterialEffects.applyPaperTextureOverlay(canvas, scratch.rectF, 0f, isOval = true, paint = scratch.fillPaint)
                        MaterialKind.CHALK -> MaterialEffects.applyChalkTextureOverlay(canvas, scratch.rectF, 0f, isOval = true, paint = scratch.fillPaint)
                        MaterialKind.GLASS -> MaterialEffects.drawGlassHighlight(canvas, scratch.rectF, 0f, isOval = true, paint = scratch.strokePaint)
                        else -> Unit
                    }
                }
                if (payload.kind != ShapeKind.DOT && payload.strokeWidth > 0.1f) {
                    canvas.drawOval(scratch.rectF, scratch.strokePaint)
                }
            }
            ShapeKind.DIVIDER -> {
                if (b.width >= b.height) {
                    val endX = left + b.width * progress
                    canvas.drawLine(left, b.cy, endX, b.cy, scratch.strokePaint)
                } else {
                    val endY = top + b.height * progress
                    canvas.drawLine(b.cx, top, b.cx, endY, scratch.strokePaint)
                }
            }
            ShapeKind.ORBITAL -> {
                val maxR = minOf(b.width, b.height) * 0.5f * progress
                val ringCount = payload.rings.coerceIn(1, 8)
                val fillBase = payload.fillArgb ?: payload.strokeArgb
                for (i in ringCount downTo 1) {
                    val r = maxR * (i.toFloat() / ringCount)
                    scratch.fillPaint.reset()
                    scratch.fillPaint.isAntiAlias = true
                    scratch.fillPaint.style = Paint.Style.FILL
                    scratch.fillPaint.color = fillBase
                    scratch.fillPaint.alpha = ((38 + (ringCount - i) * 24) * alphaF).roundToInt().coerceIn(10, 140)
                    canvas.drawCircle(b.cx, b.cy, r, scratch.fillPaint)
                    if (payload.dashed || i == ringCount) {
                        scratch.strokePaint.alpha = (160 * alphaF).roundToInt()
                        canvas.drawCircle(b.cx, b.cy, r, scratch.strokePaint)
                    }
                }
                if (payload.showNucleus) {
                    scratch.fillPaint.reset()
                    scratch.fillPaint.isAntiAlias = true
                    scratch.fillPaint.style = Paint.Style.FILL
                    scratch.fillPaint.color = 0xFFE53E3E.toInt()
                    scratch.fillPaint.alpha = alphaInt
                    canvas.drawCircle(b.cx, b.cy, (maxR * 0.18f).coerceAtLeast(8f), scratch.fillPaint)
                }
            }
            ShapeKind.BRACE -> {
                scratch.measurePath.rewind()
                when (payload.direction) {
                    "left" -> {
                        scratch.measurePath.moveTo(right, top)
                        scratch.measurePath.cubicTo(b.cx, top, b.cx, b.cy - b.height * 0.12f, left, b.cy)
                        scratch.measurePath.cubicTo(b.cx, b.cy + b.height * 0.12f, b.cx, bottom, right, bottom)
                    }
                    "up" -> {
                        scratch.measurePath.moveTo(left, bottom)
                        scratch.measurePath.cubicTo(left, b.cy, b.cx - b.width * 0.12f, b.cy, b.cx, top)
                        scratch.measurePath.cubicTo(b.cx + b.width * 0.12f, b.cy, right, b.cy, right, bottom)
                    }
                    "down" -> {
                        scratch.measurePath.moveTo(left, top)
                        scratch.measurePath.cubicTo(left, b.cy, b.cx - b.width * 0.12f, b.cy, b.cx, bottom)
                        scratch.measurePath.cubicTo(b.cx + b.width * 0.12f, b.cy, right, b.cy, right, top)
                    }
                    else -> {
                        scratch.measurePath.moveTo(left, top)
                        scratch.measurePath.cubicTo(b.cx, top, b.cx, b.cy - b.height * 0.12f, right, b.cy)
                        scratch.measurePath.cubicTo(b.cx, b.cy + b.height * 0.12f, b.cx, bottom, left, bottom)
                    }
                }
                scratch.pathMeasure.setPath(scratch.measurePath, false)
                scratch.scratchPath.rewind()
                scratch.pathMeasure.getSegment(0f, scratch.pathMeasure.length * progress, scratch.scratchPath, true)
                canvas.drawPath(scratch.scratchPath, scratch.strokePaint)
            }
            ShapeKind.TRIANGLE, ShapeKind.DIAMOND, ShapeKind.HEXAGON, ShapeKind.STAR,
            ShapeKind.ARROW_BLOCK, ShapeKind.CHEVRON, ShapeKind.SPEECH_BUBBLE,
            ShapeKind.THOUGHT_BUBBLE, ShapeKind.CLOUD, ShapeKind.BANNER,
            ShapeKind.CYLINDER, ShapeKind.BLOB, ShapeKind.LENS_CONVEX, ShapeKind.PRISM -> {
                val path = buildCustomShapePath(payload, left, top, right, bottom, b.cx, b.cy, b.width, b.height)
                payload.fillArgb?.let { fc ->
                    scratch.fillPaint.reset()
                    scratch.fillPaint.isAntiAlias = true
                    scratch.fillPaint.style = Paint.Style.FILL
                    scratch.fillPaint.color = fc
                    val matAlpha = if (op.visualStyle.material == MaterialKind.GLASS) 0.58f else 1f
                    scratch.fillPaint.alpha = (Color.alpha(fc) * alphaF * matAlpha).roundToInt().coerceIn(0, 255)
                    canvas.drawPath(path, scratch.fillPaint)
                }
                if (payload.strokeWidth > 0.1f) {
                    if (progress < 0.999f) {
                        scratch.pathMeasure.setPath(path, false)
                        scratch.scratchPath.rewind()
                        scratch.pathMeasure.getSegment(0f, scratch.pathMeasure.length * progress, scratch.scratchPath, true)
                        canvas.drawPath(scratch.scratchPath, scratch.strokePaint)
                    } else {
                        canvas.drawPath(path, scratch.strokePaint)
                    }
                }
            }
            ShapeKind.WAVE -> {
                val steps = 64
                val amp = b.height * 0.42f
                val cycles = payload.cycles.coerceIn(0.5f, 12f)
                scratch.measurePath.rewind()
                for (i in 0..steps) {
                    val t = i.toFloat() / steps
                    val x = left + b.width * t
                    val y = b.cy - sin(t * cycles * 2.0 * Math.PI).toFloat() * amp
                    if (i == 0) scratch.measurePath.moveTo(x, y) else scratch.measurePath.lineTo(x, y)
                }
                scratch.pathMeasure.setPath(scratch.measurePath, false)
                scratch.scratchPath.rewind()
                scratch.pathMeasure.getSegment(0f, scratch.pathMeasure.length * progress, scratch.scratchPath, true)
                canvas.drawPath(scratch.scratchPath, scratch.strokePaint)
            }
            ShapeKind.AXIS -> {
                val axisX = left + b.width * 0.12f
                val axisY = bottom - b.height * 0.14f
                scratch.measurePath.rewind()
                scratch.measurePath.moveTo(axisX, top + 12f)
                scratch.measurePath.lineTo(axisX, axisY)
                scratch.measurePath.lineTo(right - 12f, axisY)
                scratch.pathMeasure.setPath(scratch.measurePath, false)
                scratch.scratchPath.rewind()
                scratch.pathMeasure.getSegment(0f, scratch.pathMeasure.length * progress, scratch.scratchPath, true)
                canvas.drawPath(scratch.scratchPath, scratch.strokePaint)
                if (progress > 0.25f) {
                    drawArrowHead(canvas, axisX, top + 8f, 0f, -1f, payload.strokeArgb, alphaInt, 16f)
                }
                if (progress > 0.9f) {
                    drawArrowHead(canvas, right - 8f, axisY, 1f, 0f, payload.strokeArgb, alphaInt, 16f)
                }
            }
            ShapeKind.ARC -> {
                val pad = payload.strokeWidth * 0.5f
                scratch.rectF.set(left + pad, top + pad, right - pad, bottom - pad)
                scratch.strokePaint.strokeCap = Paint.Cap.ROUND
                canvas.drawArc(scratch.rectF, payload.startAngleDeg, payload.sweepDeg * progress, false, scratch.strokePaint)
            }
            ShapeKind.HIGHLIGHT_BAND -> {
                val bandColor = payload.fillArgb ?: payload.strokeArgb
                MaterialEffects.drawWatercolorWash(canvas, scratch.rectF, bandColor, op.opId.hashCode().toLong(), scratch.fillPaint, progress)
            }
            ShapeKind.NUMBER_LINE -> {
                val lineY = b.cy
                val spanW = b.width * progress
                canvas.drawLine(left, lineY, left + spanW, lineY, scratch.strokePaint)
                if (progress > 0.15f) {
                    val ticks = payload.points.coerceIn(3, 21)
                    val tickHalf = minOf(14f, b.height * 0.25f)
                    for (i in 0 until ticks) {
                        val frac = i.toFloat() / (ticks - 1).coerceAtLeast(1)
                        if (frac <= progress) {
                            val tx = left + b.width * frac
                            canvas.drawLine(tx, lineY - tickHalf, tx, lineY + tickHalf, scratch.strokePaint)
                        }
                    }
                }
                if (progress > 0.85f) {
                    val arrowHead = 12f
                    canvas.drawLine(right - arrowHead, lineY - arrowHead * 0.6f, right, lineY, scratch.strokePaint)
                    canvas.drawLine(right - arrowHead, lineY + arrowHead * 0.6f, right, lineY, scratch.strokePaint)
                }
            }
            ShapeKind.COORDINATE_PLANE -> {
                val gridAlpha = (50 * alphaF * progress).roundToInt().coerceIn(0, 255)
                val gridPaint = Paint(scratch.strokePaint).apply {
                    alpha = gridAlpha
                    strokeWidth = 1.5f
                }
                val divs = 4
                for (i in 1 until divs) {
                    val frac = i.toFloat() / divs
                    val gx = left + b.width * frac
                    val gy = top + b.height * frac
                    if (i != divs / 2) {
                        canvas.drawLine(gx, top, gx, bottom, gridPaint)
                        canvas.drawLine(left, gy, right, gy, gridPaint)
                    }
                }
                val xEnd = left + b.width * progress
                val yStart = bottom - b.height * progress
                canvas.drawLine(left, b.cy, xEnd, b.cy, scratch.strokePaint)
                canvas.drawLine(b.cx, bottom, b.cx, yStart, scratch.strokePaint)
                if (progress > 0.85f) {
                    drawArrowHead(canvas, right, b.cy, 1f, 0f, payload.strokeArgb, alphaInt, 14f)
                    drawArrowHead(canvas, b.cx, top, 0f, -1f, payload.strokeArgb, alphaInt, 14f)
                }
            }
            ShapeKind.MAGNIFIER -> {
                val lensR = minOf(b.width, b.height) * 0.34f
                val lensCx = left + lensR + b.width * 0.06f
                val lensCy = top + lensR + b.height * 0.06f
                payload.fillArgb?.let { fc ->
                    scratch.fillPaint.reset()
                    scratch.fillPaint.isAntiAlias = true
                    scratch.fillPaint.style = Paint.Style.FILL
                    scratch.fillPaint.color = fc
                    scratch.fillPaint.alpha = (Color.alpha(fc) * alphaF * 0.35f * progress).roundToInt().coerceIn(0, 255)
                    canvas.drawCircle(lensCx, lensCy, lensR, scratch.fillPaint)
                }
                scratch.rectF.set(lensCx - lensR, lensCy - lensR, lensCx + lensR, lensCy + lensR)
                val arcP = (progress / 0.7f).coerceIn(0f, 1f)
                canvas.drawArc(scratch.rectF, -45f, 360f * arcP, false, scratch.strokePaint)
                if (progress > 0.65f) {
                    val handleP = ((progress - 0.65f) / 0.35f).coerceIn(0f, 1f)
                    val hx0 = lensCx + lensR * 0.707f
                    val hy0 = lensCy + lensR * 0.707f
                    val hx1 = lerp(hx0, right - b.width * 0.06f, handleP)
                    val hy1 = lerp(hy0, bottom - b.height * 0.06f, handleP)
                    val prevW = scratch.strokePaint.strokeWidth
                    scratch.strokePaint.strokeWidth = prevW * 1.8f
                    scratch.strokePaint.strokeCap = Paint.Cap.ROUND
                    canvas.drawLine(hx0, hy0, hx1, hy1, scratch.strokePaint)
                    scratch.strokePaint.strokeWidth = prevW
                }
            }
            ShapeKind.RESISTOR -> {
                val lead = b.width * 0.16f
                val zigW = b.width - lead * 2f
                val peaks = 6
                scratch.measurePath.rewind()
                scratch.measurePath.moveTo(left, b.cy)
                scratch.measurePath.lineTo(left + lead, b.cy)
                for (i in 0 until peaks) {
                    val px = left + lead + zigW * ((i + 0.5f) / peaks)
                    val py = if (i % 2 == 0) top + b.height * 0.15f else bottom - b.height * 0.15f
                    scratch.measurePath.lineTo(px, py)
                }
                scratch.measurePath.lineTo(right - lead, b.cy)
                scratch.measurePath.lineTo(right, b.cy)
                scratch.pathMeasure.setPath(scratch.measurePath, false)
                scratch.scratchPath.rewind()
                scratch.pathMeasure.getSegment(0f, scratch.pathMeasure.length * progress, scratch.scratchPath, true)
                canvas.drawPath(scratch.scratchPath, scratch.strokePaint)
            }
            ShapeKind.CAPACITOR -> {
                val gap = b.width * 0.14f
                val plateL = b.cx - gap * 0.5f
                val plateR = b.cx + gap * 0.5f
                val p1 = (progress / 0.5f).coerceIn(0f, 1f)
                val p2 = ((progress - 0.5f) / 0.5f).coerceIn(0f, 1f)
                canvas.drawLine(left, b.cy, lerp(left, plateL, p1), b.cy, scratch.strokePaint)
                if (p1 > 0.5f) {
                    val ph = b.height * 0.44f * ((p1 - 0.5f) * 2f)
                    canvas.drawLine(plateL, b.cy - ph, plateL, b.cy + ph, scratch.strokePaint)
                }
                if (p2 > 0f) {
                    val ph = b.height * 0.44f * (p2 * 2f).coerceIn(0f, 1f)
                    canvas.drawLine(plateR, b.cy - ph, plateR, b.cy + ph, scratch.strokePaint)
                    canvas.drawLine(plateR, b.cy, lerp(plateR, right, p2), b.cy, scratch.strokePaint)
                }
            }
            ShapeKind.SPRING_COIL -> {
                val steps = 80
                val coils = payload.cycles.coerceIn(2f, 10f)
                val lead = b.width * 0.10f
                val spanW = b.width - lead * 2f
                val ampY = b.height * 0.38f
                scratch.measurePath.rewind()
                scratch.measurePath.moveTo(left, b.cy)
                scratch.measurePath.lineTo(left + lead, b.cy)
                for (i in 0..steps) {
                    val t = i.toFloat() / steps
                    val theta = t * coils * 2.0 * Math.PI
                    val x = left + lead + spanW * t + cos(theta).toFloat() * (spanW / coils * 0.18f)
                    val y = b.cy - sin(theta).toFloat() * ampY
                    scratch.measurePath.lineTo(x, y)
                }
                scratch.measurePath.lineTo(right, b.cy)
                scratch.pathMeasure.setPath(scratch.measurePath, false)
                scratch.scratchPath.rewind()
                scratch.pathMeasure.getSegment(0f, scratch.pathMeasure.length * progress, scratch.scratchPath, true)
                canvas.drawPath(scratch.scratchPath, scratch.strokePaint)
            }
        }
        scratch.strokePaint.pathEffect = null
        return if (progress < 1f) HandSample(b.cx + b.width * 0.35f, b.cy, lift = 0f, velX = 0.5f) else null
    }

    private fun buildCustomShapePath(
        payload: OpPayload.Shape,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float
    ): Path {
        val path = Path()
        when (payload.kind) {
            ShapeKind.TRIANGLE -> {
                when (payload.direction) {
                    "down" -> {
                        path.moveTo(left, top)
                        path.lineTo(right, top)
                        path.lineTo(cx, bottom)
                    }
                    "left" -> {
                        path.moveTo(right, top)
                        path.lineTo(right, bottom)
                        path.lineTo(left, cy)
                    }
                    "right" -> {
                        path.moveTo(left, top)
                        path.lineTo(left, bottom)
                        path.lineTo(right, cy)
                    }
                    else -> {
                        path.moveTo(cx, top)
                        path.lineTo(right, bottom)
                        path.lineTo(left, bottom)
                    }
                }
                path.close()
            }
            ShapeKind.DIAMOND -> {
                path.moveTo(cx, top)
                path.lineTo(right, cy)
                path.lineTo(cx, bottom)
                path.lineTo(left, cy)
                path.close()
            }
            ShapeKind.HEXAGON -> {
                val rx = w * 0.5f
                val ry = h * 0.5f
                for (i in 0 until 6) {
                    val angle = Math.toRadians(60.0 * i - 30.0)
                    val px = cx + (cos(angle) * rx).toFloat()
                    val py = cy + (sin(angle) * ry).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
            }
            ShapeKind.STAR -> {
                val pts = payload.points.coerceIn(3, 12)
                val outerR = minOf(w, h) * 0.5f
                val innerR = outerR * 0.44f
                for (i in 0 until pts * 2) {
                    val r = if (i % 2 == 0) outerR else innerR
                    val angle = Math.toRadians((180.0 / pts) * i - 90.0)
                    val px = cx + (cos(angle) * r).toFloat()
                    val py = cy + (sin(angle) * r).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
            }
            ShapeKind.ARROW_BLOCK -> {
                when (payload.direction) {
                    "left" -> {
                        val headX = left + w * 0.36f
                        val shaftTop = top + h * 0.26f
                        val shaftBot = bottom - h * 0.26f
                        path.moveTo(left, cy)
                        path.lineTo(headX, top)
                        path.lineTo(headX, shaftTop)
                        path.lineTo(right, shaftTop)
                        path.lineTo(right, shaftBot)
                        path.lineTo(headX, shaftBot)
                        path.lineTo(headX, bottom)
                    }
                    "up" -> {
                        val headY = top + h * 0.36f
                        val shaftL = left + w * 0.26f
                        val shaftR = right - w * 0.26f
                        path.moveTo(cx, top)
                        path.lineTo(right, headY)
                        path.lineTo(shaftR, headY)
                        path.lineTo(shaftR, bottom)
                        path.lineTo(shaftL, bottom)
                        path.lineTo(shaftL, headY)
                        path.lineTo(left, headY)
                    }
                    "down" -> {
                        val headY = bottom - h * 0.36f
                        val shaftL = left + w * 0.26f
                        val shaftR = right - w * 0.26f
                        path.moveTo(cx, bottom)
                        path.lineTo(right, headY)
                        path.lineTo(shaftR, headY)
                        path.lineTo(shaftR, top)
                        path.lineTo(shaftL, top)
                        path.lineTo(shaftL, headY)
                        path.lineTo(left, headY)
                    }
                    else -> {
                        val headX = right - w * 0.36f
                        val shaftTop = top + h * 0.26f
                        val shaftBot = bottom - h * 0.26f
                        path.moveTo(right, cy)
                        path.lineTo(headX, top)
                        path.lineTo(headX, shaftTop)
                        path.lineTo(left, shaftTop)
                        path.lineTo(left, shaftBot)
                        path.lineTo(headX, shaftBot)
                        path.lineTo(headX, bottom)
                    }
                }
                path.close()
            }
            ShapeKind.SPEECH_BUBBLE -> {
                val bodyBot = bottom - h * 0.18f
                val r = payload.cornerRadius.coerceIn(10f, minOf(w, bodyBot - top) * 0.4f)
                path.addRoundRect(RectF(left, top, right, bodyBot), r, r, Path.Direction.CW)
                val tailBaseX = left + w * 0.24f
                path.moveTo(tailBaseX, bodyBot - 2f)
                path.lineTo(tailBaseX - 14f, bottom)
                path.lineTo(tailBaseX + 26f, bodyBot - 2f)
                path.close()
            }
            ShapeKind.CLOUD -> {
                path.addOval(RectF(left + w * 0.04f, top + h * 0.34f, left + w * 0.52f, bottom - h * 0.08f), Path.Direction.CW)
                path.addOval(RectF(left + w * 0.22f, top + h * 0.08f, left + w * 0.72f, top + h * 0.68f), Path.Direction.CW)
                path.addOval(RectF(left + w * 0.48f, top + h * 0.28f, right - w * 0.04f, bottom - h * 0.08f), Path.Direction.CW)
                path.addRoundRect(RectF(left + w * 0.16f, top + h * 0.44f, right - w * 0.16f, bottom - h * 0.08f), 20f, 20f, Path.Direction.CW)
            }
            ShapeKind.THOUGHT_BUBBLE -> {
                val bodyBot = bottom - h * 0.26f
                path.addOval(RectF(left, top, right, bodyBot), Path.Direction.CW)
                val dot1R = minOf(w, h) * 0.065f
                val dot2R = minOf(w, h) * 0.04f
                path.addCircle(left + w * 0.28f, bodyBot + dot1R * 1.4f, dot1R, Path.Direction.CW)
                path.addCircle(left + w * 0.18f, bottom - dot2R * 1.1f, dot2R, Path.Direction.CW)
            }
            ShapeKind.BANNER -> {
                val notch = minOf(w * 0.12f, h * 0.35f)
                path.moveTo(left, top)
                path.lineTo(right, top)
                path.lineTo(right - notch, cy)
                path.lineTo(right, bottom)
                path.lineTo(left, bottom)
                path.lineTo(left + notch, cy)
                path.close()
            }
            ShapeKind.CYLINDER -> {
                val capH = (h * 0.22f).coerceIn(14f, 44f)
                path.addOval(RectF(left, top, right, top + capH), Path.Direction.CW)
                path.moveTo(left, top + capH * 0.5f)
                path.lineTo(left, bottom - capH * 0.5f)
                path.arcTo(RectF(left, bottom - capH, right, bottom), 180f, -180f, false)
                path.lineTo(right, top + capH * 0.5f)
            }
            ShapeKind.BLOB -> {
                val rx = w * 0.46f
                val ry = h * 0.46f
                path.moveTo(cx + rx * 0.9f, cy - ry * 0.2f)
                path.cubicTo(cx + rx * 1.05f, cy + ry * 0.65f, cx + rx * 0.35f, cy + ry * 1.0f, cx - rx * 0.25f, cy + ry * 0.9f)
                path.cubicTo(cx - rx * 0.95f, cy + ry * 0.78f, cx - rx * 1.05f, cy - ry * 0.15f, cx - rx * 0.65f, cy - ry * 0.75f)
                path.cubicTo(cx - rx * 0.25f, cy - ry * 1.05f, cx + rx * 0.75f, cy - ry * 0.95f, cx + rx * 0.9f, cy - ry * 0.2f)
                path.close()
            }
            ShapeKind.CHEVRON -> {
                val tip = minOf(w * 0.24f, h * 0.5f)
                path.moveTo(left, top)
                path.lineTo(right - tip, top)
                path.lineTo(right, cy)
                path.lineTo(right - tip, bottom)
                path.lineTo(left, bottom)
                path.lineTo(left + tip, cy)
                path.close()
            }
            ShapeKind.LENS_CONVEX -> {
                val bulge = w * 0.55f
                path.moveTo(cx, top)
                path.quadTo(cx + bulge, cy, cx, bottom)
                path.quadTo(cx - bulge, cy, cx, top)
                path.close()
            }
            ShapeKind.PRISM -> {
                path.moveTo(cx, top)
                path.lineTo(right, bottom)
                path.lineTo(left, bottom)
                path.close()
            }
            else -> path.addRect(left, top, right, bottom, Path.Direction.CW)
        }
        return path
    }

    private fun drawArrowHead(
        canvas: Canvas,
        x: Float,
        y: Float,
        dx: Float,
        dy: Float,
        color: Int,
        alpha: Int,
        size: Float
    ) {
        val angle = atan2(dy, dx)
        val a1 = angle + Math.toRadians(150.0).toFloat()
        val a2 = angle - Math.toRadians(150.0).toFloat()
        scratch.scratchPath.rewind()
        scratch.scratchPath.moveTo(x, y)
        scratch.scratchPath.lineTo(x + cos(a1) * size, y + sin(a1) * size)
        scratch.scratchPath.lineTo(x + cos(a2) * size, y + sin(a2) * size)
        scratch.scratchPath.close()
        scratch.fillPaint.color = color
        scratch.fillPaint.alpha = alpha
        canvas.drawPath(scratch.scratchPath, scratch.fillPaint)
    }

    private data class OpAnimTransform(
        var dx: Float = 0f,
        var dy: Float = 0f,
        var scale: Float = 1f,
        var rotateDeg: Float = 0f,
        var opacity: Float = 1f
    )

    private fun resolveAnimateTransforms(sceneOps: List<TimelineOp>, timeNs: Long): Map<String, OpAnimTransform> {
        var result: MutableMap<String, OpAnimTransform>? = null
        for (op in sceneOps) {
            val payload = op.payload as? OpPayload.Animate ?: continue
            if (timeNs < op.startNs) continue
            val map = result ?: HashMap<String, OpAnimTransform>().also { result = it }
            val t = ((timeNs - op.startNs).toFloat() / (op.endNs - op.startNs).coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            val eased = op.easing.apply(t)
            val state = map.getOrPut(payload.targetOpId) { OpAnimTransform() }
            if (payload.pulse) {
                val pulseWave = sin(t * Math.PI * 2.0).toFloat()
                state.scale *= (1f + (payload.scale - 1f) * pulseWave)
            } else if (payload.bob) {
                val wave = sin(t * Math.PI * 4.0).toFloat()
                state.dy += wave * (if (kotlin.math.abs(payload.dy) > 1f) payload.dy else 14f)
            } else if (payload.spin) {
                state.rotateDeg += (if (kotlin.math.abs(payload.rotateDeg) > 1f) payload.rotateDeg else 360f) * t
            } else if (payload.shake) {
                val damp = 1f - t
                state.dx += sin(t * Math.PI * 10.0).toFloat() * 14f * damp
                state.rotateDeg += sin(t * Math.PI * 10.0).toFloat() * 4f * damp
            } else {
                state.dx += payload.dx * eased
                state.dy += payload.dy * eased
                state.scale *= lerp(1f, payload.scale, eased)
                state.rotateDeg += payload.rotateDeg * eased
                state.opacity *= lerp(1f, payload.opacity, eased)
            }
        }
        return result ?: emptyMap()
    }

    private fun buildRichSpannable(runs: List<com.jua.wbeditor.dsl.RichTextRun>, maxChars: Int): CharSequence {
        val sb = SpannableStringBuilder()
        var remaining = maxChars
        for (run in runs) {
            if (remaining <= 0) break
            val slice = if (run.text.length <= remaining) run.text else run.text.substring(0, remaining)
            val start = sb.length
            sb.append(slice)
            val end = sb.length
            remaining -= slice.length
            if (end <= start) continue
            if (run.bold && run.italic) {
                sb.setSpan(StyleSpan(Typeface.BOLD_ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (run.bold) {
                sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (run.italic) {
                sb.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (run.code) {
                sb.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(RelativeSizeSpan(0.88f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (run.subscript) {
                sb.setSpan(SubscriptSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(RelativeSizeSpan(0.72f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (run.superscript) {
                sb.setSpan(SuperscriptSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(RelativeSizeSpan(0.72f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            run.colorArgb?.let { c ->
                sb.setSpan(ForegroundColorSpan(c), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (run.strike) {
                sb.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (run.underline) {
                sb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            run.highlightArgb?.let { bg ->
                sb.setSpan(BackgroundColorSpan(bg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return sb
    }

    private data class FormulaMetrics(val width: Float, val ascent: Float, val descent: Float) {
        val height: Float get() = ascent + descent
    }

    private fun measureFormulaNode(node: FormulaNode, fontSize: Float, paint: TextPaint): FormulaMetrics {
        return when (node) {
            is FormulaNode.Token -> {
                paint.textSize = fontSize
                val w = paint.measureText(node.text)
                val fm = paint.fontMetrics
                FormulaMetrics(w, -fm.ascent, fm.descent)
            }
            is FormulaNode.Text -> {
                val prevTf = paint.typeface
                paint.typeface = Typeface.create(Typeface.SANS_SERIF, if (node.bold) Typeface.BOLD else Typeface.NORMAL)
                paint.textSize = fontSize
                val w = paint.measureText(node.text)
                val fm = paint.fontMetrics
                paint.typeface = prevTf
                FormulaMetrics(w, -fm.ascent, fm.descent)
            }
            is FormulaNode.Row -> {
                var w = 0f
                var maxAsc = fontSize * 0.7f
                var maxDesc = fontSize * 0.2f
                for (ch in node.children) {
                    val m = measureFormulaNode(ch, fontSize, paint)
                    w += m.width
                    if (m.ascent > maxAsc) maxAsc = m.ascent
                    if (m.descent > maxDesc) maxDesc = m.descent
                }
                FormulaMetrics(w, maxAsc, maxDesc)
            }
            is FormulaNode.Fraction -> {
                val childSize = fontSize * 0.82f
                val nm = measureFormulaNode(node.numerator, childSize, paint)
                val dm = measureFormulaNode(node.denominator, childSize, paint)
                val padX = fontSize * 0.18f
                val gap = fontSize * 0.14f
                val w = maxOf(nm.width, dm.width) + padX * 2f
                val midOffset = fontSize * 0.28f
                val asc = nm.height + gap + midOffset
                val desc = (dm.height + gap - midOffset).coerceAtLeast(dm.height * 0.5f)
                FormulaMetrics(w, asc, desc)
            }
            is FormulaNode.Script -> {
                val bm = measureFormulaNode(node.base, fontSize, paint)
                val scriptSize = fontSize * 0.64f
                val subM = node.sub?.let { measureFormulaNode(it, scriptSize, paint) }
                val supM = node.sup?.let { measureFormulaNode(it, scriptSize, paint) }
                val scriptW = maxOf(subM?.width ?: 0f, supM?.width ?: 0f)
                val asc = maxOf(bm.ascent, if (supM != null) bm.ascent * 0.55f + supM.ascent else 0f)
                val desc = maxOf(bm.descent, if (subM != null) bm.descent + subM.height * 0.45f else 0f)
                FormulaMetrics(bm.width + scriptW, asc, desc)
            }
            is FormulaNode.Sqrt -> {
                val rm = measureFormulaNode(node.radicand, fontSize, paint)
                val idxW = node.index?.let { measureFormulaNode(it, fontSize * 0.52f, paint).width } ?: 0f
                val radPrefix = fontSize * 0.52f + idxW
                FormulaMetrics(radPrefix + rm.width + fontSize * 0.14f, rm.ascent + fontSize * 0.22f, rm.descent + 4f)
            }
            is FormulaNode.BigOp -> {
                paint.textSize = fontSize * 1.25f
                val symW = paint.measureText(node.symbol)
                val scriptSize = fontSize * 0.58f
                val subM = node.sub?.let { measureFormulaNode(it, scriptSize, paint) }
                val supM = node.sup?.let { measureFormulaNode(it, scriptSize, paint) }
                val w = maxOf(symW, subM?.width ?: 0f, supM?.width ?: 0f) + fontSize * 0.16f
                val asc = fontSize * 0.9f + (supM?.height ?: 0f)
                val desc = fontSize * 0.28f + (subM?.height ?: 0f)
                FormulaMetrics(w, asc, desc)
            }
            is FormulaNode.Accent -> {
                val bm = measureFormulaNode(node.body, fontSize, paint)
                FormulaMetrics(bm.width, bm.ascent + fontSize * 0.26f, bm.descent)
            }
            is FormulaNode.Matrix -> {
                val cellSize = fontSize * 0.82f
                val colCount = node.rows.maxOfOrNull { it.size } ?: 1
                val colWidths = FloatArray(colCount)
                var totalH = 0f
                val rowGap = fontSize * 0.22f
                for (row in node.rows) {
                    var rowH = cellSize
                    row.forEachIndexed { c, cell ->
                        val m = measureFormulaNode(cell, cellSize, paint)
                        if (m.width > colWidths[c]) colWidths[c] = m.width
                        if (m.height > rowH) rowH = m.height
                    }
                    totalH += rowH + rowGap
                }
                val colGap = fontSize * 0.36f
                val innerW = colWidths.sum() + colGap * (colCount - 1).coerceAtLeast(0)
                val bracketW = fontSize * 0.35f
                val halfH = totalH * 0.5f
                FormulaMetrics(innerW + bracketW * 2f, halfH + fontSize * 0.25f, halfH - fontSize * 0.10f)
            }
            is FormulaNode.Boxed -> {
                val bm = measureFormulaNode(node.body, fontSize, paint)
                val pad = fontSize * 0.22f
                FormulaMetrics(bm.width + pad * 2f, bm.ascent + pad, bm.descent + pad)
            }
            is FormulaNode.Colored -> measureFormulaNode(node.body, fontSize, paint)
        }
    }

    private fun drawFormulaNode(
        canvas: Canvas,
        node: FormulaNode,
        x: Float,
        baselineY: Float,
        fontSize: Float,
        colorArgb: Int,
        alphaInt: Int,
        paint: TextPaint
    ): Float {
        return when (node) {
            is FormulaNode.Token -> {
                paint.textSize = fontSize
                paint.color = colorArgb
                paint.alpha = alphaInt
                paint.textAlign = Paint.Align.LEFT
                canvas.drawText(node.text, x, baselineY, paint)
                paint.measureText(node.text)
            }
            is FormulaNode.Text -> {
                val prevTf = paint.typeface
                paint.typeface = Typeface.create(Typeface.SANS_SERIF, if (node.bold) Typeface.BOLD else Typeface.NORMAL)
                paint.textSize = fontSize
                paint.color = colorArgb
                paint.alpha = alphaInt
                paint.textAlign = Paint.Align.LEFT
                canvas.drawText(node.text, x, baselineY, paint)
                val w = paint.measureText(node.text)
                paint.typeface = prevTf
                w
            }
            is FormulaNode.Row -> {
                var curX = x
                for (ch in node.children) {
                    curX += drawFormulaNode(canvas, ch, curX, baselineY, fontSize, colorArgb, alphaInt, paint)
                }
                curX - x
            }
            is FormulaNode.Fraction -> {
                val childSize = fontSize * 0.82f
                val nm = measureFormulaNode(node.numerator, childSize, paint)
                val dm = measureFormulaNode(node.denominator, childSize, paint)
                val padX = fontSize * 0.18f
                val gap = fontSize * 0.14f
                val w = maxOf(nm.width, dm.width) + padX * 2f
                val barY = baselineY - fontSize * 0.28f

                val numX = x + (w - nm.width) * 0.5f
                val numBaseY = barY - gap - nm.descent
                drawFormulaNode(canvas, node.numerator, numX, numBaseY, childSize, colorArgb, alphaInt, paint)

                scratch.strokePaint.reset()
                scratch.strokePaint.isAntiAlias = true
                scratch.strokePaint.style = Paint.Style.STROKE
                scratch.strokePaint.strokeCap = Paint.Cap.ROUND
                scratch.strokePaint.strokeWidth = (fontSize * 0.075f).coerceIn(2.5f, 7f)
                scratch.strokePaint.color = colorArgb
                scratch.strokePaint.alpha = alphaInt
                canvas.drawLine(x + 4f, barY, x + w - 4f, barY, scratch.strokePaint)

                val denX = x + (w - dm.width) * 0.5f
                val denBaseY = barY + gap + dm.ascent
                drawFormulaNode(canvas, node.denominator, denX, denBaseY, childSize, colorArgb, alphaInt, paint)
                w
            }
            is FormulaNode.Script -> {
                val bw = drawFormulaNode(canvas, node.base, x, baselineY, fontSize, colorArgb, alphaInt, paint)
                val scriptSize = fontSize * 0.64f
                var maxScriptW = 0f
                node.sup?.let { sup ->
                    val sw = drawFormulaNode(canvas, sup, x + bw, baselineY - fontSize * 0.36f, scriptSize, colorArgb, alphaInt, paint)
                    if (sw > maxScriptW) maxScriptW = sw
                }
                node.sub?.let { sub ->
                    val sw = drawFormulaNode(canvas, sub, x + bw, baselineY + fontSize * 0.20f, scriptSize, colorArgb, alphaInt, paint)
                    if (sw > maxScriptW) maxScriptW = sw
                }
                bw + maxScriptW
            }
            is FormulaNode.Sqrt -> {
                val rm = measureFormulaNode(node.radicand, fontSize, paint)
                val idxM = node.index?.let { measureFormulaNode(it, fontSize * 0.52f, paint) }
                val idxW = idxM?.width ?: 0f
                val radPrefix = fontSize * 0.52f + idxW
                val totalW = radPrefix + rm.width + fontSize * 0.14f
                val topY = baselineY - rm.ascent - fontSize * 0.14f
                val botY = baselineY + rm.descent * 0.6f

                if (node.index != null && idxM != null) {
                    drawFormulaNode(canvas, node.index, x, baselineY - fontSize * 0.42f, fontSize * 0.52f, colorArgb, alphaInt, paint)
                }

                scratch.strokePaint.reset()
                scratch.strokePaint.isAntiAlias = true
                scratch.strokePaint.style = Paint.Style.STROKE
                scratch.strokePaint.strokeCap = Paint.Cap.ROUND
                scratch.strokePaint.strokeJoin = Paint.Join.ROUND
                scratch.strokePaint.strokeWidth = (fontSize * 0.068f).coerceIn(2.2f, 6f)
                scratch.strokePaint.color = colorArgb
                scratch.strokePaint.alpha = alphaInt
                scratch.scratchPath.rewind()
                scratch.scratchPath.moveTo(x + idxW, baselineY - fontSize * 0.20f)
                scratch.scratchPath.lineTo(x + idxW + fontSize * 0.16f, botY)
                scratch.scratchPath.lineTo(x + radPrefix - fontSize * 0.06f, topY)
                scratch.scratchPath.lineTo(x + totalW, topY)
                canvas.drawPath(scratch.scratchPath, scratch.strokePaint)

                drawFormulaNode(canvas, node.radicand, x + radPrefix, baselineY, fontSize, colorArgb, alphaInt, paint)
                totalW
            }
            is FormulaNode.BigOp -> {
                paint.textSize = fontSize * 1.25f
                val symW = paint.measureText(node.symbol)
                val scriptSize = fontSize * 0.58f
                val subM = node.sub?.let { measureFormulaNode(it, scriptSize, paint) }
                val supM = node.sup?.let { measureFormulaNode(it, scriptSize, paint) }
                val w = maxOf(symW, subM?.width ?: 0f, supM?.width ?: 0f) + fontSize * 0.16f
                paint.color = colorArgb
                paint.alpha = alphaInt
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText(node.symbol, x + w * 0.5f, baselineY + fontSize * 0.08f, paint)
                paint.textAlign = Paint.Align.LEFT
                node.sup?.let { sup ->
                    val sw = supM?.width ?: 0f
                    drawFormulaNode(canvas, sup, x + (w - sw) * 0.5f, baselineY - fontSize * 0.85f, scriptSize, colorArgb, alphaInt, paint)
                }
                node.sub?.let { sub ->
                    val sw = subM?.width ?: 0f
                    drawFormulaNode(canvas, sub, x + (w - sw) * 0.5f, baselineY + fontSize * 0.52f, scriptSize, colorArgb, alphaInt, paint)
                }
                w
            }
            is FormulaNode.Accent -> {
                val bm = measureFormulaNode(node.body, fontSize, paint)
                drawFormulaNode(canvas, node.body, x, baselineY, fontSize, colorArgb, alphaInt, paint)
                val topY = baselineY - bm.ascent - fontSize * 0.10f
                scratch.strokePaint.reset()
                scratch.strokePaint.isAntiAlias = true
                scratch.strokePaint.style = Paint.Style.STROKE
                scratch.strokePaint.strokeCap = Paint.Cap.ROUND
                scratch.strokePaint.strokeWidth = (fontSize * 0.06f).coerceIn(2f, 5f)
                scratch.strokePaint.color = colorArgb
                scratch.strokePaint.alpha = alphaInt
                when (node.kind) {
                    "vec" -> {
                        canvas.drawLine(x + 2f, topY, x + bm.width - 2f, topY, scratch.strokePaint)
                        drawArrowHead(canvas, x + bm.width, topY, 1f, 0f, colorArgb, alphaInt, fontSize * 0.18f)
                    }
                    "hat" -> {
                        scratch.scratchPath.rewind()
                        scratch.scratchPath.moveTo(x + 2f, topY + fontSize * 0.08f)
                        scratch.scratchPath.lineTo(x + bm.width * 0.5f, topY - fontSize * 0.10f)
                        scratch.scratchPath.lineTo(x + bm.width - 2f, topY + fontSize * 0.08f)
                        canvas.drawPath(scratch.scratchPath, scratch.strokePaint)
                    }
                    "dot" -> {
                        scratch.fillPaint.reset()
                        scratch.fillPaint.isAntiAlias = true
                        scratch.fillPaint.style = Paint.Style.FILL
                        scratch.fillPaint.color = colorArgb
                        scratch.fillPaint.alpha = alphaInt
                        canvas.drawCircle(x + bm.width * 0.5f, topY, (fontSize * 0.07f).coerceAtLeast(3f), scratch.fillPaint)
                    }
                    else -> canvas.drawLine(x + 2f, topY, x + bm.width - 2f, topY, scratch.strokePaint)
                }
                bm.width
            }
            is FormulaNode.Matrix -> {
                val m = measureFormulaNode(node, fontSize, paint)
                val cellSize = fontSize * 0.82f
                val colCount = node.rows.maxOfOrNull { it.size } ?: 1
                val colWidths = FloatArray(colCount)
                val rowHeights = FloatArray(node.rows.size)
                val rowGap = fontSize * 0.22f
                val colGap = fontSize * 0.36f
                node.rows.forEachIndexed { r, row ->
                    var rh = cellSize
                    row.forEachIndexed { c, cell ->
                        val cm = measureFormulaNode(cell, cellSize, paint)
                        if (cm.width > colWidths[c]) colWidths[c] = cm.width
                        if (cm.height > rh) rh = cm.height
                    }
                    rowHeights[r] = rh
                }
                val bracketW = fontSize * 0.35f
                val topY = baselineY - m.ascent
                val botY = baselineY + m.descent
                scratch.strokePaint.reset()
                scratch.strokePaint.isAntiAlias = true
                scratch.strokePaint.style = Paint.Style.STROKE
                scratch.strokePaint.strokeWidth = (fontSize * 0.065f).coerceIn(2f, 5f)
                scratch.strokePaint.color = colorArgb
                scratch.strokePaint.alpha = alphaInt
                // Left & right brackets
                if (node.bracket == "(") {
                    canvas.drawArc(RectF(x, topY, x + bracketW * 1.4f, botY), 100f, 160f, false, scratch.strokePaint)
                    canvas.drawArc(RectF(x + m.width - bracketW * 1.4f, topY, x + m.width, botY), -80f, 160f, false, scratch.strokePaint)
                } else {
                    scratch.scratchPath.rewind()
                    scratch.scratchPath.moveTo(x + bracketW * 0.65f, topY)
                    scratch.scratchPath.lineTo(x + 4f, topY)
                    scratch.scratchPath.lineTo(x + 4f, botY)
                    scratch.scratchPath.lineTo(x + bracketW * 0.65f, botY)
                    scratch.scratchPath.moveTo(x + m.width - bracketW * 0.65f, topY)
                    scratch.scratchPath.lineTo(x + m.width - 4f, topY)
                    scratch.scratchPath.lineTo(x + m.width - 4f, botY)
                    scratch.scratchPath.lineTo(x + m.width - bracketW * 0.65f, botY)
                    canvas.drawPath(scratch.scratchPath, scratch.strokePaint)
                }
                var curY = topY + rowGap * 0.5f
                node.rows.forEachIndexed { r, row ->
                    var curX = x + bracketW
                    val rh = rowHeights[r]
                    row.forEachIndexed { c, cell ->
                        val cm = measureFormulaNode(cell, cellSize, paint)
                        val cxCell = curX + (colWidths[c] - cm.width) * 0.5f
                        drawFormulaNode(canvas, cell, cxCell, curY + cm.ascent, cellSize, colorArgb, alphaInt, paint)
                        curX += colWidths[c] + colGap
                    }
                    curY += rh + rowGap
                }
                m.width
            }
            is FormulaNode.Boxed -> {
                val bm = measureFormulaNode(node.body, fontSize, paint)
                val pad = fontSize * 0.22f
                scratch.rectF.set(x, baselineY - bm.ascent - pad, x + bm.width + pad * 2f, baselineY + bm.descent + pad)
                scratch.strokePaint.reset()
                scratch.strokePaint.isAntiAlias = true
                scratch.strokePaint.style = Paint.Style.STROKE
                scratch.strokePaint.strokeWidth = (fontSize * 0.06f).coerceIn(2f, 5f)
                scratch.strokePaint.color = colorArgb
                scratch.strokePaint.alpha = alphaInt
                canvas.drawRoundRect(scratch.rectF, 10f, 10f, scratch.strokePaint)
                drawFormulaNode(canvas, node.body, x + pad, baselineY, fontSize, colorArgb, alphaInt, paint)
                bm.width + pad * 2f
            }
            is FormulaNode.Colored -> drawFormulaNode(canvas, node.body, x, baselineY, fontSize, node.colorArgb, alphaInt, paint)
        }
    }

    private fun drawFormulaOp(
        canvas: Canvas,
        op: TimelineOp,
        payload: OpPayload.Formula,
        progress: Float,
        eraseAlpha: Float,
        fontName: String
    ): HandSample? {
        val alphaF = (progress * eraseAlpha).coerceIn(0f, 1f)
        if (alphaF <= 0.01f) return null
        val b = op.bounds
        val paint = scratch.textPaint
        paint.reset()
        paint.isAntiAlias = true
        paint.typeface = Typeface.create(resolveTypeface(fontName, bold = true), Typeface.BOLD)

        val metrics = measureFormulaNode(payload.ast, payload.fontSize, paint)
        val scale = if (payload.style == TextAnimStyle.POP) 0.78f + 0.22f * progress else 1f
        val alphaInt = (255 * alphaF).roundToInt()

        canvas.save()
        canvas.scale(scale, scale, b.cx, b.cy)

        if (op.visualStyle.sticker) {
            val padX = payload.fontSize * 0.42f
            val padY = payload.fontSize * 0.28f
            scratch.rectF.set(
                b.cx - metrics.width * 0.5f - padX,
                b.cy - metrics.height * 0.5f - padY,
                b.cx + metrics.width * 0.5f + padX,
                b.cy + metrics.height * 0.5f + padY
            )
            val radius = (metrics.height * 0.45f).coerceIn(22f, 64f)
            if (op.visualStyle.shadow != ShadowStyle.NONE && alphaF > 0.3f) {
                MaterialEffects.drawShadowForRect(canvas, scratch.rectF, radius, op.visualStyle.shadow, op.visualStyle.stickerColorArgb, scratch.fillPaint)
            }
            op.visualStyle.stickerOuterColorArgb?.let { outer ->
                val outerR = RectF(scratch.rectF.left - 8f, scratch.rectF.top - 8f, scratch.rectF.right + 8f, scratch.rectF.bottom + 8f)
                scratch.fillPaint.reset()
                scratch.fillPaint.isAntiAlias = true
                scratch.fillPaint.style = Paint.Style.FILL
                scratch.fillPaint.color = outer
                scratch.fillPaint.alpha = alphaInt
                canvas.drawRoundRect(outerR, radius + 8f, radius + 8f, scratch.fillPaint)
            }
            scratch.fillPaint.reset()
            scratch.fillPaint.isAntiAlias = true
            scratch.fillPaint.style = Paint.Style.FILL
            scratch.fillPaint.color = op.visualStyle.stickerColorArgb
            scratch.fillPaint.alpha = alphaInt
            canvas.drawRoundRect(scratch.rectF, radius, radius, scratch.fillPaint)
        }

        val startX = b.cx - metrics.width * 0.5f
        val baselineY = b.cy - metrics.height * 0.5f + metrics.ascent
        drawFormulaNode(canvas, payload.ast, startX, baselineY, payload.fontSize, payload.colorArgb, alphaInt, paint)
        canvas.restore()
        return if (progress < 1f) HandSample(b.cx + metrics.width * 0.4f * progress, b.cy, lift = 0f, velX = 0.4f) else null
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun formatCompactNumber(v: Float): String {
        return if (v % 1f == 0f) v.roundToInt().toString()
        else String.format(Locale.US, "%.1f", v)
    }
}
