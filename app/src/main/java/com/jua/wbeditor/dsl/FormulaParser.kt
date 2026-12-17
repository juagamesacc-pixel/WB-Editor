package com.jua.wbeditor.dsl

sealed interface FormulaNode {
    data class Row(val children: List<FormulaNode>) : FormulaNode
    data class Fraction(val numerator: FormulaNode, val denominator: FormulaNode) : FormulaNode
    data class Sqrt(val radicand: FormulaNode, val index: FormulaNode? = null) : FormulaNode
    data class BigOp(val symbol: String, val sub: FormulaNode? = null, val sup: FormulaNode? = null) : FormulaNode
    data class Accent(val kind: String, val body: FormulaNode) : FormulaNode
    data class Matrix(val rows: List<List<FormulaNode>>, val bracket: String = "[") : FormulaNode
    data class Boxed(val body: FormulaNode) : FormulaNode
    data class Colored(val colorArgb: Int, val body: FormulaNode) : FormulaNode
    data class Script(val base: FormulaNode, val sub: FormulaNode? = null, val sup: FormulaNode? = null) : FormulaNode
    data class Token(val text: String, val isOperator: Boolean = false) : FormulaNode
    data class Text(val text: String, val bold: Boolean = false) : FormulaNode
}

/**
 * Pure-Kotlin recursive-descent parser for compact LaTeX-lite math/chemistry/physics expressions:
 * \frac{a}{b}, \sqrt[n]{x}, \sum_{i=1}^n, \int_a^b, \lim_{x\to 0}, \vec{v}, \hat{x},
 * \matrix{a,b;c,d}, \binom{n}{k}, \boxed{...}, \color{#HEX}{...}, x_{sub}, x^{sup}, Greek & operators.
 */
object FormulaParser {

    fun parse(raw: String): FormulaNode {
        val input = RichTextParser.replaceSymbols(raw.trim())
        if (input.isEmpty()) return FormulaNode.Token("")
        val cursor = IntArray(1) { 0 }
        return parseSequence(input, cursor, stopAtBrace = false)
    }

