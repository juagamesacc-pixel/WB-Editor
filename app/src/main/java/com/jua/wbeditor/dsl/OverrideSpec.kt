package com.jua.wbeditor.dsl

import java.util.Locale

data class NumericConstraint(
    val min: Float? = null,
    val max: Float? = null,
    val fixed: Float? = null
) {
    val isEmpty: Boolean get() = min == null && max == null && fixed == null

    fun apply(value: Float): Float {
        if (fixed != null) return fixed
        val lo = min
        val hi = max
        return when {
            lo != null && hi != null -> value.coerceIn(minOf(lo, hi), maxOf(lo, hi))
            lo != null -> value.coerceAtLeast(lo)
            hi != null -> value.coerceAtMost(hi)
            else -> value
        }
    }

    fun merge(other: NumericConstraint?): NumericConstraint? {
        if (other == null || other.isEmpty) return this
        if (other.fixed != null) return NumericConstraint(fixed = other.fixed)
        val mergedMin = when {
            other.min != null && other.max != null -> minOf(other.min, other.max)
            other.min != null -> other.min
            else -> min
        }
        val mergedMax = when {
            other.min != null && other.max != null -> maxOf(other.min, other.max)
            other.max != null -> other.max
            else -> max
        }
        return if (mergedMin != null && mergedMax != null && mergedMin > mergedMax) {
            if (other.min != null && other.max == null) {
                NumericConstraint(min = mergedMin, max = mergedMin)
            } else if (other.max != null && other.min == null) {
                NumericConstraint(min = mergedMax, max = mergedMax)
            } else {
                NumericConstraint(min = mergedMax, max = mergedMin)
            }
        } else {
            NumericConstraint(min = mergedMin, max = mergedMax)
        }
    }

    fun formatValue(unitSuffix: String = ""): String {
        fun fmt(v: Float): String =
            if (v % 1f == 0f) v.toInt().toString() else String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

        return when {
            fixed != null -> "${fmt(fixed)}$unitSuffix"
            min != null && max != null -> "${fmt(min)}..${fmt(max)}$unitSuffix"
            min != null -> "${fmt(min)}$unitSuffix.."
            max != null -> "..${fmt(max)}$unitSuffix"
            else -> ""
        }
    }
}

data class OverrideAst(
    val line: Int,
    val lineSpan: SourceSpan,
    val props: Map<String, String>
)

