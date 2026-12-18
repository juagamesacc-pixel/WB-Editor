package com.jua.wbeditor.svg

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Picture
import android.graphics.RectF
import android.util.LruCache
import android.util.Xml
import androidx.core.graphics.PathParser
import com.caverock.androidsvg.SVG
import com.jua.wbeditor.dsl.AssetRef
import com.jua.wbeditor.dsl.DslCompiler
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.StandardCharsets

enum class SvgDrawKind {
    PURE_STROKE,
    FILLED_SYNTHETIC_OUTLINE,
    HYBRID,
    RASTER_WIPE
}

data class BakedContour(
    val path: Path,
    val length: Float,
    val travelStartCumulative: Float,
    val drawStartCumulative: Float,
    val drawEndCumulative: Float,
    val prevEndX: Float,
    val prevEndY: Float,
    val strokeColor: Int,
    val fillColor: Int,
    val hasStroke: Boolean,
    val hasFill: Boolean,
    val strokeWidthNormalized: Float,
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val centerX: Float,
    val centerY: Float
)

data class BakedSvg(
    val key: String,
    val kind: SvgDrawKind,
    val contours: List<BakedContour>,
    val totalLength: Float,
    val rasterFallback: Bitmap? = null,
    val warning: String? = null,
    val contentMinX: Float = -500f,
    val contentMinY: Float = -500f,
    val contentMaxX: Float = 500f,
    val contentMaxY: Float = 500f
)

data class SvgSafetyReport(
    val safe: Boolean,
    val tier1Eligible: Boolean,
    val nodeCount: Int,
    val pathCount: Int,
    val reason: String? = null
)

object SvgPreScanner {
    const val MAX_SVG_BYTES = 5 * 1024 * 1024 // 5 MB
    const val MAX_NODES = 6000
    const val MAX_USE_DEPTH = 16

    fun scan(bytes: ByteArray): SvgSafetyReport {
        if (bytes.size > MAX_SVG_BYTES) {
            return SvgSafetyReport(false, false, 0, 0, "SVG exceeds 5 MB limit")
        }
        val textPreview = String(bytes, 0, minOf(bytes.size, 4096), StandardCharsets.UTF_8).uppercase()
        if (textPreview.contains("<!DOCTYPE") || textPreview.contains("<!ENTITY")) {
            return SvgSafetyReport(false, false, 0, 0, "Blocked unsafe XML DOCTYPE/ENTITY declaration")
        }

        return try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(ByteArrayInputStream(bytes), "UTF-8")

            var nodeCount = 0
            var pathCount = 0
            var useDepth = 0
            var complexFeature = false

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    nodeCount++
                    if (nodeCount > MAX_NODES) {
                        return SvgSafetyReport(false, false, nodeCount, pathCount, "SVG exceeds $MAX_NODES node complexity cap")
                    }
                    when (parser.name?.lowercase()) {
                        "path", "circle", "rect", "line", "polyline", "polygon", "ellipse" -> pathCount++
                        "use" -> {
                            useDepth++
                            complexFeature = true
                            if (useDepth > MAX_USE_DEPTH) {
                                return SvgSafetyReport(false, false, nodeCount, pathCount, "SVG exceeds <use> recursion limit")
                            }
                        }
                        "style", "defs", "clippath", "mask", "lineargradient", "radialgradient",
                        "filter", "image", "text", "pattern" -> complexFeature = true
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    if (parser.name?.equals("use", ignoreCase = true) == true) {
                        useDepth = (useDepth - 1).coerceAtLeast(0)
                    }
                }
                event = parser.next()
            }
            SvgSafetyReport(
                safe = true,
                tier1Eligible = !complexFeature && pathCount in 1..1500,
                nodeCount = nodeCount,
                pathCount = pathCount
            )
        } catch (e: Exception) {
            SvgSafetyReport(false, false, 0, 0, "Malformed XML: ${e.message ?: "parse error"}")
        }
    }
}

