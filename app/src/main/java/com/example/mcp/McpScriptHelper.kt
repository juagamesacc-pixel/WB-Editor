package com.example.mcp

import com.example.dsl.DslCompiler
import com.example.dsl.TimelineOp
import java.util.Locale

data class ParsedSceneBlock(
    val index: Int,
    val id: String,
    val headerLine: String,
    val bodyLines: List<String>
)

data class SplitScript(
    val headerLines: List<String>,
    val scenes: List<ParsedSceneBlock>,
    val footerLines: List<String> = emptyList()
)

/**
 * Pure-Kotlin deterministic DSL editor helpers used by MCP tools to safely create, edit,
 * reorder, and patch ScribeForge scripts without breaking formatting or timing.
 */
object McpScriptHelper {

    private val sceneHeaderRegex = Regex("^\\s*@scene\\s+([A-Za-z0-9_.-]+)(.*)$")

    fun buildDefaultScript(
        aspectRatio: String = "16:9",
        fps: Int = 30,
        theme: String = "whiteboard_modern",
        hand: String = "marker",
        font: String = "sans",
        sceneId: String = "intro",
        bg: String? = null
    ): String {
        val (w, h) = when (aspectRatio.trim()) {
            "9:16" -> 1080 to 1920
            "1:1" -> 1080 to 1080
            "4:5" -> 1080 to 1350
            else -> 1920 to 1080
        }
        val defaultBg = bg?.takeIf { it.isNotBlank() } ?: when (theme.lowercase(Locale.US)) {
            "dark_slate", "blueprint" -> "#0F172A"
            "warm_paper" -> "#FBF7EE"
            else -> "#FAFAFA"
        }
        val cleanId = sanitizeId(sceneId, "intro")
        return """
            @canvas ${w}x${h}
            @fps ${fps.coerceIn(15, 60)}
            @theme $theme
            @hand $hand
            @font $font

            @scene $cleanId | bg:$defaultBg
              wait 0.5s
        """.trimIndent()
    }

    fun splitScenes(script: String): SplitScript {
        val lines = script.replace("\r\n", "\n").split('\n')
        val header = mutableListOf<String>()
        val scenes = mutableListOf<ParsedSceneBlock>()
        val footer = mutableListOf<String>()
        var currentId: String? = null
        var currentHeader: String? = null
        var currentBody = mutableListOf<String>()

        fun flush() {
            val id = currentId ?: return
            val hdr = currentHeader ?: return
            while (currentBody.isNotEmpty() && currentBody.last().isBlank()) {
                currentBody.removeAt(currentBody.lastIndex)
            }
            scenes.add(ParsedSceneBlock(scenes.size, id, hdr, currentBody.toList()))
        }

        for (line in lines) {
            val match = sceneHeaderRegex.matchEntire(line)
            if (match != null) {
                flush()
                currentId = match.groupValues[1]
                currentHeader = line.trim()
                currentBody = mutableListOf()
            } else if (currentId == null) {
                header.add(line)
            } else {
                currentBody.add(line)
            }
        }
        flush()
        while (header.isNotEmpty() && header.last().isBlank()) {
            header.removeAt(header.lastIndex)
        }

        if (scenes.isNotEmpty()) {
            val last = scenes.last()
            val overrideIdx = last.bodyLines.indexOfFirst { line ->
                val trimmed = line.trim()
                trimmed.startsWith("override", ignoreCase = true) ||
                    trimmed.startsWith("@override", ignoreCase = true)
            }
            if (overrideIdx >= 0) {
                val keptBody = last.bodyLines.subList(0, overrideIdx).toMutableList()
                while (keptBody.isNotEmpty() && keptBody.last().isBlank()) {
                    keptBody.removeAt(keptBody.lastIndex)
                }
                val rawFooter = last.bodyLines.subList(overrideIdx, last.bodyLines.size)
                footer.addAll(rawFooter.map { it.trimStart() })
                scenes[scenes.lastIndex] = last.copy(bodyLines = keptBody)
            }
        }

        return SplitScript(header, scenes, footer)
    }

    fun reassemble(split: SplitScript): String {
        val out = mutableListOf<String>()
        out.addAll(split.headerLines)
        for (scene in split.scenes) {
            if (out.isNotEmpty() && out.last().isNotBlank()) out.add("")
            out.add(scene.headerLine)
            out.addAll(scene.bodyLines)
        }
        if (split.footerLines.isNotEmpty()) {
            if (out.isNotEmpty() && out.last().isNotBlank()) out.add("")
            out.addAll(split.footerLines)
        }
        return out.joinToString("\n").trimEnd() + "\n"
    }

