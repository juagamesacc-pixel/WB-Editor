package com.jua.wbeditor.render

import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.text.BreakIterator
import kotlin.math.hypot

data class BakedTextContour(
    val path: Path,
    val length: Float,
    val travelStartCumulative: Float,
    val drawStartCumulative: Float,
    val drawEndCumulative: Float,
    val prevEndX: Float,
    val prevEndY: Float,
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float
)

data class BakedGlyph(
    val fullPath: Path,
    val contours: List<BakedTextContour>,
    val travelStartCumulative: Float,
    val drawStartCumulative: Float,
    val drawEndCumulative: Float,
    val prevEndX: Float,
    val prevEndY: Float,
    val firstStartX: Float,
    val firstStartY: Float,
    val lastEndX: Float,
    val lastEndY: Float,
    val fallbackText: String? = null,
    val fallbackX: Float = 0f,
    val fallbackBaselineY: Float = 0f,
    val fallbackWidth: Float = 0f
) {
    val drawLength: Float get() = (drawEndCumulative - drawStartCumulative).coerceAtLeast(0f)
}

data class BakedTextLayout(
    val layout: StaticLayout,
    val glyphs: List<BakedGlyph>,
    val totalLength: Float,
    val firstStartX: Float,
    val firstStartY: Float,
    val lastEndX: Float,
    val lastEndY: Float
)

object TextPathBaker {

    private data class RawContour(
        val path: Path,
        val length: Float,
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float,
        val area: Float,
        val top: Float,
        val left: Float
    )