private data class CapturedPrimitive(
    val path: Path,
    val strokeColor: Int,
    val fillColor: Int,
    val hasStroke: Boolean,
    val hasFill: Boolean,
    val strokeWidth: Float
)

/**
 * Custom Canvas subclass that captures primitives emitted by AndroidSVG 1.4
 * along with their active transformation matrix into normalized vector contours.
 */
private class PathCaptureCanvas(
    private val logicalSize: Float
) : Canvas() {
    val primitives = mutableListOf<CapturedPrimitive>()
    private val scratchBounds = RectF()

    override fun drawPath(path: Path, paint: Paint) {
        capturePath(path, paint)
    }

    override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        val p = Path().apply { addRect(left, top, right, bottom, Path.Direction.CW) }
        capturePath(p, paint)
    }

    override fun drawRect(rect: RectF, paint: Paint) {
        val p = Path().apply { addRect(rect, Path.Direction.CW) }
        capturePath(p, paint)
    }

    override fun drawRoundRect(rect: RectF, rx: Float, ry: Float, paint: Paint) {
        val p = Path().apply { addRoundRect(rect, rx, ry, Path.Direction.CW) }
        capturePath(p, paint)
    }

    override fun drawRoundRect(left: Float, top: Float, right: Float, bottom: Float, rx: Float, ry: Float, paint: Paint) {
        val p = Path().apply { addRoundRect(left, top, right, bottom, rx, ry, Path.Direction.CW) }
        capturePath(p, paint)
    }

    override fun drawCircle(cx: Float, cy: Float, radius: Float, paint: Paint) {
        val p = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
        capturePath(p, paint)
    }

    override fun drawOval(oval: RectF, paint: Paint) {
        val p = Path().apply { addOval(oval, Path.Direction.CW) }
        capturePath(p, paint)
    }

    override fun drawOval(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        val p = Path().apply { addOval(left, top, right, bottom, Path.Direction.CW) }
        capturePath(p, paint)
    }

    override fun drawLine(startX: Float, startY: Float, stopX: Float, stopY: Float, paint: Paint) {
        val p = Path().apply {
            moveTo(startX, startY)
            lineTo(stopX, stopY)
        }
        capturePath(p, paint)
    }

    private fun capturePath(raw: Path, paint: Paint) {
        val transformed = Path(raw)
        @Suppress("DEPRECATION")
        val mat = Matrix(matrix)
        transformed.transform(mat)
        transformed.computeBounds(scratchBounds, true)
        if (scratchBounds.width() <= 0.001f && scratchBounds.height() <= 0.001f) return
        // Ignore full-canvas background rectangles emitted by some SVG editors
        if (scratchBounds.width() >= logicalSize * 0.99f && scratchBounds.height() >= logicalSize * 0.99f &&
            paint.style == Paint.Style.FILL && (paint.color and 0x00FFFFFF) == 0x00FFFFFF
        ) {
            return
        }

        val alpha = paint.alpha
        if (alpha == 0) return

        val isStroke = paint.style == Paint.Style.STROKE || paint.style == Paint.Style.FILL_AND_STROKE
        val isFill = paint.style == Paint.Style.FILL || paint.style == Paint.Style.FILL_AND_STROKE
        val color = paint.color

        primitives.add(
            CapturedPrimitive(
                path = transformed,
                strokeColor = if (isStroke) color else 0,
                fillColor = if (isFill) color else 0,
                hasStroke = isStroke,
                hasFill = isFill,
                strokeWidth = if (isStroke) paint.strokeWidth.coerceAtLeast(1f) else 2f
            )
        )
    }
}

class SvgAssetRepository(private val appAssetsDirProvider: () -> File) {

    // Bounded 64 MiB-equivalent item budget (~160 complex SVGs)
    private val cache = object : LruCache<String, BakedSvg>(160) {}

