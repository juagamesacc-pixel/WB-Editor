package com.jua.wbeditor.dsl

enum class TokenKind {
    AT_DIRECTIVE,   // @canvas, @fps, @scene, etc.
    AT_TIME,        // @1.5s
    PLUS_TIME,      // +0.3s
    ARROW,          // ->
    ID_TAG,         // #id:hero
    PIPE,           // |
    COLON,          // :
    COMMA,          // ,
    LPAREN,         // (
    RPAREN,         // )
    LBRACKET,       // [
    RBRACKET,       // ]
    DOT,            // .
    STRING,         // "..."
    COLOR,          // #FAFAFA
    DURATION,       // 1.4s, 500ms
    PERCENT,        // 50%
    NUMBER,         // 123, -4.5
    SIZE_DIM,       // 1920x1080 or 2x2
    IDENT,          // draw, icon, rocket, etc.
    NEWLINE,
    INDENT,
    DEDENT,
    EOF
}

data class Token(
    val kind: TokenKind,
    val lexeme: String,
    val line: Int,
    val colStart: Int,
    val colEnd: Int,
    val startOffset: Int,
    val endOffset: Int
)

object DslLexer {
    private val headerDirectives = setOf(
        "@version", "@canvas", "@fps", "@theme", "@font", "@hand", "@scene"
    )