    fun updateSettings(
        script: String,
        width: Int? = null,
        height: Int? = null,
        fps: Int? = null,
        theme: String? = null,
        hand: String? = null,
        font: String? = null
    ): String {
        var result = script.replace("\r\n", "\n")
        if (width != null && height != null) {
            result = upsertHeaderDirective(result, "canvas", "${width.coerceIn(320, 3840)}x${height.coerceIn(320, 3840)}")
        }
        if (fps != null) {
            result = upsertHeaderDirective(result, "fps", fps.coerceIn(15, 60).toString())
        }
        if (!theme.isNullOrBlank()) {
            result = upsertHeaderDirective(result, "theme", theme.trim())
        }
        if (!hand.isNullOrBlank()) {
            result = upsertHeaderDirective(result, "hand", hand.trim())
        }
        if (!font.isNullOrBlank()) {
            result = upsertHeaderDirective(result, "font", font.trim())
        }
        return result
    }

    private fun upsertHeaderDirective(script: String, name: String, value: String): String {
        val regex = Regex("^\\s*@${Regex.escape(name)}\\s+\\S+.*$", RegexOption.MULTILINE)
        val replacement = "@$name $value"
        if (regex.containsMatchIn(script)) {
            return regex.replaceFirst(script, replacement)
        }
        val firstSceneIdx = Regex("^\\s*@scene\\b", RegexOption.MULTILINE).find(script)?.range?.first
        return if (firstSceneIdx != null && firstSceneIdx > 0) {
            script.substring(0, firstSceneIdx).trimEnd() + "\n$replacement\n\n" + script.substring(firstSceneIdx)
        } else {
            "$replacement\n$script"
        }
    }

    fun addScene(
        script: String,
        sceneId: String,
        bg: String? = null,
        music: String? = null,
        statements: List<String> = emptyList(),
        transition: String? = null,
        insertAtIndex: Int? = null
    ): String {
        val split = splitScenes(script)
        val cleanId = sanitizeId(sceneId, "scene_${split.scenes.size + 1}")
        val hdrParts = mutableListOf("@scene $cleanId")
        if (!bg.isNullOrBlank()) hdrParts.add("bg:${bg.trim()}")
        if (!music.isNullOrBlank()) hdrParts.add("music:\"${escapeQuotes(music.trim())}\"")
        val headerLine = hdrParts.joinToString(" | ")

        val body = mutableListOf<String>()
        for (raw in statements) {
            for (subLine in raw.lines()) {
                val trimmed = subLine.trim()
                if (trimmed.isNotEmpty()) body.add("  $trimmed")
            }
        }
        if (!transition.isNullOrBlank()) {
            val t = transition.trim()
            body.add(if (t.startsWith("transition")) "  $t" else "  transition $t in 0.5s")
        }
        if (body.isEmpty()) {
            body.add("  wait 0.6s")
        }

        val list = split.scenes.toMutableList()
        val targetIdx = insertAtIndex?.coerceIn(0, list.size) ?: list.size
        list.add(targetIdx, ParsedSceneBlock(targetIdx, cleanId, headerLine, body))
        return reassemble(split.copy(scenes = list))
    }

    fun updateScene(
        script: String,
        sceneSelector: String,
        newBg: String? = null,
        newMusic: String? = null,
        replaceStatements: List<String>? = null,
        deleteScene: Boolean = false
    ): Result<String> {
        val split = splitScenes(script)
        val idx = resolveSceneIndex(split.scenes, sceneSelector)
            ?: return Result.failure(IllegalArgumentException("Scene '$sceneSelector' not found"))
        val mutable = split.scenes.toMutableList()
        if (deleteScene) {
            if (mutable.size <= 1) {
                return Result.failure(IllegalArgumentException("Cannot delete the only remaining scene"))
            }
            mutable.removeAt(idx)
            return Result.success(reassemble(split.copy(scenes = mutable)))
        }
        val target = mutable[idx]
        var hdr = target.headerLine
        if (newBg != null) {
            hdr = upsertSceneProp(hdr, "bg", newBg.trim())
        }
        if (newMusic != null) {
            hdr = if (newMusic.isBlank() || newMusic.equals("none", ignoreCase = true)) {
                hdr.replace(Regex("\\s*\\|\\s*music:\"[^\"]*\""), "")
            } else {
                upsertSceneProp(hdr, "music", "\"${escapeQuotes(newMusic.trim())}\"")
            }
        }
        val newBody = if (replaceStatements != null) {
            val formatted = replaceStatements.flatMap { it.lines() }
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { "  $it" }
            formatted.ifEmpty { listOf("  wait 0.5s") }
        } else {
            target.bodyLines
        }
        mutable[idx] = target.copy(headerLine = hdr, bodyLines = newBody)
        return Result.success(reassemble(split.copy(scenes = mutable)))
    }