    fun getOrBake(
        asset: AssetRef,
        naturalOrder: Boolean = true,
        projectId: String? = null
    ): BakedSvg {
        val key = when (asset) {
            is AssetRef.Icon -> "icon:${asset.name}:$naturalOrder"
            is AssetRef.Shape -> "shape:${asset.name}:$naturalOrder"
            is AssetRef.SvgFile -> "svg:${projectId ?: "global"}:${asset.path}:$naturalOrder"
            is AssetRef.Image -> "img:${projectId ?: "global"}:${asset.path}"
        }
        cache.get(key)?.let { return it }

        val baked = when (asset) {
            is AssetRef.Icon -> bakeBundledIcon(key, asset.name, naturalOrder)
            is AssetRef.Shape -> bakeShape(key, asset.name)
            is AssetRef.SvgFile -> bakeExternalSvg(key, asset.path, projectId, naturalOrder)
            is AssetRef.Image -> BakedSvg(
                key = key,
                kind = SvgDrawKind.RASTER_WIPE,
                contours = emptyList(),
                totalLength = 0f
            )
        }
        cache.put(key, baked)
        return baked
    }

    fun bakeSvgBytes(key: String, bytes: ByteArray, naturalOrder: Boolean = true): BakedSvg {
        val report = SvgPreScanner.scan(bytes)
        if (!report.safe) {
            return bakeFallbackBox(key, warning = report.reason ?: "Blocked unsafe SVG")
        }
        if (report.tier1Eligible) {
            val fast = tryBakeTier1(key, bytes, naturalOrder)
            if (fast != null && fast.contours.isNotEmpty()) return fast
        }
        return bakeTier2AndroidSvg(key, bytes, naturalOrder)
    }

    fun evictIcon(name: String) {
        cache.remove("icon:$name:true")
        cache.remove("icon:$name:false")
    }

    fun evictSvg(pathName: String) {
        cache.snapshot().keys
            .filter { it.startsWith("svg:") && (it.contains(":$pathName:") || it.contains(":${pathName.substringAfterLast('/')}:")) }
            .forEach { cache.remove(it) }
    }

    fun listSharedSvgs(): List<String> {
        val dir = File(appAssetsDirProvider(), "shared")
        if (!dir.exists()) return emptyList()
        return dir.listFiles { f -> f.isFile && f.extension.equals("svg", ignoreCase = true) }
            ?.map { it.name }
            ?.sorted()
            ?: emptyList()
    }

    fun listProjectSvgs(projectId: String): List<String> {
        val dir = File(appAssetsDirProvider(), "$projectId/assets")
        val proj = if (dir.exists()) {
            dir.listFiles { f -> f.isFile && f.extension.equals("svg", ignoreCase = true) }
                ?.map { it.name }
                ?: emptyList()
        } else emptyList()
        return (proj + listSharedSvgs()).distinct().sorted()
    }

    fun resolveImageFile(projectId: String?, pathName: String): File? {
        val rootDir = appAssetsDirProvider().canonicalFile
        val cleanPid = projectId?.takeIf { it.isNotBlank() && !it.contains('/') && !it.contains('\\') && !it.contains("..") }
        val allowedDirs = buildList {
            if (cleanPid != null) add(File(rootDir, "$cleanPid/assets").canonicalFile)
            add(File(rootDir, "shared").canonicalFile)
        }
        val normalizedLeaf = pathName.substringAfterLast('/').substringAfterLast('\\')
        for (dir in allowedDirs) {
            val prefix = dir.path + File.separator
            for (rel in listOf(pathName, normalizedLeaf)) {
                val cand = try { File(dir, rel).canonicalFile } catch (_: Exception) { null } ?: continue
                if (cand.path.startsWith(prefix) && cand.exists() && cand.isFile) {
                    return cand
                }
            }
        }
        return null
    }