    fun tokenize(source: String): Pair<List<Token>, List<Diagnostic>> {
        val tokens = mutableListOf<Token>()
        val diagnostics = mutableListOf<Diagnostic>()
        val indentStack = ArrayDeque<Int>().apply { addLast(0) }

        var offset = 0
        var lineNum = 1
        val length = source.length

        while (offset < length) {
            val lineStartOffset = offset
            var lineEndOffset = source.indexOf('\n', offset)
            if (lineEndOffset < 0) lineEndOffset = length

            // Strip optional \r
            val rawEnd = if (lineEndOffset > offset && source[lineEndOffset - 1] == '\r') {
                lineEndOffset - 1
            } else {
                lineEndOffset
            }

            // Count leading indentation
            var indent = 0
            var pos = offset
            while (pos < rawEnd) {
                when (source[pos]) {
                    ' ' -> { indent++; pos++ }
                    '\t' -> { indent += 2; pos++ }
                    else -> break
                }
            }

            // Skip blank lines or full-line comments (never skip #id: tags)
            val isFullLineComment = pos < rawEnd && source[pos] == '#' &&
                !source.startsWith("#id:", pos) && !isHexColorAhead(source, pos, rawEnd)
            if (pos >= rawEnd || isFullLineComment) {
                offset = if (lineEndOffset < length) lineEndOffset + 1 else length
                lineNum++
                continue
            }

            // Emit INDENT / DEDENT if top-level or indented
            val currentIndent = indentStack.last()
            if (indent > currentIndent) {
                indentStack.addLast(indent)
                tokens.add(Token(TokenKind.INDENT, "", lineNum, 1, indent + 1, pos, pos))
            } else {
                while (indent < indentStack.last() && indentStack.size > 1) {
                    indentStack.removeLast()
                    tokens.add(Token(TokenKind.DEDENT, "", lineNum, 1, indent + 1, pos, pos))
                }
            }

            // Scan tokens on this line
            while (pos < rawEnd) {
                val ch = source[pos]
                if (ch == ' ' || ch == '\t') {
                    pos++
                    continue
                }

                // Inline comment (unless it's #id: or hex color #RRGGBB)
                if (ch == '#') {
                    val remaining = source.substring(pos, rawEnd)
                    if (remaining.startsWith("#id:")) {
                        val start = pos
                        val colStart = pos - lineStartOffset + 1
                        pos += 4
                        while (pos < rawEnd && isIdentChar(source[pos])) pos++
                        val lex = source.substring(start, pos)
                        tokens.add(Token(TokenKind.ID_TAG, lex, lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                        continue
                    } else if (isHexColorAhead(source, pos, rawEnd)) {
                        val start = pos
                        val colStart = pos - lineStartOffset + 1
                        pos++
                        while (pos < rawEnd && isHexDigit(source[pos])) pos++
                        val lex = source.substring(start, pos)
                        tokens.add(Token(TokenKind.COLOR, lex, lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                        continue
                    } else if (tokens.lastOrNull()?.kind == TokenKind.COLON) {
                        val start = pos
                        val colStart = pos - lineStartOffset + 1
                        pos++
                        while (pos < rawEnd && isIdentChar(source[pos])) pos++
                        val lex = source.substring(start, pos)
                        tokens.add(Token(TokenKind.COLOR, lex, lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                        continue
                    } else if (pos + 1 < rawEnd && (source[pos + 1].isLetter() || source[pos + 1] == '_') &&
                        tokens.lastOrNull()?.let { prev ->
                            prev.kind == TokenKind.IDENT && prev.lexeme.lowercase() in setOf("animate", "to", "connect", "erase")
                        } == true
                    ) {
                        pos++ // skip '#'
                        val start = pos
                        val colStart = pos - lineStartOffset + 1
                        while (pos < rawEnd && isIdentChar(source[pos])) pos++
                        val lex = source.substring(start, pos)
                        tokens.add(Token(TokenKind.IDENT, lex, lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                        continue
                    } else {
                        // Comment to end of line
                        break
                    }
                }

                val colStart = pos - lineStartOffset + 1
                val start = pos

                when {
                    ch == '|' -> {
                        pos++
                        tokens.add(Token(TokenKind.PIPE, "|", lineNum, colStart, colStart + 1, start, pos))
                    }
                    ch == ':' -> {
                        pos++
                        tokens.add(Token(TokenKind.COLON, ":", lineNum, colStart, colStart + 1, start, pos))
                    }
                    ch == ',' -> {
                        pos++
                        tokens.add(Token(TokenKind.COMMA, ",", lineNum, colStart, colStart + 1, start, pos))
                    }
                    ch == '(' -> {
                        pos++
                        tokens.add(Token(TokenKind.LPAREN, "(", lineNum, colStart, colStart + 1, start, pos))
                    }
                    ch == ')' -> {
                        pos++
                        tokens.add(Token(TokenKind.RPAREN, ")", lineNum, colStart, colStart + 1, start, pos))
                    }
                    ch == '[' -> {
                        pos++
                        tokens.add(Token(TokenKind.LBRACKET, "[", lineNum, colStart, colStart + 1, start, pos))
                    }
                    ch == ']' -> {
                        pos++
                        tokens.add(Token(TokenKind.RBRACKET, "]", lineNum, colStart, colStart + 1, start, pos))
                    }
                    ch == '.' -> {
                        pos++
                        tokens.add(Token(TokenKind.DOT, ".", lineNum, colStart, colStart + 1, start, pos))
                    }
                    ch == '-' && pos + 1 < rawEnd && source[pos + 1] == '>' -> {
                        pos += 2
                        tokens.add(Token(TokenKind.ARROW, "->", lineNum, colStart, colStart + 2, start, pos))
                    }
                    ch == '"' -> {
                        pos++ // opening quote
                        val sb = StringBuilder()
                        var closed = false
                        while (pos < rawEnd) {
                            val c = source[pos]
                            if (c == '\\' && pos + 1 < rawEnd) {
                                val next = source[pos + 1]
                                when (next) {
                                    'n' -> sb.append('\n')
                                    't' -> sb.append('\t')
                                    '"' -> sb.append('"')
                                    '\\' -> sb.append('\\')
                                    else -> sb.append(next)
                                }
                                pos += 2
                            } else if (c == '"') {
                                pos++
                                closed = true
                                break
                            } else {
                                sb.append(c)
                                pos++
                            }
                        }
                        if (!closed) {
                            diagnostics.add(
                                Diagnostic(
                                    line = lineNum,
                                    colStart = colStart,
                                    colEnd = pos - lineStartOffset + 1,
                                    message = "Unterminated string literal",
                                    hint = "Add a closing '\"' at the end of the text"
                                )
                            )
                        }
                        tokens.add(Token(TokenKind.STRING, sb.toString(), lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                    }
                    ch == '@' -> {
                        pos++
                        if (pos < rawEnd && source[pos].isDigit()) {
                            while (pos < rawEnd && (source[pos].isDigit() || source[pos] == '.')) pos++
                            if (pos < rawEnd && (source[pos] == 'm' || source[pos] == 's')) {
                                if (source[pos] == 'm' && pos + 1 < rawEnd && source[pos + 1] == 's') {
                                    pos += 2
                                } else if (source[pos] == 's') {
                                    pos++
                                }
                            }
                            val lex = source.substring(start, pos)
                            tokens.add(Token(TokenKind.AT_TIME, lex, lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                        } else {
                            while (pos < rawEnd && isIdentChar(source[pos])) pos++
                            val lex = source.substring(start, pos)
                            tokens.add(Token(TokenKind.AT_DIRECTIVE, lex, lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                        }
                    }
                    ch == '+' -> {
                        pos++
                        while (pos < rawEnd && (source[pos].isDigit() || source[pos] == '.' || source[pos] == 'm' || source[pos] == 's')) {
                            pos++
                        }
                        val lex = source.substring(start, pos)
                        tokens.add(Token(TokenKind.PLUS_TIME, lex, lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                    }
                    ch.isDigit() || (ch == '-' && pos + 1 < rawEnd && source[pos + 1].isDigit()) -> {
                        if (ch == '-') pos++
                        while (pos < rawEnd && source[pos].isDigit()) pos++
                        if (pos < rawEnd && source[pos] == '.' && pos + 1 < rawEnd && source[pos + 1].isDigit()) {
                            pos++
                            while (pos < rawEnd && source[pos].isDigit()) pos++
                        }
                        // Check suffix: ms, s, %, x<digits>
                        when {
                            pos + 1 < rawEnd && source[pos] == 'm' && source[pos + 1] == 's' -> {
                                pos += 2
                                val lex = source.substring(start, pos)
                                tokens.add(Token(TokenKind.DURATION, lex, lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                            }
                            pos < rawEnd && source[pos] == 's' && (
                                pos + 1 >= rawEnd ||
                                    !isIdentChar(source[pos + 1]) ||
                                    (source[pos + 1] == '-' && pos + 2 < rawEnd && source[pos + 2].isDigit())
                                ) -> {
                                pos++
                                val lex = source.substring(start, pos)
                                tokens.add(Token(TokenKind.DURATION, lex, lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                            }
                            pos < rawEnd && source[pos] == '%' -> {
                                pos++
                                val lex = source.substring(start, pos)
                                tokens.add(Token(TokenKind.PERCENT, lex, lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                            }
                            pos + 1 < rawEnd && (source[pos] == 'x' || source[pos] == 'X') && source[pos + 1].isDigit() -> {
                                pos++
                                while (pos < rawEnd && source[pos].isDigit()) pos++
                                val lex = source.substring(start, pos)
                                tokens.add(Token(TokenKind.SIZE_DIM, lex, lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                            }
                            else -> {
                                val lex = source.substring(start, pos)
                                tokens.add(Token(TokenKind.NUMBER, lex, lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                            }
                        }
                    }
                    isIdentStart(ch) -> {
                        while (pos < rawEnd && isIdentChar(source[pos])) pos++
                        val lex = source.substring(start, pos)
                        tokens.add(Token(TokenKind.IDENT, lex, lineNum, colStart, pos - lineStartOffset + 1, start, pos))
                    }
                    else -> {
                        pos++
                        diagnostics.add(
                            Diagnostic(
                                line = lineNum,
                                colStart = colStart,
                                colEnd = colStart + 1,
                                message = "Unexpected character '$ch'",
                                severity = DiagnosticSeverity.WARNING
                            )
                        )
                    }
                }
            }

            tokens.add(Token(TokenKind.NEWLINE, "\n", lineNum, rawEnd - lineStartOffset + 1, rawEnd - lineStartOffset + 1, rawEnd, rawEnd))
            offset = if (lineEndOffset < length) lineEndOffset + 1 else length
            lineNum++
        }

        while (indentStack.size > 1) {
            indentStack.removeLast()
            tokens.add(Token(TokenKind.DEDENT, "", lineNum, 1, 1, length, length))
        }
        tokens.add(Token(TokenKind.EOF, "", lineNum, 1, 1, length, length))
        return tokens to diagnostics
    }

    private fun isIdentStart(c: Char): Boolean = c.isLetter() || c == '_'
    private fun isIdentChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '-'
    private fun isHexDigit(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    private fun isHexColorAhead(source: String, pos: Int, rawEnd: Int): Boolean {
        var i = pos + 1
        var count = 0
        while (i < rawEnd && isHexDigit(source[i])) {
            count++
            i++
        }
        val ended = i >= rawEnd || !isIdentChar(source[i])
        return ended && (count == 3 || count == 4 || count == 6 || count == 8)
    }

    /** Exact decimal duration parsing to integer nanoseconds (eliminates float drift). */
    fun parseDurationNs(raw: String): Long? {
        val s = raw.trim().removePrefix("@").removePrefix("+")
        val isMs = s.endsWith("ms", ignoreCase = true)
        val numStr = when {
            isMs -> s.dropLast(2)
            s.endsWith("s", ignoreCase = true) -> s.dropLast(1)
            else -> return null
        }
        if (numStr.isEmpty()) return null
        val dotIdx = numStr.indexOf('.')
        return try {
            val wholePart = if (dotIdx >= 0) numStr.substring(0, dotIdx).ifEmpty { "0" } else numStr
            val fracPart = if (dotIdx >= 0) numStr.substring(dotIdx + 1) else ""
            val whole = wholePart.toLong()
            val scaleUnit = if (isMs) 1_000_000L else 1_000_000_000L
            val paddedFrac = (fracPart + "000000000").substring(0, 9)
            val fracMultiplier = if (isMs) 1_000L else 1L
            val fracNs = if (isMs) {
                paddedFrac.substring(0, 6).toLong() * fracMultiplier
            } else {
                paddedFrac.toLong()
            }
            (whole * scaleUnit) + fracNs
        } catch (_: NumberFormatException) {
            null
        }
    }
}
