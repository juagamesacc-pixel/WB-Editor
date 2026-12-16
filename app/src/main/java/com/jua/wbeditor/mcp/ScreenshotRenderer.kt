package com.jua.wbeditor.mcp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.jua.wbeditor.data.OverrideSettingsRepository
import com.jua.wbeditor.dsl.CompiledTimeline
import com.jua.wbeditor.dsl.CursorStyle
import com.jua.wbeditor.dsl.DslCompiler
import com.jua.wbeditor.dsl.OpPayload
import com.jua.wbeditor.dsl.TimelineOp
import com.jua.wbeditor.render.BakedTimeline
import com.jua.wbeditor.render.DeterministicFrameRenderer
import com.jua.wbeditor.render.Viewport
import com.jua.wbeditor.render.resolveSceneCameraState
import com.jua.wbeditor.svg.BakedSvg
import com.jua.wbeditor.svg.SvgAssetRepository
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

data class ScreenshotRenderResult(
    val base64Data: String,
    val mimeType: String,
    val widthPx: Int,
    val heightPx: Int,
    val timeMs: Long,
    val totalDurationMs: Long,
    val activeSceneId: String,
    val activeSceneIndex: Int,
    val visibleOps: List<Map<String, Any?>>
)

class ScreenshotRenderer(
    private val context: Context,
    private val svgRepo: SvgAssetRepository,
    private val overrideSettingsRepo: OverrideSettingsRepository? = null
) {
    private val renderer = DeterministicFrameRenderer(context)

    fun renderFrame(
        projectId: String,
        scriptSource: String,
        timeMs: Long? = null,
        sceneId: String? = null,
        sceneProgress: Float? = null,
        requestedWidth: Int? = null,
        requestedHeight: Int? = null,
        showOpBounds: Boolean = false,
        format: String = "png",
        defaultCursorOverride: CursorStyle? = null,
        defaultOverrideSource: String? = null
    ): ScreenshotRenderResult {
        val compiled = DslCompiler.compile(
            source = scriptSource,
            defaultCursorOverride = defaultCursorOverride,
            defaultOverrideSource = defaultOverrideSource ?: overrideSettingsRepo?.currentScript()
        )
        val targetScene = if (!sceneId.isNullOrBlank()) {
            compiled.scenes.firstOrNull { it.id.equals(sceneId, ignoreCase = true) }
        } else {
            null
        }
        val targetTimeNs = when {
            timeMs != null -> (timeMs.coerceAtLeast(0L) * 1_000_000L)
                .coerceIn(0L, (compiled.totalDurationNs - 1_000_000L).coerceAtLeast(0L))
            targetScene != null -> {
                val frac = (sceneProgress ?: 0.85f).coerceIn(0f, 1f)
                val dur = (targetScene.endNs - targetScene.startNs).coerceAtLeast(1L)
                (targetScene.startNs + (dur * frac).toLong())
                    .coerceIn(targetScene.startNs, (targetScene.endNs - 1_000_000L).coerceAtLeast(targetScene.startNs))
            }
            else -> 0L
        }

        val logW = compiled.logicalWidth.coerceAtLeast(1)
        val logH = compiled.logicalHeight.coerceAtLeast(1)
        val (outW, outH) = resolveOutputSize(logW, logH, requestedWidth, requestedHeight)

        val svgMap = mutableMapOf<String, BakedSvg>()
        val imgMap = mutableMapOf<String, Bitmap>()
        val assetsDir = File(context.filesDir, "projects/$projectId/assets").canonicalFile
        val assetsPrefix = assetsDir.path + File.separator

        try {
            for (op in compiled.ops) {
                when (val payload = op.payload) {
                    is OpPayload.DrawSvg -> {
                        val key = "${payload.asset}:${payload.naturalOrder}"
                        if (!svgMap.containsKey(key)) {
                            svgMap[key] = svgRepo.getOrBake(payload.asset, payload.naturalOrder, projectId)
                        }
                    }
                    is OpPayload.DrawImage -> {
                        if (!imgMap.containsKey(payload.path)) {
                            val file = listOf(
                                File(assetsDir, payload.path.substringAfterLast('/').substringAfterLast('\\')),
                                File(assetsDir, payload.path)
                            ).firstOrNull { cand ->
                                val canon = try { cand.canonicalFile } catch (_: Exception) { null }
                                canon != null && canon.path.startsWith(assetsPrefix) && canon.exists() && canon.isFile
                            }
                            if (file != null) {
                                decodeSampledBitmap(file, 1280)?.let { bmp ->
                                    imgMap[payload.path] = bmp
                                }
                            }
                        }
                    }
                    else -> Unit
                }
            }

            val baked = BakedTimeline(compiled, svgMap, imgMap)
            val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            renderer.render(canvas, baked, targetTimeNs, Viewport(outW, outH), selectedOpId = null)

            val activeScene = compiled.sceneAt(targetTimeNs)
            val visibleOps = if (activeScene != null) {
                collectVisibleOps(compiled, activeScene.index, targetTimeNs)
            } else {
                emptyList()
            }

            if (showOpBounds && visibleOps.isNotEmpty()) {
                drawDebugBoundsOverlay(canvas, compiled, visibleOps, outW, outH, targetTimeNs)
            }

            val useJpeg = format.equals("jpeg", ignoreCase = true) || format.equals("jpg", ignoreCase = true)
            val baos = ByteArrayOutputStream()
            bitmap.compress(
                if (useJpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG,
                if (useJpeg) 85 else 100,
                baos
            )
            bitmap.recycle()

            val base64 = McpJson.encodeBase64(baos.toByteArray())
            val visibleOpInfo = visibleOps.map { op ->
                McpJson.obj(
                    "opId" to op.opId,
                    "kind" to payloadKind(op.payload),
                    "cx" to op.bounds.cx.roundToInt(),
                    "cy" to op.bounds.cy.roundToInt(),
                    "width" to op.bounds.width.roundToInt(),
                    "height" to op.bounds.height.roundToInt(),
                    "startMs" to op.startNs / 1_000_000L,
                    "endMs" to op.endNs / 1_000_000L
                )
            }

            return ScreenshotRenderResult(
                base64Data = base64,
                mimeType = if (useJpeg) "image/jpeg" else "image/png",
                widthPx = outW,
                heightPx = outH,
                timeMs = targetTimeNs / 1_000_000L,
                totalDurationMs = compiled.totalDurationNs / 1_000_000L,
                activeSceneId = activeScene?.id ?: "none",
                activeSceneIndex = activeScene?.index ?: 0,
                visibleOps = visibleOpInfo
            )
        } finally {
            imgMap.values.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    fun renderThumbnailBitmap(
        projectId: String,
        scriptSource: String,
        defaultCursorOverride: CursorStyle? = null,
        requestedWidth: Int = 240,
        defaultOverrideSource: String? = null
    ): Bitmap? {
        val compiled = DslCompiler.compile(
            source = scriptSource,
            defaultCursorOverride = defaultCursorOverride,
            defaultOverrideSource = defaultOverrideSource ?: overrideSettingsRepo?.currentScript()
        )
        val firstScene = compiled.scenes.firstOrNull()
        val targetTimeNs = if (firstScene != null) {
            val dur = (firstScene.endNs - firstScene.startNs).coerceAtLeast(1L)
            (firstScene.startNs + (dur * 0.72f).toLong())
                .coerceIn(firstScene.startNs, (firstScene.endNs - 1_000_000L).coerceAtLeast(firstScene.startNs))
        } else {
            0L
        }
        val logW = compiled.logicalWidth.coerceAtLeast(1)
        val logH = compiled.logicalHeight.coerceAtLeast(1)
        val (outW, outH) = resolveOutputSize(logW, logH, requestedWidth.coerceIn(160, 480), null)

        val svgMap = mutableMapOf<String, BakedSvg>()
        val imgMap = mutableMapOf<String, Bitmap>()
        val assetsDir = File(context.filesDir, "projects/$projectId/assets").canonicalFile
        val assetsPrefix = assetsDir.path + File.separator

        return try {
            for (op in compiled.ops) {
                when (val payload = op.payload) {
                    is OpPayload.DrawSvg -> {
                        val key = "${payload.asset}:${payload.naturalOrder}"
                        if (!svgMap.containsKey(key)) {
                            svgMap[key] = svgRepo.getOrBake(payload.asset, payload.naturalOrder, projectId)
                        }
                    }
                    is OpPayload.DrawImage -> {
                        if (!imgMap.containsKey(payload.path)) {
                            val file = listOf(
                                File(assetsDir, payload.path.substringAfterLast('/').substringAfterLast('\\')),
                                File(assetsDir, payload.path)
                            ).firstOrNull { cand ->
                                val canon = try { cand.canonicalFile } catch (_: Exception) { null }
                                canon != null && canon.path.startsWith(assetsPrefix) && canon.exists() && canon.isFile
                            }
                            if (file != null) {
                                decodeSampledBitmap(file, 360)?.let { bmp -> imgMap[payload.path] = bmp }
                            }
                        }
                    }
                    else -> Unit
                }
            }
            val baked = BakedTimeline(compiled, svgMap, imgMap)
            val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            renderer.render(Canvas(bitmap), baked, targetTimeNs, Viewport(outW, outH), selectedOpId = null)
            bitmap
        } catch (_: Exception) {
            null
        } finally {
            imgMap.values.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun resolveOutputSize(logW: Int, logH: Int, reqW: Int?, reqH: Int?): Pair<Int, Int> {
        val ratio = logW.toFloat() / logH.toFloat()
        return when {
            reqW != null && reqH != null -> reqW.coerceIn(160, 1920) to reqH.coerceIn(160, 1920)
            reqW != null -> {
                val w = reqW.coerceIn(160, 1920)
                val h = (w / ratio).roundToInt().coerceIn(160, 1920)
                w to h
            }
            reqH != null -> {
                val h = reqH.coerceIn(160, 1920)
                val w = (h * ratio).roundToInt().coerceIn(160, 1920)
                w to h
            }
            else -> {
                val maxDim = 960f
                if (logW >= logH) {
                    val w = maxDim.toInt()
                    val h = (w / ratio).roundToInt().coerceAtLeast(160)
                    w to h
                } else {
                    val h = maxDim.toInt()
                    val w = (h * ratio).roundToInt().coerceAtLeast(160)
                    w to h
                }
            }
        }
    }

    private fun collectVisibleOps(
        compiled: CompiledTimeline,
        sceneIndex: Int,
        timeNs: Long
    ): List<TimelineOp> {
        val sceneOps = compiled.opsForScene(sceneIndex)
        val eraseAllAt = sceneOps
            .filter { (it.payload as? OpPayload.Erase)?.eraseAll == true && it.endNs <= timeNs }
            .maxOfOrNull { it.endNs } ?: Long.MIN_VALUE

        return sceneOps.filter { op ->
            op.payload !is OpPayload.Camera &&
                op.payload !is OpPayload.Erase &&
                op.startNs <= timeNs &&
                op.startNs >= eraseAllAt
        }
    }

    private fun drawDebugBoundsOverlay(
        canvas: Canvas,
        compiled: CompiledTimeline,
        ops: List<TimelineOp>,
        outW: Int,
        outH: Int,
        timeNs: Long
    ) {
        val logW = compiled.logicalWidth.toFloat().coerceAtLeast(1f)
        val logH = compiled.logicalHeight.toFloat().coerceAtLeast(1f)
        val uniformScale = min(outW / logW, outH / logH)
        val offsetX = (outW - logW * uniformScale) * 0.5f
        val offsetY = (outH - logH * uniformScale) * 0.5f

        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC0EA5E9.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
        }
        val tagBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xD90F172A.toInt()
            style = Paint.Style.FILL
        }
        val tagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 16f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }

        val activeSceneIdx = compiled.sceneAt(timeNs)?.index ?: 0
        val cam = resolveSceneCameraState(compiled, activeSceneIdx, timeNs)
        val rect = RectF()
        for (op in ops) {
            val camL = (op.bounds.cx - op.bounds.width * 0.5f - cam.panX) * cam.zoom + logW * 0.5f
            val camT = (op.bounds.cy - op.bounds.height * 0.5f - cam.panY) * cam.zoom + logH * 0.5f
            val camR = (op.bounds.cx + op.bounds.width * 0.5f - cam.panX) * cam.zoom + logW * 0.5f
            val camB = (op.bounds.cy + op.bounds.height * 0.5f - cam.panY) * cam.zoom + logH * 0.5f
            val l = offsetX + camL * uniformScale
            val t = offsetY + camT * uniformScale
            val r = offsetX + camR * uniformScale
            val b = offsetY + camB * uniformScale
            rect.set(l, t, r, b)
            canvas.drawRect(rect, boxPaint)

            val label = "#${op.opId} (${op.bounds.cx.roundToInt()},${op.bounds.cy.roundToInt()})"
            val tw = tagTextPaint.measureText(label)
            val pillTop = (t - 22f).coerceAtLeast(4f)
            val pillLeft = l.coerceIn(4f, (outW - tw - 16f).coerceAtLeast(4f))
            canvas.drawRoundRect(pillLeft, pillTop, pillLeft + tw + 12f, pillTop + 20f, 6f, 6f, tagBgPaint)
            canvas.drawText(label, pillLeft + 6f, pillTop + 15f, tagTextPaint)
        }

        val timeBadge = String.format(Locale.US, "t=%.2fs | %dx%d", timeNs / 1_000_000_000f, compiled.logicalWidth, compiled.logicalHeight)
        val badgeW = tagTextPaint.measureText(timeBadge)
        canvas.drawRoundRect(8f, 8f, 20f + badgeW, 30f, 6f, 6f, tagBgPaint)
        canvas.drawText(timeBadge, 14f, 24f, tagTextPaint)
    }

    private fun payloadKind(payload: OpPayload): String = when (payload) {
        is OpPayload.DrawSvg -> "draw_svg"
        is OpPayload.DrawImage -> "draw_image"
        is OpPayload.Chart -> "chart_${payload.kind.dslName}"
        is OpPayload.Counter -> "counter"
        is OpPayload.Text -> "text"
        is OpPayload.Callout -> "callout"
        is OpPayload.Connect -> "connect"
        is OpPayload.Erase -> "erase"
        is OpPayload.Camera -> "camera"
        is OpPayload.Card -> "card"
        is OpPayload.Shape -> "shape_${payload.kind.dslName}"
        is OpPayload.Formula -> "formula"
        is OpPayload.Animate -> "animate"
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
}