    private fun bakeBundledIcon(key: String, name: String, naturalOrder: Boolean): BakedSvg {
        val icon = BundledIconCatalog.find(name) ?: BundledIconCatalog.find("sparkles")!!
        val primitives = icon.paths.mapNotNull { pathData ->
            try {
                val p = PathParser.createPathFromPathData(pathData)
                CapturedPrimitive(
                    path = p,
                    strokeColor = 0,
                    fillColor = 0,
                    hasStroke = true,
                    hasFill = false,
                    strokeWidth = 2.0f
                )
            } catch (_: Exception) {
                null
            }
        }
        return normalizeAndBakeContours(key, primitives, 24f, 24f, naturalOrder, null)
    }

    private fun bakeShape(key: String, name: String): BakedSvg {
        val iconName = when (name.lowercase()) {
            "circle" -> "circle"
            "card" -> "card"
            "arrow" -> "arrow_right"
            else -> "box"
        }
        return bakeBundledIcon(key, iconName, naturalOrder = true)
    }

    private fun bakeExternalSvg(
        key: String,
        pathName: String,
        projectId: String?,
        naturalOrder: Boolean
    ): BakedSvg {
        val rootDir = appAssetsDirProvider().canonicalFile
        val cleanPid = projectId?.takeIf { it.isNotBlank() && !it.contains('/') && !it.contains('\\') && !it.contains("..") }
        val allowedDirs = buildList {
            if (cleanPid != null) add(File(rootDir, "$cleanPid/assets").canonicalFile)
            add(File(rootDir, "shared").canonicalFile)
        }
        val normalizedLeaf = pathName.substringAfterLast('/').substringAfterLast('\\')
        var resolvedFile: File? = null
        for (dir in allowedDirs) {
            val prefix = dir.path + File.separator
            for (rel in listOf(pathName, normalizedLeaf)) {
                val cand = try { File(dir, rel).canonicalFile } catch (_: Exception) { null } ?: continue
                if (cand.path.startsWith(prefix) && cand.exists() && cand.isFile) {
                    resolvedFile = cand
                    break
                }
            }
            if (resolvedFile != null) break
        }
        val file = resolvedFile ?: return bakeFallbackBox(key, warning = "SVG '$pathName' not found in project assets")

        return try {
            val bytes = file.readBytes()
            bakeSvgBytes(key, bytes, naturalOrder)
        } catch (e: Exception) {
            bakeFallbackBox(key, warning = "Failed reading SVG: ${e.message}")
        }
    }