    fun reorderScenes(script: String, orderedIds: List<String>): Result<String> {
        val split = splitScenes(script)
        if (split.scenes.isEmpty()) return Result.failure(IllegalArgumentException("Script has no scenes"))
        val byId = split.scenes.associateBy { it.id.lowercase(Locale.US) }
        val reordered = mutableListOf<ParsedSceneBlock>()
        val used = mutableSetOf<String>()
        for (rawId in orderedIds) {
            val key = rawId.trim().lowercase(Locale.US)
            val match = byId[key] ?: return Result.failure(IllegalArgumentException("Unknown scene id '$rawId'"))
            if (used.add(key)) reordered.add(match)
        }
        for (s in split.scenes) {
            val key = s.id.lowercase(Locale.US)
            if (used.add(key)) reordered.add(s)
        }
        return Result.success(reassemble(split.copy(scenes = reordered)))
    }

    fun appendStatementToScene(
        script: String,
        sceneSelector: String?,
        statementDsl: String,
        beforeTransition: Boolean = true
    ): Result<String> {
        val split = splitScenes(script)
        if (split.scenes.isEmpty()) {
            return Result.success(
                addScene(script, sceneId = sceneSelector ?: "scene_1", statements = listOf(statementDsl))
            )
        }
        val idx = if (sceneSelector.isNullOrBlank()) {
            split.scenes.lastIndex
        } else {
            resolveSceneIndex(split.scenes, sceneSelector)
                ?: return Result.failure(IllegalArgumentException("Scene '$sceneSelector' not found"))
        }
        val mutable = split.scenes.toMutableList()
        val scene = mutable[idx]
        val body = scene.bodyLines.toMutableList()
        val insertPos = if (beforeTransition) {
            body.indexOfFirst { it.trimStart().startsWith("transition ", ignoreCase = true) }
                .let { if (it >= 0) it else body.size }
        } else {
            body.size
        }
        val linesToInsert = statementDsl.lines().map { "  ${it.trim()}" }.filter { it.isNotBlank() }
        body.addAll(insertPos, linesToInsert)
        mutable[idx] = scene.copy(bodyLines = body)
        return Result.success(reassemble(split.copy(scenes = mutable)))
    }

