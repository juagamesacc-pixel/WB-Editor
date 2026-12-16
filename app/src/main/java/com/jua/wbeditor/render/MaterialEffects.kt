package com.jua.wbeditor.render

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.jua.wbeditor.dsl.BoardPattern
import com.jua.wbeditor.dsl.SceneIR
import com.jua.wbeditor.dsl.ShadowStyle
import kotlin.math.sin
import kotlin.random.Random

/**
 * Deterministic, HW/SW-consistent tactile material and surface effects.
 * Avoids Paint.setShadowLayer() and API 31+ RenderEffect so Compose Canvas preview
 * and software ARGB_8888 export frames match down to minSdk = 24.
 */
object MaterialEffects {

    private var lightGrainShader: BitmapShader? = null
    private var darkGrainShader: BitmapShader? = null
    private val blurFilterCache = HashMap<Int, BlurMaskFilter>()

    private fun getGrainShader(isDark: Boolean): BitmapShader {
        val existing = if (isDark) darkGrainShader else lightGrainShader
        if (existing != null) return existing

        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size)
        val rng = Random(if (isDark) 0x5EED_DA4CL else 0x5EED_9A9EL)
        for (i in pixels.indices) {
            val v = rng.nextInt(100)
            pixels[i] = when {
                v < 18 -> if (isDark) 0x18FFFFFF else 0x168A795D
                v < 32 -> if (isDark) 0x10000000 else 0x12D6CCB8
                else -> 0x00000000
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        val shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        if (isDark) darkGrainShader = shader else lightGrainShader = shader
        return shader
    }

    private fun getBlurFilter(radiusPx: Float): BlurMaskFilter {
        val key = (radiusPx * 10f).toInt().coerceAtLeast(1)
        return blurFilterCache.getOrPut(key) {
            BlurMaskFilter(key / 10f, BlurMaskFilter.Blur.NORMAL)
        }
    }

    fun drawBoardSurface(
        canvas: Canvas,
        scene: SceneIR,
        logW: Float,
        logH: Float,
        fillPaint: Paint,
        strokePaint: Paint
    ) {
        fillPaint.reset()
        fillPaint.isAntiAlias = true
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = scene.bgColorArgb
        fillPaint.alpha = 255
        canvas.drawRect(0f, 0f, logW, logH, fillPaint)

        val isDark = Color.luminance(scene.bgColorArgb) < 0.35f

        if (scene.grain > 0.01f) {
            fillPaint.shader = getGrainShader(isDark)
            fillPaint.alpha = (scene.grain.coerceIn(0f, 1f) * 210f).toInt().coerceIn(0, 255)
            canvas.drawRect(0f, 0f, logW, logH, fillPaint)
            fillPaint.shader = null
            fillPaint.alpha = 255
        }

        when (scene.pattern) {
            BoardPattern.DOTS_SUBTLE -> {
                fillPaint.color = if (isDark) 0x14FFFFFF else 0x0E0F172A
                val step = 80f
                var y = step
                while (y < logH) {
                    var x = step
                    while (x < logW) {
                        canvas.drawCircle(x, y, 1.6f, fillPaint)
                        x += step
                    }
                    y += step
                }
            }
            BoardPattern.DOTS_DENSE -> {
                fillPaint.color = if (isDark) 0x24CBD5E1 else 0x26475569
                val step = 44f
                var y = step * 0.6f
                while (y < logH) {
                    var x = step * 0.6f
                    while (x < logW) {
                        canvas.drawCircle(x, y, 1.8f, fillPaint)
                        x += step
                    }
                    y += step
                }
            }
            BoardPattern.GRID -> {
                strokePaint.reset()
                strokePaint.isAntiAlias = true
                strokePaint.style = Paint.Style.STROKE
                strokePaint.strokeWidth = 1.2f
                strokePaint.color = if (isDark) 0x18FFFFFF else 0x140F172A
                val step = 48f
                var x = step
                while (x < logW) {
                    canvas.drawLine(x, 0f, x, logH, strokePaint)
                    x += step
                }
                var y = step
                while (y < logH) {
                    canvas.drawLine(0f, y, logW, y, strokePaint)
                    y += step
                }
            }
            BoardPattern.NONE -> Unit
        }

        if (scene.vignette > 0.01f) {
            val edgeAlpha = (scene.vignette.coerceIn(0f, 1f) * 64f).toInt().coerceIn(0, 96)
            val edgeColor = Color.argb(edgeAlpha, 0, 0, 0)
            val radius = maxOf(logW, logH) * 0.78f
            fillPaint.shader = RadialGradient(
                logW * 0.5f,
                logH * 0.5f,
                radius,
                intArrayOf(0x00000000, 0x00000000, edgeColor),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, logW, logH, fillPaint)
            fillPaint.shader = null
        }
    }

    fun drawShadowForRect(
        canvas: Canvas,
        rect: RectF,
        cornerRadius: Float,
        shadow: ShadowStyle,
        baseColorArgb: Int,
        paint: Paint
    ) {
        if (shadow == ShadowStyle.NONE) return
        val (offsetY, blur, alpha) = when (shadow) {
            ShadowStyle.SOFT -> Triple(6f, 12f, 38)
            ShadowStyle.CARD -> Triple(10f, 18f, 52)
            ShadowStyle.STACKED -> Triple(14f, 20f, 58)
            ShadowStyle.NONE -> return
        }
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(alpha, 15, 23, 42)
        paint.maskFilter = getBlurFilter(blur)
        val shadowRect = RectF(rect.left + 2f, rect.top + offsetY, rect.right + 2f, rect.bottom + offsetY)
        canvas.drawRoundRect(shadowRect, cornerRadius, cornerRadius, paint)
        paint.maskFilter = null

        if (shadow == ShadowStyle.STACKED) {
            val darkLayer = darkenColor(baseColorArgb, 0.72f)
            val midLayer = darkenColor(baseColorArgb, 0.86f)
            paint.color = darkLayer
            val r2 = RectF(rect.left, rect.top + 10f, rect.right, rect.bottom + 10f)
            canvas.drawRoundRect(r2, cornerRadius, cornerRadius, paint)
            paint.color = midLayer
            val r1 = RectF(rect.left, rect.top + 5f, rect.right, rect.bottom + 5f)
            canvas.drawRoundRect(r1, cornerRadius, cornerRadius, paint)
        }
    }

    fun drawShadowForOval(
        canvas: Canvas,
        rect: RectF,
        shadow: ShadowStyle,
        baseColorArgb: Int,
        paint: Paint
    ) {
        if (shadow == ShadowStyle.NONE) return
        val (offsetY, blur, alpha) = when (shadow) {
            ShadowStyle.SOFT -> Triple(6f, 12f, 38)
            ShadowStyle.CARD -> Triple(10f, 18f, 52)
            ShadowStyle.STACKED -> Triple(14f, 20f, 58)
            ShadowStyle.NONE -> return
        }
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(alpha, 15, 23, 42)
        paint.maskFilter = getBlurFilter(blur)
        val shadowRect = RectF(rect.left + 2f, rect.top + offsetY, rect.right + 2f, rect.bottom + offsetY)
        canvas.drawOval(shadowRect, paint)
        paint.maskFilter = null

        if (shadow == ShadowStyle.STACKED) {
            paint.color = darkenColor(baseColorArgb, 0.72f)
            canvas.drawOval(RectF(rect.left, rect.top + 10f, rect.right, rect.bottom + 10f), paint)
            paint.color = darkenColor(baseColorArgb, 0.86f)
            canvas.drawOval(RectF(rect.left, rect.top + 5f, rect.right, rect.bottom + 5f), paint)
        }
    }

    fun applyPaperTextureOverlay(
        canvas: Canvas,
        rect: RectF,
        cornerRadius: Float,
        isOval: Boolean,
        paint: Paint
    ) {
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.shader = getGrainShader(isDark = false)
        paint.alpha = 72
        if (isOval) {
            canvas.drawOval(rect, paint)
        } else {
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, paint)
        }
        paint.shader = null
        paint.alpha = 255
    }