    private fun parseSequence(s: String, idx: IntArray, stopAtBrace: Boolean): FormulaNode {
        val nodes = mutableListOf<FormulaNode>()
        while (idx[0] < s.length) {
            val ch = s[idx[0]]
            if (stopAtBrace && ch == '}') {
                idx[0]++
                break
            }
            if (ch.isWhitespace()) {
                idx[0]++
                if (nodes.isNotEmpty() && nodes.last() !is FormulaNode.Token) {
                    nodes.add(FormulaNode.Token(" "))
                }
                continue
            }
            var atom: FormulaNode = when {
                s.startsWith("\\text", idx[0]) || s.startsWith("\\mathrm", idx[0]) || s.startsWith("\\mathbf", idx[0]) -> {
                    val (cmdLen, isBold) = when {
                        s.startsWith("\\mathbf", idx[0]) -> 7 to true
                        s.startsWith("\\mathrm", idx[0]) -> 7 to false
                        else -> 5 to false
                    }
                    idx[0] += cmdLen
                    val content = extractBracedRaw(s, idx)
                    FormulaNode.Text(content, bold = isBold)
                }
                s.startsWith("\\frac", idx[0]) -> {
                    idx[0] += 5
                    skipSpaces(s, idx)
                    val num = parseBracedOrSingle(s, idx)
                    skipSpaces(s, idx)
                    val den = parseBracedOrSingle(s, idx)
                    FormulaNode.Fraction(num, den)
                }
                s.startsWith("\\sqrt", idx[0]) -> {
                    idx[0] += 5
                    skipSpaces(s, idx)
                    val indexNode = if (idx[0] < s.length && s[idx[0]] == '[') {
                        idx[0]++
                        val close = s.indexOf(']', idx[0])
                        if (close > idx[0]) {
                            val subStr = s.substring(idx[0], close)
                            idx[0] = close + 1
                            parse(subStr)
                        } else null
                    } else null
                    skipSpaces(s, idx)
                    val rad = parseBracedOrSingle(s, idx)
                    FormulaNode.Sqrt(rad, indexNode)
                }
                s.startsWith("\\binom", idx[0]) -> {
                    idx[0] += 6
                    skipSpaces(s, idx)
                    val n = parseBracedOrSingle(s, idx)
                    skipSpaces(s, idx)
                    val k = parseBracedOrSingle(s, idx)
                    FormulaNode.Matrix(listOf(listOf(n), listOf(k)), bracket = "(")
                }
                s.startsWith("\\matrix", idx[0]) || s.startsWith("\\pmatrix", idx[0]) || s.startsWith("\\bmatrix", idx[0]) -> {
                    val (cmdLen, bracket) = when {
                        s.startsWith("\\pmatrix", idx[0]) -> 8 to "("
                        s.startsWith("\\bmatrix", idx[0]) -> 8 to "["
                        else -> 7 to "["
                    }
                    idx[0] += cmdLen
                    skipSpaces(s, idx)
                    val rawBlock = extractBracedRaw(s, idx)
                    val rows = rawBlock.split(';')
                        .map { rowStr ->
                            rowStr.split(',').map { cell -> parse(cell.trim()) }
                        }
                        .filter { it.isNotEmpty() }
                    FormulaNode.Matrix(rows.ifEmpty { listOf(listOf(FormulaNode.Token(""))) }, bracket = bracket)
                }
                s.startsWith("\\boxed", idx[0]) -> {
                    idx[0] += 6
                    skipSpaces(s, idx)
                    FormulaNode.Boxed(parseBracedOrSingle(s, idx))
                }
                s.startsWith("\\color", idx[0]) -> {
                    idx[0] += 6
                    skipSpaces(s, idx)
                    val hex = extractBracedRaw(s, idx)
                    skipSpaces(s, idx)
                    val body = parseBracedOrSingle(s, idx)
                    val argb = RichTextParser.parseHexColor(hex) ?: 0xFFE03131.toInt()
                    FormulaNode.Colored(argb, body)
                }
                s.startsWith("\\overline", idx[0]) -> {
                    idx[0] += 9
                    skipSpaces(s, idx)
                    FormulaNode.Accent("bar", parseBracedOrSingle(s, idx))
                }
                s.startsWith("\\vec", idx[0]) -> {
                    idx[0] += 4
                    skipSpaces(s, idx)
                    FormulaNode.Accent("vec", parseBracedOrSingle(s, idx))
                }
                s.startsWith("\\hat", idx[0]) -> {
                    idx[0] += 4
                    skipSpaces(s, idx)
                    FormulaNode.Accent("hat", parseBracedOrSingle(s, idx))
                }
                s.startsWith("\\bar", idx[0]) -> {
                    idx[0] += 4
                    skipSpaces(s, idx)
                    FormulaNode.Accent("bar", parseBracedOrSingle(s, idx))
                }
                s.startsWith("\\dot", idx[0]) -> {
                    idx[0] += 4
                    skipSpaces(s, idx)
                    FormulaNode.Accent("dot", parseBracedOrSingle(s, idx))
                }
                s.startsWith("\\sum", idx[0]) || ch == '∑' -> {
                    idx[0] += if (ch == '∑') 1 else 4
                    parseBigOpScripts("∑", s, idx)
                }
                s.startsWith("\\prod", idx[0]) || ch == '∏' -> {
                    idx[0] += if (ch == '∏') 1 else 5
                    parseBigOpScripts("∏", s, idx)
                }
                s.startsWith("\\int", idx[0]) || ch == '∫' -> {
                    idx[0] += if (ch == '∫') 1 else 4
                    parseBigOpScripts("∫", s, idx)
                }
                s.startsWith("\\lim", idx[0]) -> {
                    idx[0] += 4
                    parseBigOpScripts("lim", s, idx)
                }
                ch == '{' -> {
                    idx[0]++
                    parseSequence(s, idx, stopAtBrace = true)
                }
                ch in charArrayOf('+', '-', '=', '<', '>', '×', '÷', '±', '≈', '≠', '≤', '≥', '→', '←', '↔', '⇒', '⇔', '∈', '∉', '⊂', '∪', '∩', '∝', '≡', '∼') -> {
                    idx[0]++
                    FormulaNode.Token(" $ch ", isOperator = true)
                }
                ch in charArrayOf('(', ')', '[', ']', ',', ':', '|') -> {
                    idx[0]++
                    FormulaNode.Token(ch.toString())
                }
                else -> {
                    val start = idx[0]
                    while (idx[0] < s.length) {
                        val c = s[idx[0]]
                        if (c.isWhitespace() || c == '{' || c == '}' || c == '_' || c == '^' ||
                            c == '\\' || c in charArrayOf('+', '-', '=', '<', '>', '(', ')', '[', ']', ',', ':', '|')
                        ) break
                        idx[0]++
                    }
                    if (idx[0] == start) idx[0]++
                    FormulaNode.Token(s.substring(start, idx[0]))
                }
            }

            if (atom !is FormulaNode.BigOp) {
                var sub: FormulaNode? = null
                var sup: FormulaNode? = null
                while (idx[0] < s.length && (s[idx[0]] == '_' || s[idx[0]] == '^')) {
                    val isSub = s[idx[0]] == '_'
                    idx[0]++
                    val scriptNode = parseBracedOrSingle(s, idx)
                    if (isSub) sub = scriptNode else sup = scriptNode
                }
                if (sub != null || sup != null) {
                    atom = FormulaNode.Script(atom, sub = sub, sup = sup)
                }
            }
            nodes.add(atom)
        }
        return when (nodes.size) {
            0 -> FormulaNode.Token("")
            1 -> nodes[0]
            else -> FormulaNode.Row(nodes)
        }
    }