    fun buildElementStatement(args: Map<String, Any?>): Result<String> {
        val kind = (args.str("kind") ?: args.str("type") ?: "").lowercase(Locale.US)
        if (kind.isEmpty()) return Result.failure(IllegalArgumentException("Missing required 'kind'"))

        val idPrefix = args.str("id")?.let { "#id:${sanitizeId(it, "el")} " } ?: ""
        val timing = args.str("timing")?.let { "${it.trim()} " } ?: ""
        val dur = args.floatVal("durationSec")?.let {
            String.format(Locale.US, "%.2fs", it.coerceIn(0.15f, 20f))
        }
        val pos = run {
            val x = args.floatVal("x")
            val y = args.floatVal("y")
            if (x != null && y != null) "at (${x.toInt()}, ${y.toInt()})" else null
        }

        val props = mutableListOf<String>()
        args.str("color")?.let { props.add("color:${ensureHashColor(it)}") }
        args.str("accent")?.let { props.add("accent:${ensureHashColor(it)}") }
        args.str("bg")?.let { props.add("bg:${ensureHashColor(it)}") }
        args.str("hand")?.let { props.add("hand:${it.trim()}") }
        args.str("sfx")?.let { props.add("sfx:${it.trim()}") }
        args.str("ease")?.let { props.add("ease:${it.trim()}") }
        args.floatVal("scale")?.let { props.add("scale:${String.format(Locale.US, "%.2f", it)}") }

        val line = when (kind) {
            "text" -> {
                val content = args.rawStr("text") ?: args.rawStr("content")
                    ?: return Result.failure(IllegalArgumentException("'text' requires 'text' or 'content'"))
                val sb = StringBuilder("$timing${idPrefix}text \"${escapeQuotes(content)}\"")
                pos?.let { sb.append(" $it") }
                args.intVal("size")?.let { sb.append(" size:${it.coerceIn(18, 180)}") }
                args.intVal("width")?.let { sb.append(" width:${it.coerceIn(120, 3600)}") }
                args.str("style")?.let { sb.append(" style:${it.trim()}") }
                args.str("align")?.let { sb.append(" align:${it.trim()}") }
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "0.8s"}")
                sb.toString()
            }
            "draw_icon", "icon" -> {
                val icon = args.str("icon") ?: args.str("asset") ?: "sparkles"
                val label = args.rawStr("label")?.takeIf { it.isNotBlank() }?.let { " \"${escapeQuotes(it)}\"" } ?: ""
                val sb = StringBuilder("$timing${idPrefix}draw icon:$icon$label")
                pos?.let { sb.append(" $it") }
                args.str("outline")?.let { sb.append(" outline:$it") }
                args.floatVal("stroke")?.let { sb.append(" stroke:$it") }
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "1.1s"}")
                sb.toString()
            }
            "draw_svg", "svg" -> {
                val path = args.str("svg") ?: args.str("path") ?: args.str("asset")
                    ?: return Result.failure(IllegalArgumentException("'draw_svg' requires 'svg' or 'path'"))
                val label = args.rawStr("label")?.takeIf { it.isNotBlank() }?.let { " \"${escapeQuotes(it)}\"" } ?: ""
                val sb = StringBuilder("$timing${idPrefix}draw svg:\"${escapeQuotes(path)}\"$label")
                pos?.let { sb.append(" $it") }
                args.str("outline")?.let { sb.append(" outline:$it") }
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "1.2s"}")
                sb.toString()
            }
            "draw_image", "image", "img" -> {
                val path = args.str("image") ?: args.str("path") ?: args.str("asset")
                    ?: return Result.failure(IllegalArgumentException("'draw_image' requires 'image' or 'path'"))
                val label = args.rawStr("label")?.takeIf { it.isNotBlank() }?.let { " \"${escapeQuotes(it)}\"" } ?: ""
                val sb = StringBuilder("$timing${idPrefix}draw img:\"${escapeQuotes(path)}\"$label")
                pos?.let { sb.append(" $it") }
                args.floatVal("radius")?.let { sb.append(" radius:${it.toInt()}") }
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "1.0s"}")
                sb.toString()
            }
            "draw_shape", "shape" -> {
                val shape = args.str("shape") ?: args.str("asset") ?: "box"
                val label = args.rawStr("label")?.takeIf { it.isNotBlank() }?.let { " \"${escapeQuotes(it)}\"" } ?: ""
                val sb = StringBuilder("$timing${idPrefix}draw shape:$shape$label")
                pos?.let { sb.append(" $it") }
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "0.9s"}")
                sb.toString()
            }
            "chart" -> {
                val chartKind = (args.str("chartKind") ?: args.str("chartType") ?: "bar").lowercase(Locale.US)
                val entriesList = args.listVal("entries") ?: args.listVal("data")
                val entriesText = if (entriesList != null) {
                    entriesList.mapNotNull { item ->
                        when (item) {
                            is Map<*, *> -> {
                                val lbl = item["label"]?.toString()?.ifBlank { "Item" } ?: "Item"
                                val v = (item["value"] as? Number)?.toFloat() ?: 0f
                                "$lbl:$v"
                            }
                            is String -> item
                            else -> null
                        }
                    }.joinToString(", ")
                } else {
                    args.str("entries") ?: args.str("data") ?: "A:25, B:55, C:85"
                }
                val sb = StringBuilder("$timing${idPrefix}chart $chartKind [$entriesText]")
                args.rawStr("title")?.takeIf { it.isNotBlank() }?.let { sb.append(" title:\"${escapeQuotes(it)}\"") }
                pos?.let { sb.append(" $it") }
                val w = args.intVal("width")
                val h = args.intVal("height")
                if (w != null && h != null) sb.append(" size:(${w.coerceIn(220, 1800)}, ${h.coerceIn(180, 1600)})")
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "1.4s"}")
                sb.toString()
            }
            "counter" -> {
                val from = args.floatVal("from") ?: 0f
                val to = args.floatVal("to") ?: 100f
                val label = args.rawStr("label")?.takeIf { it.isNotBlank() }?.let { " \"${escapeQuotes(it)}\"" } ?: ""
                val sb = StringBuilder("$timing${idPrefix}counter $from to $to$label")
                pos?.let { sb.append(" $it") }
                args.rawStr("prefix")?.takeIf { it.isNotEmpty() }?.let { sb.append(" prefix:\"${escapeQuotes(it)}\"") }
                args.rawStr("suffix")?.takeIf { it.isNotEmpty() }?.let { sb.append(" suffix:\"${escapeQuotes(it)}\"") }
                args.intVal("decimals")?.let { sb.append(" decimals:${it.coerceIn(0, 4)}") }
                args.intVal("size")?.let { sb.append(" size:${it.coerceIn(24, 240)}") }
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "1.2s"}")
                sb.toString()
            }
            "callout" -> {
                val text = args.rawStr("text") ?: args.rawStr("content")
                    ?: return Result.failure(IllegalArgumentException("'callout' requires 'text'"))
                val target = args.str("target")
                    ?: return Result.failure(IllegalArgumentException("'callout' requires 'target' (e.g. 'hero' or 'bars.item[1]')"))
                val sb = StringBuilder("$timing${idPrefix}callout \"${escapeQuotes(text)}\" to $target")
                val ox = args.intVal("offsetX")
                val oy = args.intVal("offsetY")
                if (ox != null && oy != null) sb.append(" offset:($ox, $oy)")
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "0.6s"}")
                sb.toString()
            }
            "connect" -> {
                val fromT = args.str("fromTarget")
                    ?: return Result.failure(IllegalArgumentException("'connect' requires 'fromTarget'"))
                val toT = args.str("toTarget")
                    ?: return Result.failure(IllegalArgumentException("'connect' requires 'toTarget'"))
                val sb = StringBuilder("$timing${idPrefix}connect $fromT to $toT")
                args.str("style")?.let { sb.append(" style:${it.trim()}") }
                args.boolVal("dashed")?.let { sb.append(" dashed:$it") }
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "0.6s"}")
                sb.toString()
            }
            "camera" -> {
                val zoom = args.floatVal("zoom") ?: 1.25f
                val sb = StringBuilder("${timing}camera zoom:${String.format(Locale.US, "%.2f", zoom.coerceIn(0.4f, 4.0f))}")
                val target = args.str("target")
                when {
                    target != null -> sb.append(" to $target")
                    args.floatVal("x") != null && args.floatVal("y") != null ->
                        sb.append(" pan:(${args.floatVal("x")!!.toInt()}, ${args.floatVal("y")!!.toInt()})")
                }
                sb.append(" in ${dur ?: "0.8s"}")
                args.str("ease")?.let { sb.append(" ease:${it.trim()}") }
                sb.toString()
            }
            "erase" -> {
                val target = args.str("target") ?: "all"
                "${timing}erase $target in ${dur ?: "0.6s"}"
            }
            "sfx" -> {
                val sound = args.str("sfx") ?: args.str("sound") ?: "chime"
                "${timing}sfx $sound"
            }
            "wait" -> "wait ${dur ?: "0.5s"}"
            "transition" -> {
                val style = args.str("style") ?: args.str("transition") ?: "wipe_left"
                val sfx = args.str("sfx")?.let { " sfx:$it" } ?: ""
                "transition $style$sfx in ${dur ?: "0.5s"}"
            }
            else -> return Result.failure(IllegalArgumentException("Unsupported element kind '$kind'"))
        }
        return Result.success(line.trim())
    }

    fun updateElementById(
        script: String,
        op: TimelineOp,
        args: Map<String, Any?>
    ): String {
        var current = script
        val newX = args.floatVal("x")
        val newY = args.floatVal("y")
        if (newX != null && newY != null) {
            current = DslCompiler.patchPositionInScript(current, op, newX, newY)
        }
        val recompile = { s: String ->
            DslCompiler.compile(s).ops.firstOrNull { it.opId == op.opId } ?: op
        }
        args.floatVal("durationSec")?.let { dur ->
            val freshOp = recompile(current)
            current = DslCompiler.patchDurationInScript(current, freshOp, dur)
        }
        args.str("color")?.let { col ->
            val freshOp = recompile(current)
            current = DslCompiler.patchPropertyInScript(current, freshOp, "color", ensureHashColor(col))
        }
        args.str("accent")?.let { acc ->
            val freshOp = recompile(current)
            current = DslCompiler.patchPropertyInScript(current, freshOp, "accent", ensureHashColor(acc))
        }
        args.floatVal("scale")?.let { sc ->
            val freshOp = recompile(current)
            current = DslCompiler.patchPropertyInScript(current, freshOp, "scale", String.format(Locale.US, "%.2f", sc.coerceIn(0.2f, 5f)))
        }
        args.intVal("size")?.let { sz ->
            val freshOp = recompile(current)
            current = DslCompiler.patchPropertyInScript(current, freshOp, "size", sz.toString())
        }
        args.str("hand")?.let { h ->
            val freshOp = recompile(current)
            current = DslCompiler.patchPropertyInScript(current, freshOp, "hand", h.trim())
        }
        args.str("style")?.let { st ->
            val freshOp = recompile(current)
            current = DslCompiler.patchPropertyInScript(current, freshOp, "style", st.trim())
        }
        args.str("ease")?.let { ea ->
            val freshOp = recompile(current)
            current = DslCompiler.patchPropertyInScript(current, freshOp, "ease", ea.trim())
        }
        args.str("sfx")?.let { sfx ->
            val freshOp = recompile(current)
            current = DslCompiler.patchPropertyInScript(current, freshOp, "sfx", sfx.trim())
        }
        val newText = args.rawStr("text") ?: args.rawStr("content")
        if (newText != null) {
            val freshOp = recompile(current)
            val span = freshOp.sourceSpan
            if (span.startOffset in 0..current.length && span.endOffset in span.startOffset..current.length) {
                val line = current.substring(span.startOffset, span.endOffset)
                val quoted = Regex("\"([^\"\\\\]|\\\\.)*\"")
                if (quoted.containsMatchIn(line)) {
                    val replacedLine = quoted.replaceFirst(line, Regex.escapeReplacement("\"${escapeQuotes(newText)}\""))
                    current = current.substring(0, span.startOffset) + replacedLine + current.substring(span.endOffset)
                }
            }
        }
        return current
    }

    fun patchLines(
        script: String,
        search: String? = null,
        replace: String? = null,
        startLine: Int? = null,
        endLine: Int? = null,
        newText: String? = null
    ): Result<String> {
        val normalized = script.replace("\r\n", "\n")
        if (search != null && replace != null) {
            if (!normalized.contains(search)) {
                return Result.failure(IllegalArgumentException("Search snippet not found in script"))
            }
            return Result.success(normalized.replaceFirst(search, replace))
        }
        if (startLine != null && newText != null) {
            val lines = normalized.split('\n').toMutableList()
            val sIdx = (startLine - 1).coerceIn(0, lines.size)
            val eIdx = ((endLine ?: startLine) - 1).coerceIn(sIdx - 1, lines.lastIndex)
            val replacementLines = newText.replace("\r\n", "\n").split('\n')
            val before = lines.subList(0, sIdx).toList()
            val after = if (eIdx + 1 <= lines.size) lines.subList(eIdx + 1, lines.size).toList() else emptyList()
            return Result.success((before + replacementLines + after).joinToString("\n"))
        }
        return Result.failure(IllegalArgumentException("Provide either (search + replace) or (startLine + newText)"))
    }

    private fun resolveSceneIndex(scenes: List<ParsedSceneBlock>, selector: String): Int? {
        val s = selector.trim()
        val byId = scenes.indexOfFirst { it.id.equals(s, ignoreCase = true) }
        if (byId >= 0) return byId
        val idx = s.toIntOrNull() ?: return null
        return idx.takeIf { it in scenes.indices }
    }

    private fun upsertSceneProp(header: String, key: String, valStr: String): String {
        val regex = Regex("\\|\\s*${Regex.escape(key)}:(?:\"[^\"]*\"|\\S+)", RegexOption.IGNORE_CASE)
        return if (regex.containsMatchIn(header)) {
            regex.replaceFirst(header, "| $key:$valStr")
        } else {
            "$header | $key:$valStr"
        }
    }

    private fun ensureHashColor(raw: String): String {
        val t = raw.trim()
        return if (t.startsWith("#")) t else "#$t"
    }

    private fun sanitizeId(raw: String, fallback: String): String {
        val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return cleaned.ifEmpty { fallback }
    }

    private fun escapeQuotes(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")
}