data class OverrideSpec(
    val themeName: String? = null,
    val bgColorArgb: Int? = null,
    val colorArgb: Int? = null,
    val accentArgb: Int? = null,
    val fontName: String? = null,
    val hand: CursorStyle? = null,
    val iconScale: NumericConstraint? = null,
    val iconSize: NumericConstraint? = null,
    val fontSize: NumericConstraint? = null,
    val counterSize: NumericConstraint? = null,
    val universalSize: NumericConstraint? = null,
    val strokeWidth: NumericConstraint? = null,
    val chartScale: NumericConstraint? = null,
    val chartSize: NumericConstraint? = null,
    val textStyle: TextAnimStyle? = null,
    val easing: EasingType? = null,
    val sfx: SfxKind? = null,
    val fillMode: SvgFillMode? = null,
    val speed: NumericConstraint? = null,
    val durationSec: NumericConstraint? = null,
    val movement: NumericConstraint? = null,
    val zoom: NumericConstraint? = null,
    val sfxVolume: NumericConstraint? = null,
    val writeVolume: NumericConstraint? = null,
    val transitionVolume: NumericConstraint? = null,
    val cameraVolume: NumericConstraint? = null,
    val eraseVolume: NumericConstraint? = null
) {
    val isEmpty: Boolean
        get() = themeName == null && bgColorArgb == null && colorArgb == null && accentArgb == null &&
            fontName == null && hand == null && iconScale == null && iconSize == null &&
            fontSize == null && counterSize == null && universalSize == null && strokeWidth == null &&
            chartScale == null && chartSize == null && textStyle == null && easing == null &&
            sfx == null && fillMode == null && speed == null && durationSec == null &&
            movement == null && zoom == null && sfxVolume == null && writeVolume == null &&
            transitionVolume == null && cameraVolume == null && eraseVolume == null

    fun merge(other: OverrideSpec?): OverrideSpec {
        if (other == null || other.isEmpty) return this
        return OverrideSpec(
            themeName = other.themeName ?: themeName,
            bgColorArgb = other.bgColorArgb ?: bgColorArgb,
            colorArgb = other.colorArgb ?: colorArgb,
            accentArgb = other.accentArgb ?: accentArgb,
            fontName = other.fontName ?: fontName,
            hand = other.hand ?: hand,
            iconScale = iconScale?.merge(other.iconScale) ?: other.iconScale,
            iconSize = iconSize?.merge(other.iconSize) ?: other.iconSize,
            fontSize = fontSize?.merge(other.fontSize) ?: other.fontSize,
            counterSize = counterSize?.merge(other.counterSize) ?: other.counterSize,
            universalSize = universalSize?.merge(other.universalSize) ?: other.universalSize,
            strokeWidth = strokeWidth?.merge(other.strokeWidth) ?: other.strokeWidth,
            chartScale = chartScale?.merge(other.chartScale) ?: other.chartScale,
            chartSize = chartSize?.merge(other.chartSize) ?: other.chartSize,
            textStyle = other.textStyle ?: textStyle,
            easing = other.easing ?: easing,
            sfx = other.sfx ?: sfx,
            fillMode = other.fillMode ?: fillMode,
            speed = speed?.merge(other.speed) ?: other.speed,
            durationSec = durationSec?.merge(other.durationSec) ?: other.durationSec,
            movement = movement?.merge(other.movement) ?: other.movement,
            zoom = zoom?.merge(other.zoom) ?: other.zoom,
            sfxVolume = sfxVolume?.merge(other.sfxVolume) ?: other.sfxVolume,
            writeVolume = writeVolume?.merge(other.writeVolume) ?: other.writeVolume,
            transitionVolume = transitionVolume?.merge(other.transitionVolume) ?: other.transitionVolume,
            cameraVolume = cameraVolume?.merge(other.cameraVolume) ?: other.cameraVolume,
            eraseVolume = eraseVolume?.merge(other.eraseVolume) ?: other.eraseVolume
        )
    }

    fun summaryBadges(): List<String> = buildList {
        themeName?.let { add("theme:$it") }
        bgColorArgb?.let { add("bg:#${Integer.toHexString(it and 0xFFFFFF).uppercase(Locale.US).padStart(6, '0')}") }
        colorArgb?.let { add("color:#${Integer.toHexString(it and 0xFFFFFF).uppercase(Locale.US).padStart(6, '0')}") }
        accentArgb?.let { add("accent:#${Integer.toHexString(it and 0xFFFFFF).uppercase(Locale.US).padStart(6, '0')}") }
        fontName?.let { add("font:$it") }
        hand?.let { add("hand:${it.dslName}") }
        iconScale?.let { add("icon_scale:${it.formatValue()}") }
        iconSize?.let { add("icon_size:${it.formatValue()}") }
        fontSize?.let { add("font_size:${it.formatValue()}") }
        counterSize?.let { add("counter_size:${it.formatValue()}") }
        universalSize?.let { add("size:${it.formatValue()}") }
        strokeWidth?.let { add("stroke:${it.formatValue()}") }
        chartScale?.let { add("chart_scale:${it.formatValue()}") }
        chartSize?.let { add("chart_size:${it.formatValue()}") }
        textStyle?.let { add("anim:${it.dslName}") }
        easing?.let { add("ease:${it.dslName}") }
        sfx?.let { add("sfx:${it.dslName}") }
        fillMode?.let { add("outline:${it.dslName}") }
        speed?.let { add("speed:${it.formatValue("x")}") }
        durationSec?.let { add("duration:${it.formatValue("s")}") }
        movement?.let { add("move:${it.formatValue()}") }
        zoom?.let { add("zoom:${it.formatValue()}") }
        sfxVolume?.let { add("sfx_volume:${it.formatValue()}") }
        writeVolume?.let { add("write_volume:${it.formatValue()}") }
        transitionVolume?.let { add("transition_volume:${it.formatValue()}") }
        cameraVolume?.let { add("camera_volume:${it.formatValue()}") }
        eraseVolume?.let { add("erase_volume:${it.formatValue()}") }
    }
}

data class OverrideParseResult(
    val spec: OverrideSpec,
    val diagnostics: List<Diagnostic>,
    val summaryBadges: List<String>
)