    private fun tryBakeTier1(key: String, bytes: ByteArray, naturalOrder: Boolean): BakedSvg? {
        return try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(ByteArrayInputStream(bytes), "UTF-8")

            var viewW = 24f
            var viewH = 24f
            val primitives = mutableListOf<CapturedPrimitive>()

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    when (parser.name?.lowercase()) {
                        "svg" -> {
                            val vb = parser.getAttributeValue(null, "viewBox")
                            if (!vb.isNullOrBlank()) {
                                val nums = vb.trim().split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
                                if (nums.size == 4 && nums[2] > 0f && nums[3] > 0f) {
                                    viewW = nums[2]
                                    viewH = nums[3]
                                }
                            } else {
                                viewW = parser.getAttributeValue(null, "width")?.replace("px", "")?.toFloatOrNull() ?: 24f
                                viewH = parser.getAttributeValue(null, "height")?.replace("px", "")?.toFloatOrNull() ?: 24f
                            }
                        }
                        "path" -> {
                            val d = parser.getAttributeValue(null, "d")
                            if (!d.isNullOrBlank()) {
                                val p = PathParser.createPathFromPathData(d)
                                val strokeAttr = parser.getAttributeValue(null, "stroke")
                                val fillAttr = parser.getAttributeValue(null, "fill")
                                val hasStroke = strokeAttr != null && !strokeAttr.equals("none", true)
                                val hasFill = fillAttr != null && !fillAttr.equals("none", true)
                                val sw = parser.getAttributeValue(null, "stroke-width")?.toFloatOrNull() ?: 2f
                                primitives.add(
                                    CapturedPrimitive(
                                        path = p,
                                        strokeColor = DslCompiler.parseColorOrDefault(strokeAttr, 0xFF181C24.toInt()),
                                        fillColor = DslCompiler.parseColorOrDefault(fillAttr, 0xFF3B5BDB.toInt()),
                                        hasStroke = hasStroke || !hasFill,
                                        hasFill = hasFill,
                                        strokeWidth = sw
                                    )
                                )
                            }
                        }
                        "circle" -> {
                            val cx = parser.getAttributeValue(null, "cx")?.toFloatOrNull() ?: 0f
                            val cy = parser.getAttributeValue(null, "cy")?.toFloatOrNull() ?: 0f
                            val r = parser.getAttributeValue(null, "r")?.toFloatOrNull() ?: 0f
                            if (r > 0f) {
                                val p = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
                                val strokeAttr = parser.getAttributeValue(null, "stroke")
                                val fillAttr = parser.getAttributeValue(null, "fill")
                                val hasStroke = strokeAttr != null && !strokeAttr.equals("none", true)
                                val hasFill = fillAttr != null && !fillAttr.equals("none", true)
                                val sw = parser.getAttributeValue(null, "stroke-width")?.toFloatOrNull() ?: 2f
                                primitives.add(
                                    CapturedPrimitive(
                                        path = p,
                                        strokeColor = DslCompiler.parseColorOrDefault(strokeAttr, 0xFF181C24.toInt()),
                                        fillColor = DslCompiler.parseColorOrDefault(fillAttr, 0xFF3B5BDB.toInt()),
                                        hasStroke = hasStroke || !hasFill,
                                        hasFill = hasFill,
                                        strokeWidth = sw
                                    )
                                )
                            }
                        }
                        "rect" -> {
                            val x = parser.getAttributeValue(null, "x")?.toFloatOrNull() ?: 0f
                            val y = parser.getAttributeValue(null, "y")?.toFloatOrNull() ?: 0f
                            val w = parser.getAttributeValue(null, "width")?.toFloatOrNull() ?: 0f
                            val h = parser.getAttributeValue(null, "height")?.toFloatOrNull() ?: 0f
                            val rx = parser.getAttributeValue(null, "rx")?.toFloatOrNull() ?: 0f
                            val ry = parser.getAttributeValue(null, "ry")?.toFloatOrNull() ?: rx
                            if (w > 0f && h > 0f) {
                                val p = Path().apply {
                                    if (rx > 0f || ry > 0f) {
                                        addRoundRect(x, y, x + w, y + h, rx.coerceAtLeast(0f), ry.coerceAtLeast(0f), Path.Direction.CW)
                                    } else {
                                        addRect(x, y, x + w, y + h, Path.Direction.CW)
                                    }
                                }
                                val strokeAttr = parser.getAttributeValue(null, "stroke")
                                val fillAttr = parser.getAttributeValue(null, "fill")
                                val hasStroke = strokeAttr != null && !strokeAttr.equals("none", true)
                                val hasFill = fillAttr != null && !fillAttr.equals("none", true)
                                val sw = parser.getAttributeValue(null, "stroke-width")?.toFloatOrNull() ?: 2f
                                primitives.add(
                                    CapturedPrimitive(
                                        path = p,
                                        strokeColor = DslCompiler.parseColorOrDefault(strokeAttr, 0xFF181C24.toInt()),
                                        fillColor = DslCompiler.parseColorOrDefault(fillAttr, 0xFF3B5BDB.toInt()),
                                        hasStroke = hasStroke || !hasFill,
                                        hasFill = hasFill,
                                        strokeWidth = sw
                                    )
                                )
                            }
                        }
                    }
                }
                event = parser.next()
            }
            if (primitives.isEmpty()) null
            else normalizeAndBakeContours(key, primitives, viewW, viewH, naturalOrder, null)
        } catch (_: Exception) {
            null
        }
    }

    private fun bakeTier2AndroidSvg(key: String, bytes: ByteArray, naturalOrder: Boolean): BakedSvg {
        return try {
            val svgText = String(bytes, StandardCharsets.UTF_8)
            val svg = SVG.getFromString(svgText)
            val docW = svg.documentWidth.takeIf { it > 0f } ?: svg.documentViewBox?.width() ?: 512f
            val docH = svg.documentHeight.takeIf { it > 0f } ?: svg.documentViewBox?.height() ?: 512f
            svg.setDocumentWidth("512px")
            svg.setDocumentHeight("512px")

            val capture = PathCaptureCanvas(512f)
            svg.renderToCanvas(capture)

            if (capture.primitives.isEmpty() || capture.primitives.size > 1500) {
                // Raster + Scribble-Wipe fallback so complex/filter SVGs never fail
                val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
                val bmpCanvas = Canvas(bmp)
                val pic: Picture = svg.renderToPicture(512, 512)
                bmpCanvas.drawPicture(pic)
                return BakedSvg(
                    key = key,
                    kind = SvgDrawKind.RASTER_WIPE,
                    contours = emptyList(),
                    totalLength = 1f,
                    rasterFallback = bmp,
                    warning = if (capture.primitives.size > 1500) "High-complexity SVG uses scribble-wipe mode" else null
                )
            }

            normalizeAndBakeContours(
                key = key,
                primitives = capture.primitives,
                sourceW = 512f,
                sourceH = 512f,
                naturalOrder = naturalOrder,
                warning = if (docW <= 0f || docH <= 0f) "Normalized SVG bounds" else null
            )
        } catch (e: Exception) {
            bakeFallbackBox(key, warning = "SVG render fallback: ${e.message}")
        }
    }

    companion object {
        const val CANONICAL_SIZE = 1000f
    }

    private fun normalizeAndBakeContours(
        key: String,
        primitives: List<CapturedPrimitive>,
        sourceW: Float,
        sourceH: Float,
        naturalOrder: Boolean,
        warning: String?
    ): BakedSvg {
        // Compute tight bounding box across all primitives to normalize cleanly into [-500..500]
        // High-resolution canonical space ensures Skia PathMeasure curve flattening (~0.5 unit tol)
        // stays sub-0.05% accurate so the pen hugs every curve smoothly.
        val totalBounds = RectF()
        val tempBounds = RectF()
        var first = true
        for (prim in primitives) {
            prim.path.computeBounds(tempBounds, true)
            if (tempBounds.isEmpty && tempBounds.width() == 0f && tempBounds.height() == 0f) continue
            if (first) {
                totalBounds.set(tempBounds)
                first = false
            } else {
                totalBounds.union(tempBounds)
            }
        }
        val bw = totalBounds.width().coerceAtLeast(sourceW * 0.1f).coerceAtLeast(1f)
        val bh = totalBounds.height().coerceAtLeast(sourceH * 0.1f).coerceAtLeast(1f)
        val scale = CANONICAL_SIZE / maxOf(bw, bh)
        val cx = totalBounds.centerX()
        val cy = totalBounds.centerY()

        val normMatrix = Matrix().apply {
            postTranslate(-cx, -cy)
            postScale(scale, scale)
        }

        val rawContours = mutableListOf<BakedContour>()
        var anyStroke = false
        var anyFill = false

        val pm = PathMeasure()
        val pos = FloatArray(2)
        val cBounds = RectF()

        val contentBounds = RectF()
        var hasContentBounds = false

        for (prim in primitives) {
            if (prim.hasStroke) anyStroke = true
            if (prim.hasFill) anyFill = true
            val transformed = Path(prim.path).apply { transform(normMatrix) }
            pm.setPath(transformed, false)
            do {
                val len = pm.length
                if (len > 2.0f) {
                    val contourPath = Path()
                    pm.getSegment(0f, len, contourPath, true)
                    pm.getPosTan(0f, pos, null)
                    val sx = pos[0]; val sy = pos[1]
                    pm.getPosTan(len, pos, null)
                    val ex = pos[0]; val ey = pos[1]
                    contourPath.computeBounds(cBounds, true)
                    if (!hasContentBounds) {
                        contentBounds.set(cBounds)
                        hasContentBounds = true
                    } else {
                        contentBounds.union(cBounds)
                    }

                    rawContours.add(
                        BakedContour(
                            path = contourPath,
                            length = len,
                            travelStartCumulative = 0f,
                            drawStartCumulative = 0f,
                            drawEndCumulative = 0f,
                            prevEndX = sx,
                            prevEndY = sy,
                            strokeColor = prim.strokeColor,
                            fillColor = prim.fillColor,
                            hasStroke = prim.hasStroke,
                            hasFill = prim.hasFill,
                            strokeWidthNormalized = (prim.strokeWidth * scale).coerceIn(4f, 46f),
                            startX = sx,
                            startY = sy,
                            endX = ex,
                            endY = ey,
                            centerX = cBounds.centerX(),
                            centerY = cBounds.centerY()
                        )
                    )
                }
            } while (pm.nextContour())
        }

        val ordered = if (naturalOrder && rawContours.size > 1) {
            // Nearest-neighbor pen chaining starting from the top-leftmost contour
            val remaining = rawContours.toMutableList()
            val startIdx = remaining.indices.minByOrNull { idx ->
                val c = remaining[idx]
                c.startY + c.startX * 0.5f
            } ?: 0
            val chained = mutableListOf(remaining.removeAt(startIdx))
            while (remaining.isNotEmpty()) {
                val last = chained.last()
                val nextIdx = remaining.indices.minByOrNull { idx ->
                    val cand = remaining[idx]
                    val dx = cand.startX - last.endX
                    val dy = cand.startY - last.endY
                    dx * dx + dy * dy
                } ?: 0
                chained.add(remaining.removeAt(nextIdx))
            }
            chained
        } else {
            rawContours
        }

        var cumulative = 0f
        val bakedContours = ordered.mapIndexed { idx, c ->
            val prev = if (idx > 0) ordered[idx - 1] else null
            val travelLen = if (prev != null) {
                val dx = c.startX - prev.endX
                val dy = c.startY - prev.endY
                val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (dist > 25f) (dist * 0.35f).coerceIn(30f, 220f) else 0f
            } else 0f

            val travelStart = cumulative
            val drawStart = travelStart + travelLen
            val drawEnd = drawStart + c.length
            cumulative = drawEnd
            c.copy(
                travelStartCumulative = travelStart,
                drawStartCumulative = drawStart,
                drawEndCumulative = drawEnd,
                prevEndX = prev?.endX ?: c.startX,
                prevEndY = prev?.endY ?: c.startY
            )
        }

        val kind = when {
            anyFill && !anyStroke -> SvgDrawKind.FILLED_SYNTHETIC_OUTLINE
            anyFill && anyStroke -> SvgDrawKind.HYBRID
            else -> SvgDrawKind.PURE_STROKE
        }

        return BakedSvg(
            key = key,
            kind = kind,
            contours = bakedContours,
            totalLength = cumulative.coerceAtLeast(1f),
            warning = warning,
            contentMinX = if (hasContentBounds) contentBounds.left else -500f,
            contentMinY = if (hasContentBounds) contentBounds.top else -500f,
            contentMaxX = if (hasContentBounds) contentBounds.right else 500f,
            contentMaxY = if (hasContentBounds) contentBounds.bottom else 500f
        )
    }

    private fun bakeFallbackBox(key: String, warning: String): BakedSvg {
        val p = Path().apply {
            addRoundRect(-0.42f, -0.42f, 0.42f, 0.42f, 0.08f, 0.08f, Path.Direction.CW)
            moveTo(-0.2f, -0.2f); lineTo(0.2f, 0.2f)
            moveTo(0.2f, -0.2f); lineTo(-0.2f, 0.2f)
        }
        return normalizeAndBakeContours(
            key = key,
            primitives = listOf(CapturedPrimitive(p, 0xFFE03131.toInt(), 0, true, false, 2f)),
            sourceW = 1f,
            sourceH = 1f,
            naturalOrder = false,
            warning = warning
        )
    }
}