    fun bake(
        content: String,
        textPaint: TextPaint,
        fontSize: Float,
        maxWidth: Int,
        alignCenter: Boolean
    ): BakedTextLayout {
        val prevAlign = textPaint.textAlign
        textPaint.textSize = fontSize
        textPaint.textAlign = Paint.Align.LEFT

        val layout = StaticLayout.Builder
            .obtain(content, 0, content.length, textPaint, maxWidth.coerceAtLeast(100))
            .setAlignment(if (alignCenter) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .build()

        val glyphs = mutableListOf<BakedGlyph>()
        val boundsRect = RectF()
        val pos = FloatArray(2)
        val pm = PathMeasure()
        val breakIterator = BreakIterator.getCharacterInstance()

        var cumulative = 0f
        var prevEndX = 0f
        var prevEndY = 0f
        var hasAnyPoint = false

        for (lineIdx in 0 until layout.lineCount) {
            val lineStart = layout.getLineStart(lineIdx)
            val lineEnd = layout.getLineEnd(lineIdx)
            if (lineStart >= lineEnd) continue

            val baselineY = layout.getLineBaseline(lineIdx).toFloat()
            val lineSlice = content.substring(lineStart, lineEnd)
            breakIterator.setText(lineSlice)

            var gStart = breakIterator.first()
            var gEnd = breakIterator.next()
            while (gEnd != BreakIterator.DONE) {
                val absStart = lineStart + gStart
                val absEnd = lineStart + gEnd
                val cluster = content.substring(absStart, absEnd)

                if (cluster.isNotBlank()) {
                    val primaryX = layout.getPrimaryHorizontal(absStart)
                    val charX = if (layout.isRtlCharAt(absStart)) {
                        minOf(primaryX, layout.getPrimaryHorizontal(absEnd.coerceAtMost(content.length)))
                    } else {
                        primaryX
                    }

                    val glyphPath = Path()
                    textPaint.getTextPath(content, absStart, absEnd, charX, baselineY, glyphPath)

                    val rawContours = mutableListOf<RawContour>()
                    if (!glyphPath.isEmpty) {
                        pm.setPath(glyphPath, false)
                        do {
                            val cLen = pm.length
                            if (cLen > 0.5f) {
                                val segPath = Path()
                                pm.getSegment(0f, cLen, segPath, true)
                                segPath.computeBounds(boundsRect, true)
                                pm.getPosTan(0f, pos, null)
                                val sx = pos[0]
                                val sy = pos[1]
                                pm.getPosTan(cLen, pos, null)
                                val ex = pos[0]
                                val ey = pos[1]
                                rawContours.add(
                                    RawContour(
                                        path = segPath,
                                        length = cLen,
                                        startX = sx,
                                        startY = sy,
                                        endX = ex,
                                        endY = ey,
                                        area = boundsRect.width() * boundsRect.height(),
                                        top = boundsRect.top,
                                        left = boundsRect.left
                                    )
                                )
                            }
                        } while (pm.nextContour())
                    }

                    if (rawContours.isNotEmpty()) {
                        // Draw main body/outer contour before inner counters and dots (e.g. i, j, !, ?, O, A, e)
                        rawContours.sortWith(
                            compareByDescending<RawContour> { it.area }
                                .thenBy { it.top }
                                .thenBy { it.left }
                        )

                        val bakedContours = mutableListOf<BakedTextContour>()
                        var glyphTravelStart = cumulative
                        var glyphDrawStart = cumulative
                        var glyphPrevEndX = prevEndX
                        var glyphPrevEndY = prevEndY

                        rawContours.forEachIndexed { cIdx, rc ->
                            val isSameGlyph = cIdx > 0
                            val gapDist = if (!hasAnyPoint) 0f else hypot(rc.startX - prevEndX, rc.startY - prevEndY)
                            val travelLen = when {
                                !hasAnyPoint -> 0f
                                isSameGlyph -> minOf(gapDist * 0.25f, fontSize * 0.22f).coerceAtLeast(2.5f)
                                else -> minOf(gapDist * 0.30f, fontSize * 0.65f).coerceAtLeast(6f)
                            }
                            val cTravelStart = cumulative
                            val cDrawStart = cumulative + travelLen
                            val cDrawEnd = cDrawStart + rc.length

                            if (cIdx == 0) {
                                glyphTravelStart = cTravelStart
                                glyphDrawStart = cDrawStart
                                glyphPrevEndX = if (hasAnyPoint) prevEndX else rc.startX
                                glyphPrevEndY = if (hasAnyPoint) prevEndY else rc.startY
                            }

                            bakedContours.add(
                                BakedTextContour(
                                    path = rc.path,
                                    length = rc.length,
                                    travelStartCumulative = cTravelStart,
                                    drawStartCumulative = cDrawStart,
                                    drawEndCumulative = cDrawEnd,
                                    prevEndX = if (hasAnyPoint) prevEndX else rc.startX,
                                    prevEndY = if (hasAnyPoint) prevEndY else rc.startY,
                                    startX = rc.startX,
                                    startY = rc.startY,
                                    endX = rc.endX,
                                    endY = rc.endY
                                )
                            )
                            cumulative = cDrawEnd
                            prevEndX = rc.endX
                            prevEndY = rc.endY
                            hasAnyPoint = true
                        }

                        val firstC = bakedContours.first()
                        val lastC = bakedContours.last()
                        glyphs.add(
                            BakedGlyph(
                                fullPath = glyphPath,
                                contours = bakedContours,
                                travelStartCumulative = glyphTravelStart,
                                drawStartCumulative = glyphDrawStart,
                                drawEndCumulative = cumulative,
                                prevEndX = glyphPrevEndX,
                                prevEndY = glyphPrevEndY,
                                firstStartX = firstC.startX,
                                firstStartY = firstC.startY,
                                lastEndX = lastC.endX,
                                lastEndY = lastC.endY
                            )
                        )
                    } else {
                        // Fallback for color emojis or glyphs without vector outlines
                        val charW = textPaint.measureText(content, absStart, absEnd).coerceAtLeast(fontSize * 0.35f)
                        val midY = baselineY - fontSize * 0.32f
                        val gapDist = if (!hasAnyPoint) 0f else hypot(charX - prevEndX, midY - prevEndY)
                        val travelLen = if (!hasAnyPoint) 0f else minOf(gapDist * 0.30f, fontSize * 0.65f).coerceAtLeast(6f)
                        val glyphTravelStart = cumulative
                        val glyphDrawStart = cumulative + travelLen
                        val drawSpan = maxOf(charW, fontSize * 0.45f)
                        val glyphDrawEnd = glyphDrawStart + drawSpan

                        glyphs.add(
                            BakedGlyph(
                                fullPath = glyphPath,
                                contours = emptyList(),
                                travelStartCumulative = glyphTravelStart,
                                drawStartCumulative = glyphDrawStart,
                                drawEndCumulative = glyphDrawEnd,
                                prevEndX = if (hasAnyPoint) prevEndX else charX,
                                prevEndY = if (hasAnyPoint) prevEndY else midY,
                                firstStartX = charX,
                                firstStartY = midY,
                                lastEndX = charX + charW,
                                lastEndY = midY,
                                fallbackText = cluster,
                                fallbackX = charX,
                                fallbackBaselineY = baselineY,
                                fallbackWidth = charW
                            )
                        )
                        cumulative = glyphDrawEnd
                        prevEndX = charX + charW
                        prevEndY = midY
                        hasAnyPoint = true
                    }
                }

                gStart = gEnd
                gEnd = breakIterator.next()
            }
        }

        textPaint.textAlign = prevAlign

        val firstStartX = glyphs.firstOrNull()?.firstStartX ?: (layout.width * 0.25f)
        val firstStartY = glyphs.firstOrNull()?.firstStartY ?: (layout.height * 0.5f)
        val lastEndX = glyphs.lastOrNull()?.lastEndX ?: (layout.width * 0.75f)
        val lastEndY = glyphs.lastOrNull()?.lastEndY ?: (layout.height * 0.5f)

        return BakedTextLayout(
            layout = layout,
            glyphs = glyphs,
            totalLength = cumulative,
            firstStartX = firstStartX,
            firstStartY = firstStartY,
            lastEndX = lastEndX,
            lastEndY = lastEndY
        )
    }
}