object OverrideScriptHelper {
    const val DEFAULT_SETTINGS_SCRIPT: String =
        "# Default min..max & override rules applied to all scripts\n" +
            "override icon_scale:0.5..2.0 font_size:24..96 speed:0.4..2.5 move:0.5..1.5 zoom:0.7..2.2"

    private val supportedKeys = setOf(
        "theme", "bg", "color", "accent", "font", "hand",
        "icon_scale", "icon_scale_min", "icon_scale_max",
        "icon_size", "icon_size_min", "icon_size_max",
        "font_size", "font_size_min", "font_size_max", "text_size", "text_size_min", "text_size_max",
        "counter_size", "counter_size_min", "counter_size_max",
        "size", "size_min", "size_max",
        "stroke", "stroke_min", "stroke_max",
        "chart_scale", "chart_scale_min", "chart_scale_max",
        "chart_size", "chart_size_min", "chart_size_max",
        "anim", "text_style", "style", "ease", "sfx", "outline",
        "speed", "speed_min", "speed_max",
        "duration", "duration_min", "duration_max", "dur", "dur_min", "dur_max",
        "in", "in_min", "in_max",
        "move", "move_min", "move_max", "movement", "movement_min", "movement_max", "motion", "motion_min", "motion_max",
        "zoom", "zoom_min", "zoom_max",
        "sfx_volume", "sfx_gain", "volume", "gain",
        "write_volume", "scribble_volume", "write_gain", "scribble_gain",
        "transition_volume", "transition_gain",
        "camera_volume", "camera_gain",
        "erase_volume", "erase_gain"
    )

    fun isSupportedOverrideKey(rawKey: String): Boolean = rawKey.lowercase(Locale.US) in supportedKeys

    fun fromAstList(overrides: List<OverrideAst>, diagnostics: MutableList<Diagnostic>? = null): OverrideSpec {
        var acc = OverrideSpec()
        for (ast in overrides) {
            acc = acc.merge(fromProps(ast.props, ast.line, diagnostics))
        }
        return acc
    }

