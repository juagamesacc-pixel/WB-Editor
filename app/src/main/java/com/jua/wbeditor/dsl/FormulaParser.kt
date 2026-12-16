package com.jua.wbeditor.dsl

sealed interface FormulaNode {
    data class Row(val children: List<FormulaNode>) : FormulaNode
    data class Fraction(val numerator: FormulaNode, val denominator: FormulaNode) : FormulaNode
    data class Script(val base: FormulaNode, val sub: FormulaNode? = null, val sup: FormulaNode? = null) : FormulaNode
    data class Token(val text: String, val isOperator: Boolean = false) : FormulaNode
}

/**
 * Pure-Kotlin recursive-descent parser for compact LaTeX-lite math/chemistry expressions:
 * \frac{a}{b}, x_{sub}, x^{sup}, \sigma^*_{2p_z}, (10 - 6) = 2.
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
                s.startsWith("\\frac", idx[0]) -> {
                    idx[0] += 5
                    skipSpaces(s, idx)
                    val num = parseBracedOrSingle(s, idx)
                    skipSpaces(s, idx)
                    val den = parseBracedOrSingle(s, idx)
                    FormulaNode.Fraction(num, den)
                }
                ch == '{' -> {
                    idx[0]++
                    parseSequence(s, idx, stopAtBrace = true)
                }
                ch in charArrayOf('+', '-', '=', '×', '÷', '±', '≈', '≠', '≤', '≥', '→', '←', '↔') -> {
                    idx[0]++
                    FormulaNode.Token(" $ch ", isOperator = true)
                }
                ch in charArrayOf('(', ')', '[', ']') -> {
                    idx[0]++
                    FormulaNode.Token(ch.toString())
                }
                else -> {
                    val start = idx[0]
                    while (idx[0] < s.length) {
                        val c = s[idx[0]]
                        if (c.isWhitespace() || c == '{' || c == '}' || c == '_' || c == '^' ||
                            c == '\\' || c in charArrayOf('+', '-', '=', '(', ')', '[', ']')
                        ) break
                        idx[0]++
                    }
                    if (idx[0] == start) idx[0]++
                    FormulaNode.Token(s.substring(start, idx[0]))
                }
            }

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

    private fun skipSpaces(s: String, idx: IntArray) {
        while (idx[0] < s.length && s[idx[0]].isWhitespace()) idx[0]++
    }
}