    fun organicHighlightPath(rect: RectF, seed: Long, progress: Float = 1f): Path {
        val path = Path()
        val p = progress.coerceIn(0f, 1f)
        val w = rect.width() * p
        if (w <= 2f || rect.height() <= 2f) return path

        val left = rect.left
        val right = rect.left + w
        val top = rect.top
        val bottom = rect.bottom
        val phase = ((seed and 0xFFFFL).toFloat() / 65535f) * 6.283f
        val steps = 8
        val amp = (rect.height() * 0.06f).coerceIn(1.2f, 4.5f)

        path.moveTo(left, top + sin(phase) * amp)
        for (i in 1..steps) {
            val t = i.toFloat() / steps
            val x = left + w * t
            val yOff = sin(phase + t * 5.2f) * amp
            path.lineTo(x, top + yOff)
        }
        val endTilt = sin(phase + 1.7f) * 3f
        path.lineTo(right + endTilt, bottom + sin(phase + 3.1f) * amp)
        for (i in steps downTo 0) {
            val t = i.toFloat() / steps
            val x = left + w * t
            val yOff = sin(phase + 2.4f + t * 5.7f) * amp
            path.lineTo(x, bottom + yOff)
        }
        path.close()
        return path
    }

    fun drawWatercolorWash(
        canvas: Canvas,
        rect: RectF,
        colorArgb: Int,
        seed: Long,
        paint: Paint,
        progress: Float = 1f
    ) {
        val baseAlpha = Color.alpha(colorArgb).takeIf { it in 20..220 } ?: 135
        val r = Color.red(colorArgb)
        val g = Color.green(colorArgb)
        val b = Color.blue(colorArgb)

        paint.reset()
        paint.isAntiAlias = true

        // Pass 1: soft outer wash
        paint.style = Paint.Style.FILL
        paint.color = Color.argb((baseAlpha * 0.65f).toInt().coerceIn(20, 180), r, g, b)
        canvas.drawPath(organicHighlightPath(rect, seed, progress), paint)

        // Pass 2: slightly inset pigment body
        val inset = RectF(rect.left + 2f, rect.top + 2f, rect.right - 2f, rect.bottom - 2f)
        if (inset.width() > 4f && inset.height() > 4f) {
            paint.color = Color.argb((baseAlpha * 0.85f).toInt().coerceIn(25, 210), r, g, b)
            canvas.drawPath(organicHighlightPath(inset, seed + 17L, progress), paint)
        }

        // Pass 3: subtle watercolor edge pooling rim
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.0f
        paint.color = Color.argb((baseAlpha * 0.45f).toInt().coerceIn(15, 110), (r * 0.82f).toInt(), (g * 0.82f).toInt(), (b * 0.82f).toInt())
        canvas.drawPath(organicHighlightPath(rect, seed, progress), paint)
    }

    fun darkenColor(argb: Int, factor: Float): Int {
        val a = Color.alpha(argb)
        val r = (Color.red(argb) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(argb) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(argb) * factor).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }
}