    fun fromProps(
        props: Map<String, String>,
        line: Int = 1,
        diagnostics: MutableList<Diagnostic>? = null
    ): OverrideSpec {
        var themeName: String? = null
        var bgColorArgb: Int? = null
        var colorArgb: Int? = null
        var accentArgb: Int? = null
        var fontName: String? = null
        var hand: CursorStyle? = null
        var iconScale: NumericConstraint? = null
        var iconSize: NumericConstraint? = null
        var fontSize: NumericConstraint? = null
        var counterSize: NumericConstraint? = null
        var universalSize: NumericConstraint? = null
        var strokeWidth: NumericConstraint? = null
        var chartScale: NumericConstraint? = null
        var chartSize: NumericConstraint? = null
        var textStyle: TextAnimStyle? = null
        var easing: EasingType? = null
        var sfx: SfxKind? = null
        var fillMode: SvgFillMode? = null
        var speed: NumericConstraint? = null
        var durationSec: NumericConstraint? = null
        var movement: NumericConstraint? = null
        var zoom: NumericConstraint? = null
        var sfxVolume: NumericConstraint? = null
        var writeVolume: NumericConstraint? = null
        var transitionVolume: NumericConstraint? = null
        var cameraVolume: NumericConstraint? = null
        var eraseVolume: NumericConstraint? = null

        fun mergeNum(cur: NumericConstraint?, next: NumericConstraint?): NumericConstraint? =
            if (cur == null) next else cur.merge(next)

        for ((rawKey, rawVal) in props) {
            val key = rawKey.lowercase(Locale.US)
            val value = rawVal.trim()
            when (key) {
                "theme" -> themeName = value
                "bg" -> bgColorArgb = parseColorOrNull(value)
                "color" -> colorArgb = parseColorOrNull(value)
                "accent" -> accentArgb = parseColorOrNull(value)
                "font" -> fontName = value
                "hand" -> hand = CursorStyle.fromDsl(value)
                "anim", "text_style", "style" -> textStyle = TextAnimStyle.fromDsl(value)
                "ease" -> easing = EasingType.fromDsl(value)
                "sfx" -> sfx = SfxKind.fromDsl(value)
                "outline" -> fillMode = SvgFillMode.fromDsl(value)

                "icon_scale" -> iconScale = mergeNum(iconScale, parseNumericConstraint(value))
                "icon_scale_min" -> parseNumberValue(value)?.let { iconScale = mergeNum(iconScale, NumericConstraint(min = it)) }
                "icon_scale_max" -> parseNumberValue(value)?.let { iconScale = mergeNum(iconScale, NumericConstraint(max = it)) }

                "icon_size" -> iconSize = mergeNum(iconSize, parseNumericConstraint(value))
                "icon_size_min" -> parseNumberValue(value)?.let { iconSize = mergeNum(iconSize, NumericConstraint(min = it)) }
                "icon_size_max" -> parseNumberValue(value)?.let { iconSize = mergeNum(iconSize, NumericConstraint(max = it)) }

                "font_size", "text_size" -> fontSize = mergeNum(fontSize, parseNumericConstraint(value))
                "font_size_min", "text_size_min" -> parseNumberValue(value)?.let { fontSize = mergeNum(fontSize, NumericConstraint(min = it)) }
                "font_size_max", "text_size_max" -> parseNumberValue(value)?.let { fontSize = mergeNum(fontSize, NumericConstraint(max = it)) }

                "counter_size" -> counterSize = mergeNum(counterSize, parseNumericConstraint(value))
                "counter_size_min" -> parseNumberValue(value)?.let { counterSize = mergeNum(counterSize, NumericConstraint(min = it)) }
                "counter_size_max" -> parseNumberValue(value)?.let { counterSize = mergeNum(counterSize, NumericConstraint(max = it)) }

                "size" -> universalSize = mergeNum(universalSize, parseNumericConstraint(value))
                "size_min" -> parseNumberValue(value)?.let { universalSize = mergeNum(universalSize, NumericConstraint(min = it)) }
                "size_max" -> parseNumberValue(value)?.let { universalSize = mergeNum(universalSize, NumericConstraint(max = it)) }

                "stroke" -> strokeWidth = mergeNum(strokeWidth, parseNumericConstraint(value))
                "stroke_min" -> parseNumberValue(value)?.let { strokeWidth = mergeNum(strokeWidth, NumericConstraint(min = it)) }
                "stroke_max" -> parseNumberValue(value)?.let { strokeWidth = mergeNum(strokeWidth, NumericConstraint(max = it)) }

                "chart_scale" -> chartScale = mergeNum(chartScale, parseNumericConstraint(value))
                "chart_scale_min" -> parseNumberValue(value)?.let { chartScale = mergeNum(chartScale, NumericConstraint(min = it)) }
                "chart_scale_max" -> parseNumberValue(value)?.let { chartScale = mergeNum(chartScale, NumericConstraint(max = it)) }

                "chart_size" -> chartSize = mergeNum(chartSize, parseNumericConstraint(value))
                "chart_size_min" -> parseNumberValue(value)?.let { chartSize = mergeNum(chartSize, NumericConstraint(min = it)) }
                "chart_size_max" -> parseNumberValue(value)?.let { chartSize = mergeNum(chartSize, NumericConstraint(max = it)) }

                "speed" -> speed = mergeNum(speed, parseNumericConstraint(value))
                "speed_min" -> parseNumberValue(value)?.let { speed = mergeNum(speed, NumericConstraint(min = it)) }
                "speed_max" -> parseNumberValue(value)?.let { speed = mergeNum(speed, NumericConstraint(max = it)) }

                "duration", "dur", "in" -> durationSec = mergeNum(durationSec, parseDurationConstraintSec(value))
                "duration_min", "dur_min", "in_min" -> parseDurationValueSec(value)?.let { durationSec = mergeNum(durationSec, NumericConstraint(min = it)) }
                "duration_max", "dur_max", "in_max" -> parseDurationValueSec(value)?.let { durationSec = mergeNum(durationSec, NumericConstraint(max = it)) }

                "move", "movement", "motion" -> movement = mergeNum(movement, parseNumericConstraint(value))
                "move_min", "movement_min", "motion_min" -> parseNumberValue(value)?.let { movement = mergeNum(movement, NumericConstraint(min = it)) }
                "move_max", "movement_max", "motion_max" -> parseNumberValue(value)?.let { movement = mergeNum(movement, NumericConstraint(max = it)) }

                "zoom" -> zoom = mergeNum(zoom, parseNumericConstraint(value))
                "zoom_min" -> parseNumberValue(value)?.let { zoom = mergeNum(zoom, NumericConstraint(min = it)) }
                "zoom_max" -> parseNumberValue(value)?.let { zoom = mergeNum(zoom, NumericConstraint(max = it)) }

                "sfx_volume", "sfx_gain", "volume", "gain" -> sfxVolume = mergeNum(sfxVolume, parseVolumeConstraint(value))
                "write_volume", "scribble_volume", "write_gain", "scribble_gain" -> writeVolume = mergeNum(writeVolume, parseVolumeConstraint(value))
                "transition_volume", "transition_gain" -> transitionVolume = mergeNum(transitionVolume, parseVolumeConstraint(value))
                "camera_volume", "camera_gain" -> cameraVolume = mergeNum(cameraVolume, parseVolumeConstraint(value))
                "erase_volume", "erase_gain" -> eraseVolume = mergeNum(eraseVolume, parseVolumeConstraint(value))

                else -> {
                    diagnostics?.add(
                        Diagnostic(
                            line = line,
                            colStart = 1,
                            colEnd = 12,
                            message = "Unknown override key '$rawKey'",
                            hint = "Try: theme, bg, color, accent, font, hand, icon_scale, icon_size, font_size, size, speed, duration, in, move, zoom, anim, ease, sfx",
                            severity = DiagnosticSeverity.WARNING
                        )
                    )
                }
            }
        }

        return OverrideSpec(
            themeName = themeName,
            bgColorArgb = bgColorArgb,
            colorArgb = colorArgb,
            accentArgb = accentArgb,
            fontName = fontName,
            hand = hand,
            iconScale = iconScale,
            iconSize = iconSize,
            fontSize = fontSize,
            counterSize = counterSize,
            universalSize = universalSize,
            strokeWidth = strokeWidth,
            chartScale = chartScale,
            chartSize = chartSize,
            textStyle = textStyle,
            easing = easing,
            sfx = sfx,
            fillMode = fillMode,
            speed = speed,
            durationSec = durationSec,
            movement = movement,
            zoom = zoom,
            sfxVolume = sfxVolume,
            writeVolume = writeVolume,
            transitionVolume = transitionVolume,
            cameraVolume = cameraVolume,
            eraseVolume = eraseVolume
        )
    }

