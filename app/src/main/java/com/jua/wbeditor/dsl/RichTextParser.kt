package com.jua.wbeditor.dsl

enum class RichSpanKind {
    NORMAL,
    BOLD,
    ITALIC,
    CODE,
    SUBSCRIPT,
    SUPERSCRIPT,
    COLOR
}

data class RichTextRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val subscript: Boolean = false,
    val superscript: Boolean = false,
    val colorArgb: Int? = null,
    val strike: Boolean = false,
    val underline: Boolean = false,
    val highlightArgb: Int? = null
)

data class ParsedRichText(
    val plainText: String,
    val runs: List<RichTextRun>,
    val hasMarkup: Boolean
)

/**
 * Pure-Kotlin lightweight inline rich-text parser for explainer typography:
 * **bold**, *italic*, `code`, _{sub}, ^{sup}, [#RRGGBB|colored], and \sigma/\pi/... symbols.
 */
object RichTextParser {

    private val symbolMap = linkedMapOf(
        // Longer names first to prevent prefix collisions
        "\\leftrightarrow" to "↔",
        "\\varepsilon" to "ε",
        "\\rightarrow" to "→",
        "\\leftarrow" to "←",
        "\\checkmark" to "✓",
        "\\therefore" to "∴",
        "\\emptyset" to "∅",
        "\\parallel" to "∥",
        "\\because" to "∵",
        "\\implies" to "⇒",
        "\\partial" to "∂",
        "\\upsilon" to "υ",
        "\\varphi" to "φ",
        "\\propto" to "∝",
        "\\approx" to "≈",
        "\\degree" to "°",
        "\\forall" to "∀",
        "\\exists" to "∃",
        "\\sum" to "∑",
        "\\prod" to "∏",
        "\\int" to "∫",
        "\\subset" to "⊂",
        "\\lambda" to "λ",
        "\\Lambda" to "Λ",
        "\\epsilon" to "ϵ",
        "\\cdots" to "⋯",
        "\\vdots" to "⋮",
        "\\nabla" to "∇",
        "\\notin" to "∉",
        "\\equiv" to "≡",
        "\\times" to "×",
        "\\alpha" to "α",
        "\\gamma" to "γ",
        "\\Gamma" to "Γ",
        "\\delta" to "δ",
        "\\Delta" to "Δ",
        "\\theta" to "θ",
        "\\Theta" to "Θ",
        "\\kappa" to "κ",
        "\\sigma" to "σ",
        "\\Sigma" to "Σ",
        "\\omega" to "ω",
        "\\Omega" to "Ω",
        "\\infty" to "∞",
        "\\angle" to "∠",
        "\\beta" to "β",
        "\\zeta" to "ζ",
        "\\iota" to "ι",
        "\\hbar" to "ℏ",
        "\\cdot" to "·",
        "\\dots" to "…",
        "\\perp" to "⊥",
        "\\neq" to "≠",
        "\\leq" to "≤",
        "\\geq" to "≥",
        "\\iff" to "⇔",
        "\\sim" to "∼",
        "\\cup" to "∪",
        "\\cap" to "∩",
        "\\eta" to "η",
        "\\rho" to "ρ",
        "\\tau" to "τ",
        "\\phi" to "ϕ",
        "\\Phi" to "Φ",
        "\\chi" to "χ",
        "\\psi" to "ψ",
        "\\Psi" to "Ψ",
        "\\ell" to "ℓ",
        "\\div" to "÷",
        "\\pm" to "±",
        "\\pi" to "π",
        "\\Pi" to "Π",
        "\\mu" to "μ",
        "\\nu" to "ν",
        "\\xi" to "ξ",
        "\\Xi" to "Ξ",
        "\\in" to "∈",
        "\\to" to "→"
    )

    fun replaceSymbols(input: String): String {
        if (!input.contains('\\')) return input
        var out = input
        for ((k, v) in symbolMap) {
            if (out.contains(k)) {
                out = out.replace(k, v)
            }
        }
        return out
    }

