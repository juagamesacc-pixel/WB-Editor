package com.jua.wbeditor.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.jua.wbeditor.dsl.CursorStyle
import kotlin.math.sin

class HandCursorDrawer {
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x2E000000
        style = Paint.Style.FILL
    }
    private val skinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF2C5A4.toInt()
        style = Paint.Style.FILL
    }
    private val skinShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE2A982.toInt()
        style = Paint.Style.FILL
    }
    private val skinStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF9A6848.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.0f
        strokeJoin = Paint.Join.ROUND
    }
    private val cuffPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1E293B.toInt()
        style = Paint.Style.FILL
    }
    private val markerBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF8FAFC.toInt()
        style = Paint.Style.FILL
    }
    private val markerAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF3B5BDB.toInt()
        style = Paint.Style.FILL
    }
    private val markerOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF334155.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.0f
        strokeJoin = Paint.Join.ROUND
    }
    private val stylusBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1E293B.toInt()
        style = Paint.Style.FILL
    }
    private val stylusSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF475569.toInt()
        style = Paint.Style.FILL
    }
    private val stylusHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF5B7CFA.toInt()
        style = Paint.Style.FILL
    }
    private val nibPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0F172A.toInt()
        style = Paint.Style.FILL
    }

    // Coaxial ~38° down-right ergonomic geometry (pen nib tip anchored precisely at (0, 0))
    private val nibConePath = Path().apply {
        moveTo(0f, 0f)
        lineTo(24f, 10f)
        lineTo(14f, 22f)
        close()
    }

    private val markerBarrelPath = Path().apply {
        moveTo(14f, 22f)
        lineTo(24f, 10f)
        lineTo(164f, 118f)
        lineTo(144f, 140f)
        close()
    }

    private val markerCollarPath = Path().apply {
        moveTo(22f, 13f)
        lineTo(42f, 28f)
        lineTo(31f, 38f)
        lineTo(14f, 22f)
        close()
    }

    private val markerEndCapPath = Path().apply {
        moveTo(138f, 113f)
        lineTo(149f, 104f)
        lineTo(168f, 120f)
        lineTo(148f, 143f)
        lineTo(136f, 134f)
        close()
    }

    // Hand palm + wrist + cuff aligned seamlessly along the same down-right grip axis
    private val palmPath = Path().apply {
        moveTo(64f, 14f)
        cubicTo(98f, 4f, 138f, 26f, 168f, 64f)
        lineTo(232f, 138f)
        lineTo(168f, 198f)
        cubicTo(126f, 166f, 94f, 146f, 68f, 118f)
        cubicTo(48f, 96f, 44f, 64f, 54f, 42f)
        close()
    }

    // Curled middle/ring knuckles supporting under the barrel
    private val lowerFingersPath = Path().apply {
        moveTo(52f, 52f)
        cubicTo(68f, 56f, 88f, 70f, 92f, 86f)
        cubicTo(95f, 98f, 80f, 108f, 62f, 96f)
        cubicTo(48f, 86f, 42f, 66f, 52f, 52f)
        close()
    }

    // Index finger resting along top-right of the marker grip
    private val indexFingerPath = Path().apply {
        moveTo(38f, 22f)
        cubicTo(58f, 8f, 98f, 22f, 116f, 48f)
        cubicTo(124f, 60f, 106f, 72f, 84f, 58f)
        cubicTo(64f, 46f, 44f, 36f, 38f, 22f)
        close()
    }

    // Thumb pinching the left-front side of the marker grip
    private val thumbPath = Path().apply {
        moveTo(32f, 32f)
        cubicTo(44f, 46f, 74f, 64f, 94f, 60f)
        cubicTo(106f, 58f, 104f, 42f, 84f, 32f)
        cubicTo(64f, 22f, 40f, 20f, 32f, 32f)
        close()
    }

    private val cuffPath = Path().apply {
        moveTo(212f, 116f)
        lineTo(298f, 202f)
        lineTo(218f, 276f)
        lineTo(148f, 178f)
        close()
    }

    // Sleek coaxial stylus geometry (tip at (0, 0))
    private val stylusTipPath = Path().apply {
        moveTo(0f, 0f)
        lineTo(22f, 10f)
        lineTo(14f, 20f)
        close()
    }

    private val stylusBodyPath = Path().apply {
        moveTo(14f, 20f)
        lineTo(22f, 10f)
        lineTo(168f, 128f)
        lineTo(156f, 140f)
        close()
    }

    private val stylusAccentBandPath = Path().apply {
        moveTo(32f, 18f)
        lineTo(44f, 28f)
        lineTo(36f, 38f)
        lineTo(24f, 28f)
        close()
    }

    fun draw(
        canvas: Canvas,
        style: CursorStyle,
        tipX: Float,
        tipY: Float,
        inkColor: Int,
        liftProgress: Float = 0f,
        horizontalVelocity: Float = 0f,
        scaleFactor: Float = 1.0f
    ) {
        if (style == CursorStyle.NONE) return

        // Smooth parabolic lift when gliding between disconnected contours
        val liftArc = sin(liftProgress.coerceIn(0f, 1f) * Math.PI).toFloat()
        val liftOffsetY = liftArc * 18f
        val dynamicScale = scaleFactor * (1f + liftArc * 0.04f)
        // Ultra-gentle ergonomic wrist micro-tilt (no wild rotation)
        val wristMicroTilt = (horizontalVelocity * 1.4f).coerceIn(-1.5f, 1.5f)

        canvas.save()
        canvas.translate(tipX, tipY - liftOffsetY)
        canvas.scale(dynamicScale, dynamicScale)
        canvas.rotate(wristMicroTilt)

        when (style) {
            CursorStyle.MARKER -> {
                val opaqueInk = makeOpaque(inkColor)
                markerAccentPaint.color = opaqueInk
                nibPaint.color = opaqueInk

                // Soft whiteboard drop shadow (shifts farther during pen lift)
                canvas.save()
                canvas.translate(6f + liftArc * 12f, 8f + liftArc * 14f)
                canvas.drawPath(markerBarrelPath, shadowPaint)
                canvas.drawPath(palmPath, shadowPaint)
                canvas.restore()

                // Lower supporting fingers & palm behind barrel
                canvas.drawPath(palmPath, skinPaint)
                canvas.drawPath(palmPath, skinStrokePaint)
                canvas.drawPath(lowerFingersPath, skinShadePaint)
                canvas.drawPath(lowerFingersPath, skinStrokePaint)

                // Coaxial marker nib + barrel
                canvas.drawPath(nibConePath, nibPaint)
                canvas.drawPath(markerBarrelPath, markerBodyPaint)
                canvas.drawPath(markerCollarPath, markerAccentPaint)
                canvas.drawPath(markerEndCapPath, markerAccentPaint)
                canvas.drawPath(markerBarrelPath, markerOutlinePaint)

                // Thumb & index finger gripping in front of the barrel
                canvas.drawPath(thumbPath, skinShadePaint)
                canvas.drawPath(thumbPath, skinStrokePaint)
                canvas.drawPath(indexFingerPath, skinPaint)
                canvas.drawPath(indexFingerPath, skinStrokePaint)

                // Sleeve cuff
                canvas.drawPath(cuffPath, cuffPaint)
            }
            CursorStyle.STYLUS -> {
                val opaqueInk = makeOpaque(inkColor)
                stylusHighlightPaint.color = opaqueInk
                nibPaint.color = opaqueInk

                canvas.save()
                canvas.translate(4f + liftArc * 10f, 6f + liftArc * 10f)
                canvas.drawPath(stylusBodyPath, shadowPaint)
                canvas.restore()

                canvas.drawPath(stylusTipPath, nibPaint)
                canvas.drawPath(stylusBodyPath, stylusBodyPaint)
                canvas.drawPath(stylusAccentBandPath, stylusHighlightPaint)
                canvas.drawCircle(0f, 0f, 2.8f, stylusHighlightPaint)
            }
            CursorStyle.PENCIL, CursorStyle.PEN, CursorStyle.CHALK, CursorStyle.BRUSH -> {
                val opaqueInk = makeOpaque(inkColor)
                val (barrelColor, collarColor, capColor, tipColor) = when (style) {
                    CursorStyle.PENCIL -> listOf(0xFFFACC15.toInt(), 0xFFE6C29F.toInt(), 0xFFFB7185.toInt(), 0xFF334155.toInt())
                    CursorStyle.PEN -> listOf(0xFF1E293B.toInt(), 0xFFFBBF24.toInt(), 0xFF94A3B8.toInt(), opaqueInk)
                    CursorStyle.CHALK -> listOf(opaqueInk, opaqueInk, opaqueInk, opaqueInk)
                    else -> listOf(0xFFB45309.toInt(), 0xFFCBD5E1.toInt(), 0xFF78350F.toInt(), opaqueInk)
                }
                canvas.save()
                canvas.translate(6f + liftArc * 12f, 8f + liftArc * 14f)
                canvas.drawPath(markerBarrelPath, shadowPaint)
                canvas.drawPath(palmPath, shadowPaint)
                canvas.restore()

                canvas.drawPath(palmPath, skinPaint)
                canvas.drawPath(palmPath, skinStrokePaint)
                canvas.drawPath(lowerFingersPath, skinShadePaint)
                canvas.drawPath(lowerFingersPath, skinStrokePaint)

                nibPaint.color = tipColor
                markerBodyPaint.color = barrelColor
                markerAccentPaint.color = collarColor
                canvas.drawPath(nibConePath, nibPaint)
                canvas.drawPath(markerBarrelPath, markerBodyPaint)
                canvas.drawPath(markerCollarPath, markerAccentPaint)
                markerAccentPaint.color = capColor
                canvas.drawPath(markerEndCapPath, markerAccentPaint)
                canvas.drawPath(markerBarrelPath, markerOutlinePaint)
                markerBodyPaint.color = 0xFFF8FAFC.toInt()

                canvas.drawPath(thumbPath, skinShadePaint)
                canvas.drawPath(thumbPath, skinStrokePaint)
                canvas.drawPath(indexFingerPath, skinPaint)
                canvas.drawPath(indexFingerPath, skinStrokePaint)
                canvas.drawPath(cuffPath, cuffPaint)
            }
            CursorStyle.FINGER -> {
                canvas.save()
                canvas.translate(5f + liftArc * 10f, 7f + liftArc * 12f)
                canvas.drawPath(palmPath, shadowPaint)
                canvas.drawPath(indexFingerPath, shadowPaint)
                canvas.restore()

                canvas.drawPath(palmPath, skinPaint)
                canvas.drawPath(palmPath, skinStrokePaint)
                canvas.drawPath(lowerFingersPath, skinShadePaint)
                canvas.drawPath(lowerFingersPath, skinStrokePaint)
                canvas.drawPath(thumbPath, skinShadePaint)
                canvas.drawPath(thumbPath, skinStrokePaint)
                canvas.save()
                canvas.translate(-22f, -18f)
                canvas.drawPath(indexFingerPath, skinPaint)
                canvas.drawPath(indexFingerPath, skinStrokePaint)
                canvas.restore()
                canvas.drawPath(cuffPath, cuffPaint)
            }
            CursorStyle.NONE -> Unit
        }
        canvas.restore()
    }

    fun drawEraser(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        sweepProgress: Float,
        scaleFactor: Float = 1.0f
    ) {
        val oscY = sin(sweepProgress * 22.0).toFloat() * 26f
        canvas.save()
        canvas.translate(centerX, centerY + oscY)
        canvas.scale(scaleFactor, scaleFactor)
        canvas.rotate(-14f)

        // Drop shadow
        canvas.drawRoundRect(-46f + 6f, -24f + 8f, 46f + 6f, 24f + 8f, 10f, 10f, shadowPaint)
        // Dark felt pad base
        canvas.drawRoundRect(-46f, -24f, 46f, 24f, 10f, 10f, stylusBodyPaint)
        // Warm wood/slate top grip block
        markerBodyPaint.color = 0xFFE2E8F0.toInt()
        canvas.drawRoundRect(-42f, -20f, 42f, 10f, 8f, 8f, markerBodyPaint)
        canvas.drawRoundRect(-46f, -24f, 46f, 24f, 10f, 10f, markerOutlinePaint)
        markerBodyPaint.color = 0xFFF8FAFC.toInt()

        canvas.restore()
    }

    private fun makeOpaque(color: Int): Int = Color.rgb(Color.red(color), Color.green(color), Color.blue(color))
}
