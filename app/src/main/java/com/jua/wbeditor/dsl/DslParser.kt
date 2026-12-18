package com.jua.wbeditor.dsl

class DslParser(
    private val tokens: List<Token>,
    initialDiagnostics: List<Diagnostic> = emptyList()
) {
    private var idx = 0
    private val diagnostics = initialDiagnostics.toMutableList()

    fun parse(): Pair<ScriptAst, List<Diagnostic>> {
        var version = 1
        var canvasW = 1920
        var canvasH = 1080
        var hasCanvasDirective = false
        var fps = 30
        var themeName = "whiteboard_modern"
        var defaultHand: CursorStyle? = null
        var fontName = "sans"
        var defaultSfx: SfxKind? = null
        val scenes = mutableListOf<SceneAst>()
        val overrides = mutableListOf<OverrideAst>()

        while (!isAtEnd()) {
            val tok = peek()
            when (tok.kind) {
                TokenKind.NEWLINE, TokenKind.INDENT, TokenKind.DEDENT -> advance()
                TokenKind.AT_DIRECTIVE -> {
                    when (tok.lexeme.lowercase()) {
                        "@version" -> {
                            advance()
                            val n = match(TokenKind.NUMBER)?.lexeme?.toIntOrNull()
                            if (n != null && n >= 1) version = n
                            else addError(tok, "Expected integer version after @version", "Example: @version 1")
                            skipToNewline()
                        }
                        "@canvas" -> {
                            advance()
                            if (hasCanvasDirective) {
                                addWarning(tok, "Duplicate @canvas overrides earlier canvas dimensions")
                            }
                            val dim = match(TokenKind.SIZE_DIM)?.lexeme
                            val parts = dim?.lowercase()?.split("x")
                            if (parts != null && parts.size == 2) {
                                val w = parts[0].toIntOrNull()
                                val h = parts[1].toIntOrNull()
                                if (w != null && h != null && w in 256..7680 && h in 256..7680) {
                                    canvasW = w
                                    canvasH = h
                                    hasCanvasDirective = true
                                } else {
                                    addError(tok, "Invalid canvas dimensions '$dim'", "Use 1920x1080, 1080x1920, 1080x1080, or 1080x1350")
                                }
                            } else {
                                addError(tok, "Expected WxH after @canvas", "Example: @canvas 1920x1080")
                            }
                            skipToNewline()
                        }
                        "@fps" -> {
                            advance()
                            val f = match(TokenKind.NUMBER)?.lexeme?.toIntOrNull()
                            if (f != null && f in 15..60) fps = f
                            else addError(tok, "Expected 15..60 after @fps", "Example: @fps 30")
                            skipToNewline()
                        }
                        "@theme" -> {
                            advance()
                            val tTok = peek()
                            val t = consumeValueToken()
                            if (t != null) {
                                val norm = t.lowercase()
                                if (norm in setOf(
                                        "whiteboard_modern", "warm_paper", "dark_slate",
                                        "notebook_paper", "notebook_dark", "chalkboard",
                                        "blueprint", "kraft_paper", "midnight_oled",
                                        "pastel_kids", "bold_comic", "minimal_corporate",
                                        "cyber_neon", "sepia_vintage", "mint_studio",
                                        "clinical_lab", "nature_doc"
                                    )) {
                                    themeName = norm
                                } else {
                                    addError(tTok, "Unknown theme '$t'", "Supported: whiteboard_modern, warm_paper, dark_slate, notebook_paper, notebook_dark, chalkboard, blueprint, kraft_paper, midnight_oled, pastel_kids, bold_comic, minimal_corporate, cyber_neon, sepia_vintage, mint_studio, clinical_lab, nature_doc", code = "UNKNOWN_THEME")
                                }
                            } else {
                                addError(tok, "Expected theme name after @theme", "Example: @theme whiteboard_modern", code = "UNKNOWN_THEME")
                            }
                            skipToNewline()
                        }
                        "@hand" -> {
                            advance()
                            val hTok = peek()
                            val h = consumeValueToken()
                            if (h != null) {
                                val parsed = CursorStyle.fromDslOrNull(h)
                                if (parsed != null) {
                                    defaultHand = parsed
                                } else {
                                    addError(hTok, "Unknown hand style '$h'", "Supported: marker, stylus, pencil, pen, chalk, brush, finger, none", code = "UNKNOWN_HAND")
                                }
                            } else {
                                addError(tok, "Expected marker, stylus, pencil, pen, chalk, brush, finger, or none after @hand", code = "UNKNOWN_HAND")
                            }
                            skipToNewline()
                        }
                        "@font" -> {
                            advance()
                            val fTok = peek()
                            val f = consumeValueToken()
                            if (f != null) {
                                val norm = f.lowercase()
                                if (norm in setOf("sans", "serif", "mono", "hand", "condensed")) {
                                    fontName = norm
                                } else {
                                    addError(fTok, "Unknown font '$f'", "Supported: sans, serif, mono, hand, condensed", code = "UNKNOWN_FONT")
                                }
                            } else {
                                addError(tok, "Expected font name after @font", "Supported: sans, serif, mono, hand, condensed", code = "UNKNOWN_FONT")
                            }
                            skipToNewline()
                        }
                        "@sfx" -> {
                            advance()
                            val sTok = peek()
                            val s = consumeValueToken()
                            if (s != null) {
                                defaultSfx = SfxKind.fromDsl(s)
                            } else {
                                addError(sTok, "Expected SFX name after @sfx", "Example: @sfx none")
                            }
                            skipToNewline()
                        }
                        "@scene" -> scenes.add(parseScene(overrides))
                        "@override" -> overrides.add(parseOverrideDirective())
                        else -> {
                            addError(tok, "Unknown directive '${tok.lexeme}'", "Supported: @canvas, @fps, @theme, @hand, @font, @sfx, @scene, @override")
                            skipToNewline()
                        }
                    }
                }
                else -> {
                    if (tok.kind == TokenKind.IDENT && tok.lexeme.equals("override", ignoreCase = true)) {
                        overrides.add(parseOverrideDirective())
                    } else if (scenes.isEmpty()) {
                        // Recover cleanly: if user wrote commands without @scene, wrap into an implicit scene
                        val implicitStatements = mutableListOf<StatementAst>()
                        while (!isAtEnd() && peek().kind != TokenKind.AT_DIRECTIVE) {
                            val p = peek()
                            when {
                                p.kind == TokenKind.NEWLINE || p.kind == TokenKind.INDENT || p.kind == TokenKind.DEDENT -> advance()
                                p.kind == TokenKind.IDENT && p.lexeme.equals("override", ignoreCase = true) -> {
                                    overrides.add(parseOverrideDirective())
                                }
                                else -> parseStatement()?.let { implicitStatements.add(it) }
                            }
                        }
                        if (implicitStatements.isNotEmpty()) {
                            scenes.add(SceneAst(id = "scene_1", line = tok.line, props = emptyMap(), statements = implicitStatements))
                        }
                    } else {
                        // Append orphan command to last scene with a gentle warning
                        addWarning(tok, "Statement outside @scene indentation; attached to '${scenes.last().id}'")
                        val parsed = parseStatement()
                        if (parsed != null) {
                            val last = scenes.removeAt(scenes.lastIndex)
                            scenes.add(last.copy(statements = last.statements + parsed))
                        } else if (!isAtEnd()) {
                            advance()
                        }
                    }
                }
            }
        }

        return ScriptAst(
            version = version,
            canvasWidth = canvasW,
            canvasHeight = canvasH,
            fps = fps,
            themeName = themeName,
            defaultHand = defaultHand,
            fontName = fontName,
            scenes = scenes,
            overrides = overrides,
            defaultSfx = defaultSfx
        ) to diagnostics
    }

    private fun parseScene(overrides: MutableList<OverrideAst>): SceneAst {
        val directive = advance() // @scene
        val sceneId = if (peek().kind == TokenKind.IDENT || peek().kind == TokenKind.NUMBER) {
            advance().lexeme
        } else {
            addWarning(directive, "Missing scene name; defaulting to scene_${directive.line}")
            "scene_${directive.line}"
        }

        val props = mutableMapOf<String, String>()
        while (match(TokenKind.PIPE) != null) {
            val keyTok = peek()
            if (keyTok.kind == TokenKind.IDENT) {
                advance()
                if (match(TokenKind.COLON) != null) {
                    val v = consumeValueToken()
                    if (v != null) props[keyTok.lexeme.lowercase()] = v
                    else addError(keyTok, "Missing value for scene property '${keyTok.lexeme}'")
                } else {
                    addError(keyTok, "Expected ':' after '${keyTok.lexeme}'", "Example: | bg:#FAFAFA")
                }
            } else {
                break
            }
        }
        skipToNewline()

        val statements = mutableListOf<StatementAst>()
        if (match(TokenKind.INDENT) != null) {
            while (!isAtEnd() && peek().kind != TokenKind.DEDENT) {
                val p = peek()
                if (p.kind == TokenKind.NEWLINE) {
                    advance()
                    continue
                }
                if (p.kind == TokenKind.AT_DIRECTIVE && p.lexeme.equals("@override", ignoreCase = true)) {
                    overrides.add(parseOverrideDirective())
                    continue
                }
                if (p.kind == TokenKind.IDENT && p.lexeme.equals("override", ignoreCase = true)) {
                    overrides.add(parseOverrideDirective())
                    continue
                }
                if (p.kind == TokenKind.AT_DIRECTIVE) break
                parseStatement()?.let { statements.add(it) }
            }
            match(TokenKind.DEDENT)
        }
        return SceneAst(id = sceneId, line = directive.line, props = props, statements = statements)
    }

    private fun parseOverrideDirective(): OverrideAst {
        val cmdTok = advance() // override or @override
        val props = linkedMapOf<String, String>()

        fun appendTrailingUnit(sb: StringBuilder) {
            val suffixTok = peek()
            if (suffixTok.kind == TokenKind.IDENT &&
                (suffixTok.lexeme.equals("x", ignoreCase = true) || suffixTok.lexeme.equals("px", ignoreCase = true))
            ) {
                advance()
                sb.append(suffixTok.lexeme)
            }
        }

        fun consumeSingleAtom(): String? {
            val t = peek()
            return when (t.kind) {
                TokenKind.NUMBER, TokenKind.DURATION, TokenKind.PERCENT -> {
                    val sb = StringBuilder(advance().lexeme)
                    appendTrailingUnit(sb)
                    sb.toString()
                }
                else -> null
            }
        }

        while (!isLineEnd()) {
            val t = peek()
            if (t.kind == TokenKind.COMMA || t.kind == TokenKind.PIPE) {
                advance()
                continue
            }
            if (t.kind != TokenKind.IDENT) {
                advance()
                continue
            }
            val keyTok = advance()
            if (match(TokenKind.COLON) == null) {
                addWarning(keyTok, "Expected ':' after '${keyTok.lexeme}' in override", "Example: override icon_scale:0.6..1.8 speed:1.2x")
                continue
            }
            val next = peek()
            val valueStr: String? = when (next.kind) {
                TokenKind.NUMBER, TokenKind.DURATION, TokenKind.PERCENT, TokenKind.DOT -> {
                    val sb = StringBuilder()
                    val firstAtom = consumeSingleAtom()
                    if (firstAtom != null) sb.append(firstAtom)
                    val afterFirstOffset = previous().endOffset
                    val maybeHyphenRange = peek()
                    if (peek().kind == TokenKind.DOT) {
                        advance()
                        if (peek().kind == TokenKind.DOT) {
                            advance()
                        }
                        sb.append("..")
                        consumeSingleAtom()?.let { sb.append(it) }
                    } else if (firstAtom != null &&
                        maybeHyphenRange.startOffset == afterFirstOffset &&
                        (maybeHyphenRange.kind == TokenKind.NUMBER ||
                            maybeHyphenRange.kind == TokenKind.DURATION ||
                            maybeHyphenRange.kind == TokenKind.PERCENT) &&
                        maybeHyphenRange.lexeme.startsWith("-") &&
                        maybeHyphenRange.lexeme.length > 1
                    ) {
                        advance()
                        sb.append("..")
                        sb.append(maybeHyphenRange.lexeme.substring(1))
                        appendTrailingUnit(sb)
                    }
                    sb.toString().takeIf { it.isNotEmpty() }
                }
                TokenKind.SIZE_DIM -> {
                    advance().lexeme.substringBefore('x', missingDelimiterValue = "").ifEmpty { null }
                }
                else -> consumeValueToken()
            }
            if (valueStr != null) {
                props[keyTok.lexeme.lowercase()] = valueStr
            } else {
                addWarning(keyTok, "Missing value after '${keyTok.lexeme}:' in override")
            }
        }

        val endOffset = previous().endOffset
        skipToNewline()
        if (props.isEmpty()) {
            addWarning(cmdTok, "Empty override directive", "Example: override icon_scale:0.6..1.8 font_size:28..72 speed:0.5..2.0")
        }
        return OverrideAst(
            line = cmdTok.line,
            lineSpan = SourceSpan(cmdTok.line, cmdTok.startOffset, endOffset),
            props = props
        )
    }

    private fun parseStatement(): StatementAst? {
        while (peek().kind == TokenKind.NEWLINE) advance()
        if (isAtEnd() || peek().kind == TokenKind.DEDENT || peek().kind == TokenKind.AT_DIRECTIVE) return null

        val firstTok = peek()
        val timing = when (firstTok.kind) {
            TokenKind.ARROW -> {
                advance()
                TimingPrefix.Sequential
            }
            TokenKind.PLUS_TIME -> {
                val t = advance()
                val ns = DslLexer.parseDurationNs(t.lexeme)
                if (ns != null) TimingPrefix.ParallelOffset(ns)
                else {
                    addError(t, "Invalid parallel offset '${t.lexeme}'", "Use +0.3s or +300ms")
                    TimingPrefix.ParallelOffset(0L)
                }
            }
            TokenKind.AT_TIME -> {
                val t = advance()
                val ns = DslLexer.parseDurationNs(t.lexeme)
                if (ns != null) TimingPrefix.Absolute(ns)
                else {
                    addError(t, "Invalid timestamp '${t.lexeme}'", "Use @2.0s or @500ms")
                    TimingPrefix.Absolute(0L)
                }
            }
            else -> TimingPrefix.Sequential
        }

        val idTag = if (peek().kind == TokenKind.ID_TAG) {
            advance().lexeme.removePrefix("#id:")
        } else {
            null
        }

        val cmdTok = peek()
        if (cmdTok.kind != TokenKind.IDENT) {
            addError(cmdTok, "Expected command after timing/tag, found '${cmdTok.lexeme}'")
            skipToNewline()
            return null
        }

        val cmdName = advance().lexeme.lowercase()
        val command: CommandAst? = when (cmdName) {
            "draw" -> parseDraw(cmdTok)
            "chart" -> parseChart(cmdTok)
            "counter" -> parseCounter(cmdTok)
            "text" -> parseText(cmdTok)
            "callout" -> parseCallout(cmdTok)
            "connect" -> parseConnect(cmdTok)
            "wait" -> parseWait(cmdTok)
            "erase" -> parseErase(cmdTok)
            "camera" -> parseCamera(cmdTok)
            "transition" -> parseTransition(cmdTok)
            "sfx" -> parseSfx(cmdTok)
            "grid", "row", "col" -> parseLayoutBlock(cmdName, cmdTok)
            "card", "panel" -> parseCard(cmdTok)
            "shape" -> parseShapeCommand(cmdTok)
            "formula" -> parseFormula(cmdTok)
            "animate" -> parseAnimate(cmdTok)
            else -> {
                addError(
                    cmdTok,
                    "Unknown command '$cmdName'",
                    "Try: draw, chart, counter, text, callout, connect, wait, erase, camera, transition, sfx, row, col, grid"
                )
                skipToNewline()
                null
            }
        }

        val endOffset = previous().endOffset
        return command?.let {
            StatementAst(
                line = firstTok.line,
                lineSpan = SourceSpan(firstTok.line, firstTok.startOffset, endOffset),
                timing = timing,
                idTag = idTag,
                command = it
            )
        }
    }

    private fun parseDraw(cmdTok: Token): CommandAst.Draw? {
        val asset = parseAssetRef(cmdTok) ?: run {
            skipToNewline()
            return null
        }
        val label = if (peek().kind == TokenKind.STRING) advance().lexeme else null
        var position: PointExpr? = null
        var atSpan: SourceSpan? = null
        var durationNs = 1_200_000_000L
        val props = mutableMapOf<String, String>()

        while (!isLineEnd()) {
            val t = peek()
            when {
                t.kind == TokenKind.IDENT && t.lexeme.equals("at", ignoreCase = true) -> {
                    val atTok = advance()
                    val pt = parsePointOrSlot()
                    if (pt != null) {
                        position = pt
                        atSpan = SourceSpan(atTok.line, atTok.startOffset, pt.span?.endOffset ?: atTok.endOffset)
                    }
                }
                t.kind == TokenKind.IDENT && t.lexeme.equals("in", ignoreCase = true) -> {
                    advance()
                    durationNs = parseDurationOrDefault(durationNs)
                }
                else -> parsePropertyInto(props)
            }
        }
        skipToNewline()
        return CommandAst.Draw(asset, label, position, durationNs, props, atSpan)
    }

    private fun parseAssetRef(cmdTok: Token): AssetRef? {
        val first = peek()
        if (first.kind != TokenKind.IDENT) {
            addError(cmdTok, "Expected asset after 'draw'", "Example: draw icon:rocket or draw svg:\"logo.svg\"")
            return null
        }
        val key = advance().lexeme.lowercase()
        if (match(TokenKind.COLON) == null) {
            // Forgiving LLM fallback: `draw rocket` -> treat as `icon:rocket`
            return AssetRef.Icon(key)
        }
        val valTok = peek()
        val target = when (valTok.kind) {
            TokenKind.STRING, TokenKind.IDENT, TokenKind.NUMBER -> advance().lexeme
            else -> {
                addError(valTok, "Expected asset name after '$key:'")
                return null
            }
        }
        return when (key) {
            "icon" -> AssetRef.Icon(target)
            "svg" -> AssetRef.SvgFile(target)
            "shape" -> AssetRef.Shape(target)
            "img", "image", "photo" -> AssetRef.Image(target)
            else -> {
                addWarning(first, "Unknown asset prefix '$key:', treating as icon")
                AssetRef.Icon(target)
            }
        }
    }

    private fun parseChart(cmdTok: Token): CommandAst.Chart? {
        val typeTok = peek()
        if (typeTok.kind != TokenKind.IDENT) {
            addError(cmdTok, "Expected chart type (bar, hbar, donut, pie, line, area, table)")
            skipToNewline()
            return null
        }
        advance()
        val kind = ChartKind.fromDsl(typeTok.lexeme) ?: run {
            addError(typeTok, "Unsupported chart type '${typeTok.lexeme}'", "Use bar, hbar, donut, pie, line, area, or table")
            ChartKind.BAR
        }

        val entries = mutableListOf<ChartEntry>()
        if (match(TokenKind.LBRACKET) != null) {
            while (!isLineEnd() && peek().kind != TokenKind.RBRACKET) {
                val labelTok = peek()
                val label = when (labelTok.kind) {
                    TokenKind.IDENT, TokenKind.STRING, TokenKind.NUMBER -> advance().lexeme
                    else -> {
                        advance()
                        continue
                    }
                }
                if (match(TokenKind.COLON) == null) {
                    addError(labelTok, "Expected ':' after chart label '$label'", "Format: [Label:10, Label2:20]", code = "INVALID_CHART_DATA")
                }
                val valTok = peek()
                val numTok = match(TokenKind.NUMBER)
                val v = numTok?.lexeme?.toFloatOrNull()
                if (v == null) {
                    if (valTok.kind != TokenKind.COMMA && valTok.kind != TokenKind.RBRACKET && !isLineEnd()) {
                        advance()
                    }
                    addError(valTok, "Non-numeric or missing value for chart entry '$label'", "Use a numeric value, e.g. $label:25", code = "INVALID_CHART_DATA")
                } else {
                    if (v < 0f) {
                        if (kind == ChartKind.PIE || kind == ChartKind.DONUT) {
                            addError(numTok, "Negative value $v not allowed in ${kind.dslName} chart", "Use non-negative values for ${kind.dslName} charts", code = "NEGATIVE_CHART_VALUE")
                        } else {
                            addWarning(numTok, "Negative value $v in chart entry '$label'", "Verify negative values are intentional", code = "NEGATIVE_CHART_VALUE")
                        }
                    }
                    entries.add(ChartEntry(label, v))
                }
                match(TokenKind.COMMA)
            }
            if (match(TokenKind.RBRACKET) == null) {
                addError(peek(), "Missing ']' closing chart series", code = "SYNTAX_ERROR")
            }
            if (entries.isEmpty()) {
                addError(cmdTok, "Chart has no valid data entries", "Provide at least one entry like [A:10, B:20]", code = "EMPTY_CHART_DATA")
            }
        } else {
            addError(peek(), "Expected chart data series like [Q1:20, Q2:45, Q3:82]", code = "EMPTY_CHART_DATA")
        }

        var position: PointExpr? = null
        var atSpan: SourceSpan? = null
        var durationNs = 1_400_000_000L
        val props = mutableMapOf<String, String>()

        while (!isLineEnd()) {
            val t = peek()
            when {
                t.kind == TokenKind.IDENT && t.lexeme.equals("at", ignoreCase = true) -> {
                    val atTok = advance()
                    val pt = parsePointOrSlot()
                    if (pt != null) {
                        position = pt
                        atSpan = SourceSpan(atTok.line, atTok.startOffset, pt.span?.endOffset ?: atTok.endOffset)
                    }
                }
                t.kind == TokenKind.IDENT && t.lexeme.equals("in", ignoreCase = true) -> {
                    advance()
                    durationNs = parseDurationOrDefault(durationNs)
                }
                else -> parsePropertyInto(props)
            }
        }
        skipToNewline()
        return CommandAst.Chart(kind, entries, position, durationNs, props, atSpan)
    }

    private fun parseCounter(cmdTok: Token): CommandAst.Counter {
        val fromVal = match(TokenKind.NUMBER)?.lexeme?.toFloatOrNull() ?: 0f
        if (peek().kind == TokenKind.IDENT && peek().lexeme.equals("to", ignoreCase = true)) {
            advance()
        }
        val toVal = match(TokenKind.NUMBER)?.lexeme?.toFloatOrNull() ?: run {
            addError(cmdTok, "Expected target number in counter", "Example: counter 0 to 100 \"Users\" at (960, 540)")
            100f
        }
        val label = if (peek().kind == TokenKind.STRING) advance().lexeme else null
        var position: PointExpr? = null
        var atSpan: SourceSpan? = null
        var durationNs = 1_200_000_000L
        val props = mutableMapOf<String, String>()

        while (!isLineEnd()) {
            val t = peek()
            when {
                t.kind == TokenKind.IDENT && t.lexeme.equals("at", ignoreCase = true) -> {
                    val atTok = advance()
                    val pt = parsePointOrSlot()
                    if (pt != null) {
                        position = pt
                        atSpan = SourceSpan(atTok.line, atTok.startOffset, pt.span?.endOffset ?: atTok.endOffset)
                    }
                }
                t.kind == TokenKind.IDENT && t.lexeme.equals("in", ignoreCase = true) -> {
                    advance()
                    durationNs = parseDurationOrDefault(durationNs)
                }
                else -> parsePropertyInto(props)
            }
        }
        skipToNewline()
        return CommandAst.Counter(fromVal, toVal, label, position, durationNs, props, atSpan)
    }

    private fun parseText(cmdTok: Token): CommandAst.Text {
        val strTok = match(TokenKind.STRING)
        val content = strTok?.lexeme ?: run {
            addError(cmdTok, "Expected quoted string after 'text'", "Example: text \"Key Insight\" at (960, 160)", code = "SYNTAX_ERROR")
            ""
        }
        if (strTok != null && content.isBlank()) {
            addWarning(strTok, "Blank text content", "Provide visible text or remove the element", code = "BLANK_TEXT")
        }
        var position: PointExpr? = null
        var atSpan: SourceSpan? = null
        var durationNs = 900_000_000L
        val props = mutableMapOf<String, String>()

        while (!isLineEnd()) {
            val t = peek()
            when {
                t.kind == TokenKind.IDENT && t.lexeme.equals("at", ignoreCase = true) -> {
                    val atTok = advance()
                    val pt = parsePointOrSlot()
                    if (pt != null) {
                        position = pt
                        atSpan = SourceSpan(atTok.line, atTok.startOffset, pt.span?.endOffset ?: atTok.endOffset)
                    }
                }
                t.kind == TokenKind.IDENT && t.lexeme.equals("in", ignoreCase = true) -> {
                    advance()
                    durationNs = parseDurationOrDefault(durationNs)
                }
                else -> parsePropertyInto(props)
            }
        }
        skipToNewline()
        return CommandAst.Text(content, position, durationNs, props, atSpan)
    }

    private fun parseCallout(cmdTok: Token): CommandAst.Callout? {
        val strTok = match(TokenKind.STRING)
        val content = strTok?.lexeme ?: run {
            addError(cmdTok, "Expected callout text", "Example: callout \"4.1x Jump!\" to bars.item[2]", code = "SYNTAX_ERROR")
            ""
        }
        if (strTok != null && content.isBlank()) {
            addWarning(strTok, "Blank callout text", "Provide visible callout text", code = "BLANK_TEXT")
        }
        if (peek().kind == TokenKind.IDENT && peek().lexeme.equals("to", ignoreCase = true)) {
            advance()
        } else {
            addError(peek(), "Expected 'to <target>' in callout")
        }
        val target = parseTargetRef() ?: TargetRef("")
        var durationNs = 700_000_000L
        val props = mutableMapOf<String, String>()
        while (!isLineEnd()) {
            val t = peek()
            if (t.kind == TokenKind.IDENT && t.lexeme.equals("in", ignoreCase = true)) {
                advance()
                durationNs = parseDurationOrDefault(durationNs)
            } else {
                parsePropertyInto(props)
            }
        }
        skipToNewline()
        return CommandAst.Callout(content, target, durationNs, props)
    }

    private fun parseConnect(cmdTok: Token): CommandAst.Connect? {
        val from = parseTargetRef() ?: run {
            addError(cmdTok, "Expected source #id after 'connect'")
            skipToNewline()
            return null
        }
        if ((peek().kind == TokenKind.IDENT && peek().lexeme.equals("to", ignoreCase = true)) || peek().kind == TokenKind.ARROW) {
            advance()
        } else {
            addError(peek(), "Expected 'to <target>' or '-> <target>' in connect")
        }
        val to = parseTargetRef() ?: TargetRef("")
        var durationNs = 700_000_000L
        val props = mutableMapOf<String, String>()
        while (!isLineEnd()) {
            val t = peek()
            if (t.kind == TokenKind.IDENT && t.lexeme.equals("in", ignoreCase = true)) {
                advance()
                durationNs = parseDurationOrDefault(durationNs)
            } else {
                parsePropertyInto(props)
            }
        }
        skipToNewline()
        return CommandAst.Connect(from, to, durationNs, props)
    }

    private fun parseWait(cmdTok: Token): CommandAst.Wait {
        val dur = parseDurationOrDefault(500_000_000L)
        if (dur <= 0L) addWarning(cmdTok, "Zero-duration wait has no effect")
        skipToNewline()
        return CommandAst.Wait(dur)
    }

    private fun parseErase(cmdTok: Token): CommandAst.Erase {
        val tok = peek()
        var eraseAll = false
        var target: TargetRef? = null
        if (tok.kind == TokenKind.IDENT && tok.lexeme.equals("all", ignoreCase = true)) {
            advance()
            eraseAll = true
        } else {
            target = parseTargetRef()
            if (target == null) addError(cmdTok, "Expected element id or 'all' after erase")
        }
        var durationNs = 500_000_000L
        var sfx = SfxKind.AUTO
        var sfxVolume: Float? = null
        while (!isLineEnd()) {
            val t = peek()
            when {
                t.kind == TokenKind.IDENT && t.lexeme.equals("in", ignoreCase = true) -> {
                    advance()
                    durationNs = parseDurationOrDefault(durationNs)
                }
                t.kind == TokenKind.IDENT -> {
                    val key = advance().lexeme.lowercase()
                    if (match(TokenKind.COLON) != null) {
                        when (key) {
                            "sfx" -> sfx = SfxKind.fromDsl(consumeValueToken())
                            "volume", "gain", "sfx_volume", "sfx_gain", "erase_volume", "erase_gain" ->
                                sfxVolume = parseVolumeGain(consumeValueToken())
                            else -> consumeValueToken()
                        }
                    }
                }
                else -> advance()
            }
        }
        skipToNewline()
        return CommandAst.Erase(target, eraseAll, durationNs, sfx, sfxVolume)
    }

    private fun parseCamera(cmdTok: Token): CommandAst.Camera {
        var zoom: Float? = null
        var pan: PointExpr? = null
        var target: TargetRef? = null
        var durationNs = 800_000_000L
        var easing = EasingType.CUBIC_OUT
        var tiltXDeg: Float? = null
        var tiltYDeg: Float? = null
        var rollDeg: Float? = null
        var drift: Float? = null
        var sfx = SfxKind.AUTO
        var sfxVolume: Float? = null

        while (!isLineEnd()) {
            val t = peek()
            when {
                t.kind == TokenKind.IDENT && t.lexeme.equals("to", ignoreCase = true) -> {
                    advance()
                    target = parseTargetRef()
                }
                t.kind == TokenKind.IDENT && t.lexeme.equals("in", ignoreCase = true) -> {
                    advance()
                    durationNs = parseDurationOrDefault(durationNs)
                }
                t.kind == TokenKind.IDENT -> {
                    val key = advance().lexeme.lowercase()
                    if (match(TokenKind.COLON) != null) {
                        when (key) {
                            "zoom" -> zoom = match(TokenKind.NUMBER)?.lexeme?.toFloatOrNull()
                            "pan" -> pan = parsePointOrNull()
                            "ease" -> easing = EasingType.fromDsl(consumeValueToken())
                            "tilt_x", "pitch" -> tiltXDeg = match(TokenKind.NUMBER)?.lexeme?.toFloatOrNull()?.coerceIn(-45f, 45f)
                            "tilt_y", "yaw" -> tiltYDeg = match(TokenKind.NUMBER)?.lexeme?.toFloatOrNull()?.coerceIn(-45f, 45f)
                            "roll" -> rollDeg = match(TokenKind.NUMBER)?.lexeme?.toFloatOrNull()?.coerceIn(-45f, 45f)
                            "drift" -> drift = match(TokenKind.NUMBER)?.lexeme?.toFloatOrNull()?.coerceIn(0f, 1f)
                            "sfx" -> sfx = SfxKind.fromDsl(consumeValueToken())
                            "volume", "gain", "sfx_volume", "sfx_gain", "camera_volume", "camera_gain" ->
                                sfxVolume = parseVolumeGain(consumeValueToken())
                            else -> consumeValueToken()
                        }
                    }
                }
                else -> advance()
            }
        }
        val has3d = tiltXDeg != null || tiltYDeg != null || rollDeg != null || drift != null
        if (zoom == null && pan == null && target == null && !has3d) {
            addWarning(cmdTok, "Camera command needs zoom:, pan:, tilt_x:, or 'to <target>'", code = "INVALID_CAMERA")
        }
        if (zoom != null && (zoom <= 0f || zoom > 4.0f)) {
            addWarning(cmdTok, "Extreme camera zoom $zoom", "Recommended zoom range is 0.4..4.0", code = "EXTREME_ZOOM")
        }
        if (durationNs <= 0L && (pan != null || zoom != null || target != null || has3d)) {
            addWarning(cmdTok, "Zero-second camera move", "Use a non-zero duration (e.g. in 0.8s) for smooth camera motion", code = "ZERO_DURATION_MOVE")
        }
        skipToNewline()
        return CommandAst.Camera(zoom, pan, target, durationNs, easing, tiltXDeg, tiltYDeg, rollDeg, drift, sfx, sfxVolume)
    }

    private fun parseFormula(cmdTok: Token): CommandAst.Formula {
        val exprTok = match(TokenKind.STRING)
        val expr = exprTok?.lexeme ?: ""
        if (exprTok == null) {
            addError(cmdTok, "Expected quoted formula string after 'formula'", "Example: formula \"\\\\frac{1}{2}(10 - 6) = 2\"")
        }
        var pos: PointExpr? = null
        var atKeywordSpan: SourceSpan? = null
        var durationNs = 700_000_000L
        val props = mutableMapOf<String, String>()

        while (!isLineEnd()) {
            val t = peek()
            if (t.kind == TokenKind.IDENT) {
                when (t.lexeme.lowercase()) {
                    "at" -> {
                        val atTok = advance()
                        atKeywordSpan = SourceSpan(atTok.line, atTok.colStart, atTok.colEnd)
                        pos = parsePointOrSlot()
                    }
                    "in" -> {
                        advance()
                        durationNs = parseDurationOrDefault(durationNs)
                    }
                    else -> parsePropertyInto(props)
                }
            } else {
                advance()
            }
        }
        skipToNewline()
        return CommandAst.Formula(expr, pos, durationNs, props, atKeywordSpan)
    }

    private fun parseAnimate(cmdTok: Token): CommandAst.Animate? {
        val target = parseTargetRef() ?: run {
            addError(cmdTok, "Expected target #id after 'animate'", "Example: animate #atom move:(120, 0) in 0.8s")
            skipToNewline()
            return null
        }
        var durationNs = 700_000_000L
        val props = mutableMapOf<String, String>()

        while (!isLineEnd()) {
            val t = peek()
            if (t.kind == TokenKind.IDENT) {
                when (t.lexeme.lowercase()) {
                    "in" -> {
                        advance()
                        durationNs = parseDurationOrDefault(durationNs)
                    }
                    else -> parsePropertyInto(props)
                }
            } else {
                advance()
            }
        }
        skipToNewline()
        return CommandAst.Animate(target, durationNs, props)
    }

    private fun parseTransition(cmdTok: Token): CommandAst.Transition {
        val kindTok = peek()
        val kind = if (kindTok.kind == TokenKind.IDENT) {
            advance()
            TransitionKind.fromDslOrNull(kindTok.lexeme) ?: run {
                addError(
                    kindTok,
                    "Unknown transition '${kindTok.lexeme}'",
                    "Supported: none, fade, wipe_left, wipe_right, push_left, push_right, zoom_out",
                    code = "UNKNOWN_TRANSITION"
                )
                TransitionKind.WIPE_LEFT
            }
        } else {
            addWarning(cmdTok, "Missing transition type; defaulting to wipe_left", code = "UNKNOWN_TRANSITION")
            TransitionKind.WIPE_LEFT
        }
        var durationNs = 500_000_000L
        var sfx = SfxKind.AUTO
        var volume: Float? = null
        while (!isLineEnd()) {
            val t = peek()
            when {
                t.kind == TokenKind.IDENT && t.lexeme.equals("in", ignoreCase = true) -> {
                    advance()
                    durationNs = parseDurationOrDefault(durationNs)
                }
                t.kind == TokenKind.IDENT && t.lexeme.equals("sfx", ignoreCase = true) -> {
                    advance()
                    if (match(TokenKind.COLON) != null) {
                        sfx = SfxKind.fromDsl(consumeValueToken())
                    }
                }
                t.kind == TokenKind.IDENT -> {
                    val key = advance().lexeme.lowercase()
                    if (match(TokenKind.COLON) != null) {
                        when (key) {
                            "volume", "gain", "sfx_volume", "sfx_gain", "transition_volume", "transition_gain" ->
                                volume = parseVolumeGain(consumeValueToken())
                            else -> consumeValueToken()
                        }
                    }
                }
                else -> advance()
            }
        }
        skipToNewline()
        return CommandAst.Transition(kind, durationNs, sfx, volume)
    }

    private fun parseSfx(cmdTok: Token): CommandAst.Sfx {
        val name = consumeValueToken()
        val kind = SfxKind.fromDsl(name)
        val isCustomFile = name != null && kind == SfxKind.AUTO && (
            name.contains('.') ||
                name.contains('/') ||
                name.startsWith("library:", ignoreCase = true) ||
                name.startsWith("downloads:", ignoreCase = true) ||
                name.startsWith("content://", ignoreCase = true)
            )
        if (name == null || (kind == SfxKind.AUTO && !isCustomFile)) {
            addWarning(cmdTok, "Expected SFX name (whoosh, pop, chime, tick, scribble, swipe, erase) or audio file path")
        }
        var volume: Float? = null
        while (!isLineEnd()) {
            val t = peek()
            if (t.kind == TokenKind.IDENT) {
                val key = advance().lexeme.lowercase()
                if (match(TokenKind.COLON) != null) {
                    when (key) {
                        "volume", "gain", "sfx_volume", "sfx_gain" ->
                            volume = parseVolumeGain(consumeValueToken())
                        else -> consumeValueToken()
                    }
                }
            } else {
                advance()
            }
        }
        skipToNewline()
        return if (isCustomFile) {
            CommandAst.Sfx(SfxKind.CUSTOM, volume, customPath = name)
        } else {
            CommandAst.Sfx(if (kind == SfxKind.AUTO) SfxKind.WHOOSH else kind, volume)
        }
    }

    private fun parseLayoutBlock(kindName: String, cmdTok: Token): CommandAst.LayoutBlock {
        val kind = when (kindName) {
            "grid" -> LayoutKind.GRID
            "row" -> LayoutKind.ROW
            else -> LayoutKind.COL
        }
        var rows = 1
        var cols = 1
        if (kind == LayoutKind.GRID) {
            val dim = match(TokenKind.SIZE_DIM)?.lexeme
            val parts = dim?.lowercase()?.split("x")
            if (parts != null && parts.size == 2) {
                rows = (parts[0].toIntOrNull() ?: 2).coerceIn(1, 6)
                cols = (parts[1].toIntOrNull() ?: 2).coerceIn(1, 6)
            } else {
                addError(cmdTok, "Expected RxC after 'grid'", "Example: grid 2x2")
                rows = 2; cols = 2
            }
        }
        val props = mutableMapOf<String, String>()
        while (!isLineEnd()) {
            parsePropertyInto(props)
        }
        skipToNewline()

        val items = mutableListOf<StatementAst>()
        if (match(TokenKind.INDENT) != null) {
            while (!isAtEnd() && peek().kind != TokenKind.DEDENT) {
                if (peek().kind == TokenKind.NEWLINE) {
                    advance()
                    continue
                }
                if (peek().kind == TokenKind.AT_DIRECTIVE) break
                parseStatement()?.let { items.add(it) }
            }
            match(TokenKind.DEDENT)
        }
        return CommandAst.LayoutBlock(kind, rows, cols, props, items)
    }

    private fun parseCard(cmdTok: Token): CommandAst.Card {
        var pos: PointExpr? = null
        var atKeywordSpan: SourceSpan? = null
        var durationNs = 450_000_000L
        val props = mutableMapOf<String, String>()

        while (!isLineEnd()) {
            val t = peek()
            if (t.kind == TokenKind.IDENT) {
                when (t.lexeme.lowercase()) {
                    "at" -> {
                        val atTok = advance()
                        atKeywordSpan = SourceSpan(atTok.line, atTok.colStart, atTok.colEnd)
                        pos = parsePointOrSlot()
                    }
                    "in" -> {
                        advance()
                        durationNs = parseDurationOrDefault(durationNs)
                    }
                    else -> parsePropertyInto(props)
                }
            } else {
                advance()
            }
        }
        skipToNewline()

        val items = mutableListOf<StatementAst>()
        if (match(TokenKind.INDENT) != null) {
            while (!isAtEnd() && peek().kind != TokenKind.DEDENT) {
                if (peek().kind == TokenKind.NEWLINE) {
                    advance()
                    continue
                }
                if (peek().kind == TokenKind.AT_DIRECTIVE) break
                parseStatement()?.let { items.add(it) }
            }
            match(TokenKind.DEDENT)
        }
        return CommandAst.Card(pos, durationNs, props, items, atKeywordSpan)
    }

    private fun parseShapeCommand(cmdTok: Token): CommandAst.Draw {
        val kindName = consumeValueToken()?.lowercase() ?: "rect"
        var pos: PointExpr? = null
        var atKeywordSpan: SourceSpan? = null
        var durationNs = 550_000_000L
        val props = mutableMapOf<String, String>()

        while (!isLineEnd()) {
            val t = peek()
            if (t.kind == TokenKind.IDENT) {
                when (t.lexeme.lowercase()) {
                    "at" -> {
                        val atTok = advance()
                        atKeywordSpan = SourceSpan(atTok.line, atTok.colStart, atTok.colEnd)
                        pos = parsePointOrSlot()
                    }
                    "in" -> {
                        advance()
                        durationNs = parseDurationOrDefault(durationNs)
                    }
                    else -> parsePropertyInto(props)
                }
            } else {
                advance()
            }
        }
        skipToNewline()
        return CommandAst.Draw(
            asset = AssetRef.Shape(kindName),
            label = null,
            position = pos,
            durationNs = durationNs,
            props = props,
            atKeywordSpan = atKeywordSpan
        )
    }

    private fun parseTargetRef(): TargetRef? {
        val idTok = match(TokenKind.IDENT) ?: return null
        var subField: String? = null
        var index: Int? = null
        if (match(TokenKind.DOT) != null) {
            subField = match(TokenKind.IDENT)?.lexeme
            if (match(TokenKind.LBRACKET) != null) {
                index = match(TokenKind.NUMBER)?.lexeme?.toIntOrNull()
                match(TokenKind.RBRACKET)
            }
        }
        return TargetRef(idTok.lexeme, subField, index)
    }

    private fun parsePointOrSlot(): PointExpr? {
        if (peek().kind == TokenKind.IDENT && peek().lexeme.equals("slot", ignoreCase = true)) {
            advance()
            val slotIdx = match(TokenKind.NUMBER)?.lexeme?.toFloatOrNull() ?: 0f
            return PointExpr(CoordExpr(slotIdx, false), CoordExpr(-1f, false), null)
        }
        return parsePointOrNull()
    }

    private fun parsePointOrNull(): PointExpr? {
        val lParen = match(TokenKind.LPAREN) ?: run {
            addError(peek(), "Expected '(x, y)' coordinates")
            return null
        }
        val x = parseCoordExpr() ?: CoordExpr(0f, false)
        match(TokenKind.COMMA)
        val y = parseCoordExpr() ?: CoordExpr(0f, false)
        val rParen = match(TokenKind.RPAREN)
        val endOffset = rParen?.endOffset ?: previous().endOffset
        return PointExpr(x, y, SourceSpan(lParen.line, lParen.startOffset, endOffset))
    }

    private fun parseCoordExpr(): CoordExpr? {
        val t = peek()
        return when (t.kind) {
            TokenKind.PERCENT -> {
                advance()
                CoordExpr(t.lexeme.removeSuffix("%").toFloatOrNull() ?: 50f, isPercent = true)
            }
            TokenKind.NUMBER -> {
                advance()
                CoordExpr(t.lexeme.toFloatOrNull() ?: 0f, isPercent = false)
            }
            else -> null
        }
    }

    private fun parseDurationOrDefault(defaultNs: Long): Long {
        val t = peek()
        return when (t.kind) {
            TokenKind.DURATION -> {
                advance()
                val parsed = DslLexer.parseDurationNs(t.lexeme)
                if (parsed == null || parsed < 0L) {
                    addError(t, "Negative or invalid duration '${t.lexeme}'", "Use a non-negative duration like 1.2s or 500ms", code = "NEGATIVE_TIME")
                    defaultNs
                } else {
                    parsed
                }
            }
            TokenKind.NUMBER -> {
                advance()
                val secs = t.lexeme.toDoubleOrNull()
                if (secs == null || secs < 0.0) {
                    addError(t, "Negative or invalid duration '${t.lexeme}'", "Use a non-negative duration in seconds", code = "NEGATIVE_TIME")
                    defaultNs
                } else {
                    (secs * 1_000_000_000.0).toLong()
                }
            }
            else -> defaultNs
        }
    }

    private fun parsePropertyInto(props: MutableMap<String, String>) {
        val keyTok = peek()
        if (keyTok.kind != TokenKind.IDENT) {
            advance()
            return
        }
        advance()
        if (match(TokenKind.COLON) == null) return
        if (peek().kind == TokenKind.LPAREN) {
            val pt = parsePointOrNull()
            if (pt != null) {
                val xs = if (pt.x.isPercent) "${pt.x.value}%" else "${pt.x.value}"
                val ys = if (pt.y.isPercent) "${pt.y.value}%" else "${pt.y.value}"
                props[keyTok.lexeme.lowercase()] = "$xs,$ys"
            }
        } else {
            val v = consumeValueToken()
            if (v != null) props[keyTok.lexeme.lowercase()] = v
        }
    }

    private fun consumeValueToken(): String? {
        val t = peek()
        return when (t.kind) {
            TokenKind.STRING, TokenKind.IDENT, TokenKind.NUMBER, TokenKind.COLOR,
            TokenKind.DURATION, TokenKind.PERCENT, TokenKind.SIZE_DIM -> {
                advance().lexeme
            }
            else -> null
        }
    }

    private fun isLineEnd(): Boolean {
        val k = peek().kind
        return k == TokenKind.NEWLINE || k == TokenKind.DEDENT || k == TokenKind.EOF
    }

    private fun skipToNewline() {
        while (!isAtEnd() && peek().kind != TokenKind.NEWLINE && peek().kind != TokenKind.DEDENT) {
            advance()
        }
        if (peek().kind == TokenKind.NEWLINE) advance()
    }

    private fun addError(
        tok: Token,
        message: String,
        hint: String? = null,
        code: String? = null,
        suggestedFix: String? = hint
    ) {
        diagnostics.add(Diagnostic(tok.line, tok.colStart, tok.colEnd, message, hint, DiagnosticSeverity.ERROR, code, suggestedFix))
    }

    private fun addWarning(
        tok: Token,
        message: String,
        hint: String? = null,
        code: String? = null,
        suggestedFix: String? = hint
    ) {
        diagnostics.add(Diagnostic(tok.line, tok.colStart, tok.colEnd, message, hint, DiagnosticSeverity.WARNING, code, suggestedFix))
    }

    private fun match(kind: TokenKind): Token? {
        if (peek().kind == kind) return advance()
        return null
    }

    private fun peek(): Token = tokens.getOrElse(idx) { tokens.last() }
    private fun previous(): Token = tokens.getOrElse((idx - 1).coerceAtLeast(0)) { tokens.first() }
    private fun advance(): Token {
        val t = peek()
        if (!isAtEnd()) idx++
        return t
    }
    private fun isAtEnd(): Boolean = peek().kind == TokenKind.EOF
}