    private fun findRangeSeparator(cleaned: String): Pair<Int, Int>? {
        val dotsIdx = cleaned.indexOf("..")
        if (dotsIdx >= 0) return dotsIdx to 2
        for (i in 1 until cleaned.length) {
            if (cleaned[i] == '-') {
                val prev = cleaned[i - 1]
                if (prev.isDigit() || prev in charArrayOf('s', 'S', 'x', 'X', '%')) {
                    return i to 1
                }
            }
        }
        return null
    }

    fun parseNumericConstraint(raw: String): NumericConstraint? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return null
        val sep = findRangeSeparator(cleaned)
        if (sep != null) {
            val (sepIdx, sepLen) = sep
            val leftRaw = cleaned.substring(0, sepIdx).trim()
            val rightRaw = cleaned.substring(sepIdx + sepLen).trim()
            val lo = if (leftRaw.isNotEmpty()) parseNumberValue(leftRaw) else null
            val hi = if (rightRaw.isNotEmpty()) parseNumberValue(rightRaw) else null
            if (lo == null && hi == null) return null
            return if (lo != null && hi != null) {
                NumericConstraint(min = minOf(lo, hi), max = maxOf(lo, hi))
            } else {
                NumericConstraint(min = lo, max = hi)
            }
        }
        val fixed = parseNumberValue(cleaned) ?: return null
        return NumericConstraint(fixed = fixed)
    }

    fun parseDurationConstraintSec(raw: String): NumericConstraint? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return null
        val sep = findRangeSeparator(cleaned)
        if (sep != null) {
            val (sepIdx, sepLen) = sep
            val leftRaw = cleaned.substring(0, sepIdx).trim()
            val rightRaw = cleaned.substring(sepIdx + sepLen).trim()
            val lo = if (leftRaw.isNotEmpty()) parseDurationValueSec(leftRaw) else null
            val hi = if (rightRaw.isNotEmpty()) parseDurationValueSec(rightRaw) else null
            if (lo == null && hi == null) return null
            return if (lo != null && hi != null) {
                NumericConstraint(min = minOf(lo, hi), max = maxOf(lo, hi))
            } else {
                NumericConstraint(min = lo, max = hi)
            }
        }
        val fixed = parseDurationValueSec(cleaned) ?: return null
        return NumericConstraint(fixed = fixed)
    }

    fun parseVolumeConstraint(raw: String): NumericConstraint? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return null
        val sep = findRangeSeparator(cleaned)
        if (sep != null) {
            val (sepIdx, sepLen) = sep
            val leftRaw = cleaned.substring(0, sepIdx).trim()
            val rightRaw = cleaned.substring(sepIdx + sepLen).trim()
            val lo = if (leftRaw.isNotEmpty()) parseVolumeGain(leftRaw) else null
            val hi = if (rightRaw.isNotEmpty()) parseVolumeGain(rightRaw) else null
            if (lo == null && hi == null) return null
            return if (lo != null && hi != null) {
                NumericConstraint(min = minOf(lo, hi), max = maxOf(lo, hi))
            } else {
                NumericConstraint(min = lo, max = hi)
            }
        }
        val fixed = parseVolumeGain(cleaned) ?: return null
        return NumericConstraint(fixed = fixed)
    }

    fun parseNumberValue(raw: String): Float? {
        val s = raw.trim()
            .removeSuffix("x").removeSuffix("X")
            .removeSuffix("px").removeSuffix("PX")
            .removeSuffix("%")
        return s.toFloatOrNull()
    }

    fun parseDurationValueSec(raw: String): Float? {
        val s = raw.trim()
        val ns = DslLexer.parseDurationNs(s)
        if (ns != null) return ns / 1_000_000_000f
        return s.removeSuffix("s").removeSuffix("S").toFloatOrNull()
    }

    fun parseColorOrNull(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val hex = raw.trim().removePrefix("#")
        return try {
            when (hex.length) {
                3 -> {
                    val r = hex[0].digitToInt(16) * 17
                    val g = hex[1].digitToInt(16) * 17
                    val b = hex[2].digitToInt(16) * 17
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                6 -> (0xFF000000L or hex.toLong(16)).toInt()
                8 -> hex.toLong(16).toInt()
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun parseOverrideOnly(settingsScript: String): OverrideParseResult {
        if (settingsScript.isBlank()) {
            return OverrideParseResult(OverrideSpec(), emptyList(), emptyList())
        }
        val (tokens, lexDiag) = DslLexer.tokenize(settingsScript)
        val (ast, parseDiag) = DslParser(tokens, lexDiag).parse()
        val diags = parseDiag.toMutableList()
        if (ast.scenes.isNotEmpty()) {
            diags.add(
                Diagnostic(
                    line = ast.scenes.first().line,
                    colStart = 1,
                    colEnd = 10,
                    message = "Default override editor ignores @scene blocks; use 'override key:val ...'",
                    severity = DiagnosticSeverity.WARNING
                )
            )
        }
        val spec = fromAstList(ast.overrides, diags)
        return OverrideParseResult(
            spec = spec,
            diagnostics = diags,
            summaryBadges = spec.summaryBadges()
        )
    }

    fun extractExecutableOverrideLines(settingsScript: String): List<String> =
        settingsScript.replace("\r\n", "\n")
            .split('\n')
            .map { it.trim() }
            .filter { line ->
                line.isNotEmpty() &&
                    !line.startsWith("#") &&
                    (line.startsWith("override", ignoreCase = true) ||
                        line.startsWith("@override", ignoreCase = true))
            }

    fun appendDefaultOverrideIfMissing(script: String, settingsScript: String = DEFAULT_SETTINGS_SCRIPT): String {
        val (tokens, lexDiag) = DslLexer.tokenize(script)
        val (ast, _) = DslParser(tokens, lexDiag).parse()
        if (ast.overrides.isNotEmpty()) return script
        val overrideLines = extractExecutableOverrideLines(settingsScript)
        if (overrideLines.isEmpty()) return script
        val trimmed = script.trimEnd()
        return if (trimmed.isEmpty()) {
            overrideLines.joinToString("\n")
        } else {
            trimmed + "\n\n" + overrideLines.joinToString("\n") + "\n"
        }
    }
}