    private fun parseBracedOrSingle(s: String, idx: IntArray): FormulaNode {
        skipSpaces(s, idx)
        if (idx[0] >= s.length) return FormulaNode.Token("")
        return if (s[idx[0]] == '{') {
            idx[0]++
            parseSequence(s, idx, stopAtBrace = true)
        } else {
            val ch = s[idx[0]++]
            FormulaNode.Token(ch.toString())
        }
    }

    private fun parseBigOpScripts(symbol: String, s: String, idx: IntArray): FormulaNode.BigOp {
        var sub: FormulaNode? = null
        var sup: FormulaNode? = null
        while (idx[0] < s.length) {
            skipSpaces(s, idx)
            if (idx[0] >= s.length) break
            val ch = s[idx[0]]
            if (ch == '_' || ch == '^') {
                val isSub = ch == '_'
                idx[0]++
                val scriptNode = parseBracedOrSingle(s, idx)
                if (isSub) sub = scriptNode else sup = scriptNode
            } else {
                break
            }
        }
        return FormulaNode.BigOp(symbol, sub = sub, sup = sup)
    }

    private fun extractBracedRaw(s: String, idx: IntArray): String {
        skipSpaces(s, idx)
        if (idx[0] >= s.length) return ""
        if (s[idx[0]] != '{') return s[idx[0]++].toString()
        idx[0]++
        val start = idx[0]
        var depth = 1
        while (idx[0] < s.length && depth > 0) {
            when (s[idx[0]]) {
                '{' -> depth++
                '}' -> depth--
            }
            if (depth > 0) idx[0]++
        }
        val content = s.substring(start, idx[0])
        if (idx[0] < s.length && s[idx[0]] == '}') idx[0]++
        return content
    }

    private fun skipSpaces(s: String, idx: IntArray) {
        while (idx[0] < s.length && s[idx[0]].isWhitespace()) idx[0]++
    }
}