    fun parse(raw: String): ParsedRichText {
        val text = replaceSymbols(raw)
        if (!text.contains('*') && !text.contains('`') && !text.contains("_{") &&
            !text.contains("^{") && !text.contains("[#") && !text.contains("[bg:#") &&
            !text.contains("~~") && !text.contains("__")
        ) {
            val changed = text != raw
            return ParsedRichText(text, listOf(RichTextRun(text)), hasMarkup = changed)
        }

        val runs = mutableListOf<RichTextRun>()
        val plain = StringBuilder()
        var i = 0
        val buf = StringBuilder()

        fun flushPlain() {
            if (buf.isNotEmpty()) {
                val s = buf.toString()
                runs.add(RichTextRun(s))
                plain.append(s)
                buf.clear()
            }
        }

        while (i < text.length) {
            if (text.startsWith("**", i)) {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    flushPlain()
                    val inner = text.substring(i + 2, end)
                    runs.add(RichTextRun(inner, bold = true))
                    plain.append(inner)
                    i = end + 2
                    continue
                }
            }
            if (text[i] == '*' && (i + 1 >= text.length || text[i + 1] != '*')) {
                val end = text.indexOf('*', i + 1)
                if (end > i + 1) {
                    flushPlain()
                    val inner = text.substring(i + 1, end)
                    runs.add(RichTextRun(inner, italic = true))
                    plain.append(inner)
                    i = end + 1
                    continue
                }
            }
            if (text[i] == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    flushPlain()
                    val inner = text.substring(i + 1, end)
                    runs.add(RichTextRun(inner, code = true))
                    plain.append(inner)
                    i = end + 1
                    continue
                }
            }
            if (text.startsWith("_{", i)) {
                val end = text.indexOf('}', i + 2)
                if (end > i + 2) {
                    flushPlain()
                    val inner = text.substring(i + 2, end)
                    runs.add(RichTextRun(inner, subscript = true))
                    plain.append(inner)
                    i = end + 1
                    continue
                }
            }
            if (text.startsWith("^{", i)) {
                val end = text.indexOf('}', i + 2)
                if (end > i + 2) {
                    flushPlain()
                    val inner = text.substring(i + 2, end)
                    runs.add(RichTextRun(inner, superscript = true))
                    plain.append(inner)
                    i = end + 1
                    continue
                }
            }
            if (text.startsWith("~~", i)) {
                val end = text.indexOf("~~", i + 2)
                if (end > i + 2) {
                    flushPlain()
                    val inner = text.substring(i + 2, end)
                    runs.add(RichTextRun(inner, strike = true))
                    plain.append(inner)
                    i = end + 2
                    continue
                }
            }
            if (text.startsWith("__", i)) {
                val end = text.indexOf("__", i + 2)
                if (end > i + 2) {
                    flushPlain()
                    val inner = text.substring(i + 2, end)
                    runs.add(RichTextRun(inner, underline = true))
                    plain.append(inner)
                    i = end + 2
                    continue
                }
            }
            if (text.startsWith("[bg:#", i)) {
                val bar = text.indexOf('|', i + 5)
                val end = if (bar > 0) text.indexOf(']', bar + 1) else -1
                if (bar > i + 5 && end > bar + 1) {
                    val hex = text.substring(i + 4, bar)
                    val parsedColor = parseHexColor(hex)
                    if (parsedColor != null) {
                        flushPlain()
                        val inner = text.substring(bar + 1, end)
                        runs.add(RichTextRun(inner, highlightArgb = parsedColor))
                        plain.append(inner)
                        i = end + 1
                        continue
                    }
                }
            }
            if (text.startsWith("[#", i)) {
                val bar = text.indexOf('|', i + 2)
                val end = if (bar > 0) text.indexOf(']', bar + 1) else -1
                if (bar > i + 2 && end > bar + 1) {
                    val hex = text.substring(i + 1, bar)
                    val parsedColor = parseHexColor(hex)
                    if (parsedColor != null) {
                        flushPlain()
                        val inner = text.substring(bar + 1, end)
                        runs.add(RichTextRun(inner, colorArgb = parsedColor))
                        plain.append(inner)
                        i = end + 1
                        continue
                    }
                }
            }
            buf.append(text[i])
            i++
        }
        flushPlain()

        return ParsedRichText(
            plainText = plain.toString(),
            runs = if (runs.isEmpty()) listOf(RichTextRun("")) else runs,
            hasMarkup = true
        )
    }

    fun parseHexColor(hex: String): Int? {
        val clean = hex.removePrefix("#").trim()
        return when (clean.length) {
            6 -> clean.toLongOrNull(16)?.let { (0xFF000000L or it).toInt() }
            8 -> clean.toLongOrNull(16)?.toInt()
            else -> null
        }
    }
}
