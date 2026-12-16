package com.jua.wbeditor.dsl

import kotlin.math.sqrt

/**
 * Shared pure-Kotlin layout metrics keeping [DslCompiler] bounds/collision resolution
 * and [com.jua.wbeditor.render.DeterministicFrameRenderer] pixel rendering 100% synchronized.
 */
object IconLayoutMetrics {
    const val CANONICAL_HALF = 500f

    fun scaleDampener(scale: Float): Float = if (scale > 1.25f) {
        (1.25f / scale) * sqrt((scale / 1.25f).toDouble()).toFloat()
    } else {
        1f
    }

    fun svgLabelTextSize(drawSize: Float): Float =
        (drawSize * 0.135f).coerceIn(24f, 72f)

    fun svgStrokePad(effectiveStroke: Float): Float =
        effectiveStroke * 0.68f

    /**
     * Dynamic padding between an SVG/icon's outermost visual bottom edge (artwork + stroke overhang)
     * and the topmost glyph bound of its own caption. Strictly scales monotonically with icon size.
     */
    fun svgCaptionGap(drawSize: Float, effectiveStroke: Float): Float =
        maxOf(drawSize * 0.15f + effectiveStroke * 0.45f, 14f)

    fun imageLabelTextSize(minDim: Float): Float =
        (minDim * 0.10f).coerceIn(22f, 56f)

    /**
     * Dynamic padding between a raster image frame border and the topmost glyph bound of its caption.
     */
    fun imageCaptionGap(minDim: Float): Float =
        maxOf(minDim * 0.12f, 14f)

    /**
     * Dynamic exclusion padding around an icon's visual bounds when resolving standalone text or
     * callout collisions, strictly scaling with the rendered icon size.
     */
    fun externalTextPadding(drawSize: Float, effectiveStroke: Float = 0f): Float =
        maxOf(drawSize * 0.15f + effectiveStroke * 0.50f, 18f)
}
