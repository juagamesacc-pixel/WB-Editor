package com.jua.wbeditor.mcp

import com.jua.wbeditor.dsl.DslCompiler
import com.jua.wbeditor.dsl.OpPayload
import com.jua.wbeditor.dsl.TimelineOp
import java.util.Locale
import kotlin.math.roundToInt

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
        musicVolume: Float? = null,
        pattern: String? = null,
        grain: Float? = null,
        vignette: Float? = null,
        voiceFile: String? = null,
        voiceVolume: Float? = null,
        sfx: String? = null,
        sfxVolume: Float? = null,
        statements: List<String> = emptyList(),
        transition: String? = null,
        insertAtIndex: Int? = null
    ): String {
        val split = splitScenes(script)
        val cleanId = sanitizeId(sceneId, "scene_${split.scenes.size + 1}")
        val hdrParts = mutableListOf("@scene $cleanId")
        if (!bg.isNullOrBlank()) hdrParts.add("bg:${bg.trim()}")
        if (!music.isNullOrBlank()) hdrParts.add("music:\"${escapeQuotes(music.trim())}\"")
        if (musicVolume != null) hdrParts.add("music_volume:${String.format(Locale.US, "%.2f", musicVolume.coerceIn(0f, 2f))}")
        if (!pattern.isNullOrBlank()) hdrParts.add("pattern:${pattern.trim()}")
        if (grain != null) hdrParts.add("grain:${String.format(Locale.US, "%.2f", grain.coerceIn(0f, 1f))}")
        if (vignette != null) hdrParts.add("vignette:${String.format(Locale.US, "%.2f", vignette.coerceIn(0f, 1f))}")
        if (!voiceFile.isNullOrBlank()) hdrParts.add("voice_file:\"${escapeQuotes(voiceFile.trim())}\"")
        if (voiceVolume != null) hdrParts.add("voice_volume:${String.format(Locale.US, "%.2f", voiceVolume.coerceIn(0f, 2f))}")
        if (!sfx.isNullOrBlank()) hdrParts.add("sfx:${sfx.trim()}")
        if (sfxVolume != null) hdrParts.add("sfx_volume:${String.format(Locale.US, "%.2f", sfxVolume.coerceIn(0f, 2f))}")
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
        newMusicVolume: Float? = null,
        newPattern: String? = null,
        newGrain: Float? = null,
        newVignette: Float? = null,
        newVoiceFile: String? = null,
        newVoiceVolume: Float? = null,
        newSfx: String? = null,
        newSfxVolume: Float? = null,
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
        if (newPattern != null) {
            hdr = upsertSceneProp(hdr, "pattern", newPattern.trim())
        }
        if (newGrain != null) {
            hdr = upsertSceneProp(hdr, "grain", String.format(Locale.US, "%.2f", newGrain.coerceIn(0f, 1f)))
        }
        if (newVignette != null) {
            hdr = upsertSceneProp(hdr, "vignette", String.format(Locale.US, "%.2f", newVignette.coerceIn(0f, 1f)))
        }
        if (newVoiceFile != null) {
            hdr = if (newVoiceFile.isBlank() || newVoiceFile.equals("none", ignoreCase = true)) {
                hdr.replace(Regex("\\s*\\|\\s*voice_file:\"[^\"]*\""), "")
            } else {
                upsertSceneProp(hdr, "voice_file", "\"${escapeQuotes(newVoiceFile.trim())}\"")
            }
        }
        if (newMusicVolume != null) {
            hdr = upsertSceneProp(hdr, "music_volume", String.format(Locale.US, "%.2f", newMusicVolume.coerceIn(0f, 2f)))
        }
        if (newVoiceVolume != null) {
            hdr = upsertSceneProp(hdr, "voice_volume", String.format(Locale.US, "%.2f", newVoiceVolume.coerceIn(0f, 2f)))
        }
        if (newSfx != null) {
            hdr = upsertSceneProp(hdr, "sfx", newSfx.trim())
        }
        if (newSfxVolume != null) {
            hdr = upsertSceneProp(hdr, "sfx_volume", String.format(Locale.US, "%.2f", newSfxVolume.coerceIn(0f, 2f)))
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
        (args.floatVal("sfxVolume") ?: args.floatVal("sfx_volume") ?: args.floatVal("volume") ?: args.floatVal("gain"))?.let {
            props.add("volume:${String.format(Locale.US, "%.2f", it.coerceIn(0f, 2f))}")
        }
        args.str("ease")?.let { props.add("ease:${it.trim()}") }
        args.floatVal("scale")?.let { props.add("scale:${String.format(Locale.US, "%.2f", it)}") }
        args.str("material")?.let { props.add("material:${it.trim()}") }
        args.str("shadow")?.let { props.add("shadow:${it.trim()}") }
        args.floatVal("tilt")?.let { props.add("tilt:${String.format(Locale.US, "%.1f", it)}") }
        args.floatVal("glow")?.let { props.add("glow:${String.format(Locale.US, "%.2f", it.coerceIn(0f, 1f))}") }
        args.floatVal("opacity")?.let { props.add("opacity:${String.format(Locale.US, "%.2f", it.coerceIn(0f, 1f))}") }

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
            "draw_shape" -> {
                val shape = args.str("shape") ?: args.str("asset") ?: "box"
                val label = args.rawStr("label")?.takeIf { it.isNotBlank() }?.let { " \"${escapeQuotes(it)}\"" } ?: ""
                val sb = StringBuilder("$timing${idPrefix}draw shape:$shape$label")
                pos?.let { sb.append(" $it") }
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "0.9s"}")
                sb.toString()
            }
            "shape" -> {
                val shapeKind = args.str("shape") ?: args.str("shapeKind") ?: args.str("asset") ?: "rect"
                val sb = StringBuilder("$timing${idPrefix}shape $shapeKind")
                pos?.let { sb.append(" $it") }
                val w = args.intVal("width")
                val h = args.intVal("height")
                if (w != null && h != null) {
                    sb.append(" size:(${w.coerceIn(8, 3600)}, ${h.coerceIn(8, 3600)})")
                } else {
                    w?.let { sb.append(" width:${it.coerceIn(8, 3600)}") }
                    h?.let { sb.append(" height:${it.coerceIn(8, 3600)}") }
                }
                args.str("fill")?.let { sb.append(" fill:${ensureHashColor(it)}") }
                args.str("border")?.let { sb.append(" border:${ensureHashColor(it)}") }
                args.floatVal("stroke")?.let { sb.append(" stroke:$it") }
                args.floatVal("radius")?.let { sb.append(" radius:${it.toInt()}") }
                args.boolVal("dashed")?.let { sb.append(" dashed:$it") }
                args.str("direction")?.let { sb.append(" direction:${it.trim()}") }
                args.intVal("points")?.let { sb.append(" points:${it.coerceIn(3, 12)}") }
                args.floatVal("cycles")?.let { sb.append(" cycles:${String.format(Locale.US, "%.1f", it)}") }
                args.floatVal("start_angle")?.let { sb.append(" start_angle:${it.toInt()}") }
                args.floatVal("sweep")?.let { sb.append(" sweep:${it.toInt()}") }
                args.intVal("rings")?.let { sb.append(" rings:${it.coerceIn(1, 8)}") }
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "0.7s"}")
                sb.toString()
            }
            "card", "panel" -> {
                val sb = StringBuilder("$timing${idPrefix}card")
                pos?.let { sb.append(" $it") }
                args.rawStr("title")?.takeIf { it.isNotBlank() }?.let { sb.append(" title:\"${escapeQuotes(it)}\"") }
                val w = args.intVal("width")
                val h = args.intVal("height")
                if (w != null && h != null) {
                    sb.append(" size:(${w.coerceIn(120, 3600)}, ${h.coerceIn(80, 2400)})")
                }
                args.intVal("padding")?.let { sb.append(" padding:${it.coerceIn(0, 200)}") }
                args.intVal("gap")?.let { sb.append(" gap:${it.coerceIn(0, 200)}") }
                args.floatVal("radius")?.let { sb.append(" radius:${it.toInt()}") }
                args.str("fill")?.let { sb.append(" fill:${ensureHashColor(it)}") }
                args.str("border")?.let { sb.append(" border:${ensureHashColor(it)}") }
                args.boolVal("transparent")?.let { sb.append(" transparent:$it") }
                args.boolVal("divider")?.let { sb.append(" divider:$it") }
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "0.8s"}")
                val children = args.listVal("children")?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }.orEmpty()
                val bodyText = args.rawStr("body")?.takeIf { it.isNotBlank() }
                    ?: args.rawStr("text")?.takeIf { it.isNotBlank() }
                if (children.isNotEmpty() || bodyText != null) {
                    sb.append("\n")
                    if (bodyText != null) {
                        sb.append("  text \"${escapeQuotes(bodyText)}\" in 0.5s\n")
                    }
                    children.forEach { child -> sb.append("  $child\n") }
                }
                sb.toString().trimEnd()
            }
            "formula" -> {
                val expr = args.rawStr("expr") ?: args.rawStr("text") ?: args.rawStr("content")
                    ?: return Result.failure(IllegalArgumentException("'formula' requires 'expr' or 'text'"))
                val sb = StringBuilder("$timing${idPrefix}formula \"${escapeQuotes(expr)}\"")
                pos?.let { sb.append(" $it") }
                args.intVal("size")?.let { sb.append(" size:${it.coerceIn(18, 220)}") }
                args.boolVal("halo")?.let { sb.append(" halo:$it") }
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "0.9s"}")
                sb.toString()
            }
            "animate" -> {
                val target = args.str("target")
                    ?: return Result.failure(IllegalArgumentException("'animate' requires 'target' (e.g. 'card1')"))
                val cleanTarget = target.removePrefix("#")
                val sb = StringBuilder("${timing}animate #$cleanTarget")
                val dx = args.floatVal("dx")
                val dy = args.floatVal("dy")
                if (dx != null || dy != null) {
                    sb.append(" move:(${(dx ?: 0f).toInt()}, ${(dy ?: 0f).toInt()})")
                }
                args.floatVal("scale")?.let { sb.append(" scale:${String.format(Locale.US, "%.2f", it)}") }
                args.floatVal("rotate")?.let { sb.append(" rotate:${String.format(Locale.US, "%.1f", it)}") }
                args.floatVal("opacity")?.let { sb.append(" opacity:${String.format(Locale.US, "%.2f", it)}") }
                args.boolVal("pulse")?.let { sb.append(" pulse:$it") }
                args.boolVal("bob")?.let { sb.append(" bob:$it") }
                args.boolVal("spin")?.let { sb.append(" spin:$it") }
                args.boolVal("shake")?.let { sb.append(" shake:$it") }
                sb.append(" in ${dur ?: "0.8s"}")
                args.str("ease")?.let { sb.append(" ease:${it.trim()}") }
                sb.toString()
            }
            "sticky_note" -> {
                val sb = StringBuilder("$timing${idPrefix}card")
                sb.append(" ${pos ?: "at (50%, 50%)"}")
                val w = args.intVal("width") ?: 380
                val h = args.intVal("height") ?: 300
                sb.append(" size:(${w.coerceIn(140, 1600)}, ${h.coerceIn(120, 1600)})")
                val fill = args.str("fill")?.let { ensureHashColor(it) } ?: "#FEF08A"
                val border = args.str("border")?.let { ensureHashColor(it) } ?: "#EAB308"
                sb.append(" fill:$fill border:$border radius:${args.floatVal("radius")?.toInt() ?: 12} material:paper shadow:card")
                args.rawStr("title")?.takeIf { it.isNotBlank() }?.let { sb.append(" title:\"${escapeQuotes(it)}\" divider:true") }
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "0.6s"}")
                val body = args.rawStr("text") ?: args.rawStr("body") ?: args.rawStr("content")
                if (!body.isNullOrBlank()) {
                    sb.append("\n  text \"${escapeQuotes(body)}\" align:left size:${args.intVal("size") ?: 28} in 0.4s")
                }
                sb.toString()
            }
            "checklist", "bullet_list", "numbered_list" -> {
                val rawItems = args.listVal("items")?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }
                    ?: args.listVal("children")?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }
                    ?: listOf("First item", "Second item", "Third item")
                val sb = StringBuilder("$timing${idPrefix}card")
                sb.append(" ${pos ?: "at (50%, 50%)"}")
                val w = args.intVal("width") ?: 580
                val h = args.intVal("height") ?: (120 + rawItems.size * 64).coerceIn(180, 1400)
                sb.append(" size:(${w.coerceIn(180, 2400)}, ${h.coerceIn(140, 1800)})")
                if (args.str("fill") == null && kind != "checklist") {
                    sb.append(" transparent:true")
                } else {
                    args.str("fill")?.let { sb.append(" fill:${ensureHashColor(it)}") }
                    args.str("border")?.let { sb.append(" border:${ensureHashColor(it)}") }
                }
                args.rawStr("title")?.takeIf { it.isNotBlank() }?.let { sb.append(" title:\"${escapeQuotes(it)}\" divider:true") }
                sb.append(" padding:24 gap:12")
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "0.5s"}")
                val fontSize = args.intVal("size") ?: 28
                rawItems.forEachIndexed { idx, item ->
                    val prefix = when (kind) {
                        "checklist" -> if (item.startsWith("[x]", true) || item.startsWith("✓")) "☑ " else "☐ "
                        "numbered_list" -> "${idx + 1}. "
                        else -> "• "
                    }
                    val cleanItem = item.removePrefix("[x]").removePrefix("[X]").removePrefix("[ ]").removePrefix("✓").trim()
                    sb.append("\n  text \"${escapeQuotes(prefix + cleanItem)}\" align:left size:$fontSize in 0.35s")
                }
                sb.toString()
            }
            "number_line" -> {
                val ticks = args.intVal("points") ?: args.intVal("ticks") ?: 7
                val sb = StringBuilder("$timing${idPrefix}shape number_line")
                sb.append(" ${pos ?: "at (50%, 55%)"}")
                val w = args.intVal("width") ?: 960
                val h = args.intVal("height") ?: 80
                sb.append(" size:(${w.coerceIn(200, 3200)}, ${h.coerceIn(40, 400)}) points:${ticks.coerceIn(3, 21)}")
                props.forEach { sb.append(" $it") }
                sb.append(" in ${dur ?: "0.9s"}")
                sb.toString()
            }
            "venn" -> {
                val cx = args.floatVal("x")?.toInt() ?: 960
                val cy = args.floatVal("y")?.toInt() ?: 540
                val r = (args.intVal("width") ?: 360).coerceIn(140, 900)
                val labels = args.listVal("items")?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }
                    ?: listOf("Group A", "Group B")
                val baseId = (args.str("id") ?: "venn_${System.currentTimeMillis() % 10000}").removePrefix("#")
                val offset = (r * 0.36f).toInt()
                val sb = StringBuilder()
                sb.append("${timing}#id:${baseId}_a shape circle at (${cx - offset}, $cy) size:($r, $r) fill:#60A5FA opacity:0.45 stroke:3 color:#2563EB in ${dur ?: "0.7s"}\n")
                sb.append("#id:${baseId}_b shape circle at (${cx + offset}, $cy) size:($r, $r) fill:#F472B6 opacity:0.45 stroke:3 color:#DB2777 in ${dur ?: "0.7s"}\n")
                sb.append("text \"${escapeQuotes(labels.getOrElse(0) { "A" })}\" at (${cx - offset - r / 5}, $cy) size:28 in 0.4s\n")
                sb.append("text \"${escapeQuotes(labels.getOrElse(1) { "B" })}\" at (${cx + offset + r / 5}, $cy) size:28 in 0.4s")
                if (labels.size >= 3) {
                    sb.append("\ntext \"${escapeQuotes(labels[2])}\" at ($cx, $cy) size:26 in 0.4s")
                }
                sb.toString()
            }
            "flowchart" -> {
                val steps = args.listVal("items")?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }
                    ?: listOf("Start", "Process", "Finish")
                val cx = args.floatVal("x")?.toInt() ?: 960
                val cy = args.floatVal("y")?.toInt() ?: 540
                val stepW = (args.intVal("width") ?: 280).coerceIn(140, 600)
                val stepH = (args.intVal("height") ?: 130).coerceIn(80, 360)
                val gap = 110
                val totalW = steps.size * stepW + (steps.size - 1) * gap
                val startX = cx - totalW / 2 + stepW / 2
                val baseId = (args.str("id") ?: "flow_${System.currentTimeMillis() % 10000}").removePrefix("#")
                val sb = StringBuilder()
                steps.forEachIndexed { idx, label ->
                    val nodeId = "${baseId}_$idx"
                    val nx = startX + idx * (stepW + gap)
                    if (idx > 0) sb.append("\n")
                    sb.append("${if (idx == 0) timing else ""}#id:$nodeId card at ($nx, $cy) size:($stepW, $stepH) radius:16 shadow:card in 0.45s\n")
                    sb.append("  text \"${escapeQuotes(label)}\" size:26 in 0.3s")
                    if (idx > 0) {
                        sb.append("\nconnect ${baseId}_${idx - 1} to $nodeId arrows:end in 0.35s")
                    }
                }
                sb.toString()
            }
            "dna_strand" -> {
                val bases = args.listVal("items")?.mapNotNull { it?.toString()?.trim()?.uppercase(Locale.US) }?.filter { it.isNotEmpty() }
                    ?: listOf("A", "T", "C", "G", "A", "T")
                val cx = args.floatVal("x")?.toInt() ?: 960
                val cy = args.floatVal("y")?.toInt() ?: 540
                val stepW = 130
                val totalW = bases.size * stepW
                val startX = cx - totalW / 2 + stepW / 2
                val baseId = (args.str("id") ?: "dna_${System.currentTimeMillis() % 10000}").removePrefix("#")
                fun baseColor(b: String) = when (b) {
                    "A" -> "#EF4444"
                    "T", "U" -> "#3B82F6"
                    "C" -> "#10B981"
                    "G" -> "#F59E0B"
                    else -> "#8B5CF6"
                }
                fun complement(b: String) = when (b) {
                    "A" -> "T"
                    "T", "U" -> "A"
                    "C" -> "G"
                    "G" -> "C"
                    else -> "N"
                }
                val sb = StringBuilder()
                bases.forEachIndexed { idx, b ->
                    val comp = complement(b)
                    val bx = startX + idx * stepW
                    val topId = "${baseId}_t$idx"
                    val botId = "${baseId}_b$idx"
                    if (idx > 0) sb.append("\n")
                    sb.append("${if (idx == 0) timing else ""}#id:$topId card at ($bx, ${cy - 95}) size:(96, 76) fill:${baseColor(b)} radius:12 in 0.3s\n")
                    sb.append("  text \"${escapeQuotes(b)}\" size:32 color:#FFFFFF in 0.2s\n")
                    sb.append("#id:$botId card at ($bx, ${cy + 95}) size:(96, 76) fill:${baseColor(comp)} radius:12 in 0.3s\n")
                    sb.append("  text \"${escapeQuotes(comp)}\" size:32 color:#FFFFFF in 0.2s\n")
                    sb.append("connect $topId to $botId arrows:none dashed:true in 0.25s")
                }
                sb.toString()
            }
            "punnett_square" -> {
                val alleles = args.listVal("items")?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }
                    ?: listOf("A", "a", "A", "a")
                val p1a = alleles.getOrElse(0) { "A" }
                val p1b = alleles.getOrElse(1) { "a" }
                val p2a = alleles.getOrElse(2) { "A" }
                val p2b = alleles.getOrElse(3) { "a" }
                val cx = args.floatVal("x")?.toInt() ?: 960
                val cy = args.floatVal("y")?.toInt() ?: 540
                val cell = 150
                val baseId = (args.str("id") ?: "punnett_${System.currentTimeMillis() % 10000}").removePrefix("#")
                fun combine(x: String, y: String): String =
                    if (x.firstOrNull()?.isUpperCase() == true || y.firstOrNull()?.isUpperCase() != true) "$x$y" else "$y$x"
                val sb = StringBuilder()
                sb.append("${timing}text \"${escapeQuotes(p1a)}\" at (${cx - cell / 2}, ${cy - cell - 45}) size:34 in 0.25s\n")
                sb.append("text \"${escapeQuotes(p1b)}\" at (${cx + cell / 2}, ${cy - cell - 45}) size:34 in 0.25s\n")
                sb.append("text \"${escapeQuotes(p2a)}\" at (${cx - cell - 45}, ${cy - cell / 2}) size:34 in 0.25s\n")
                sb.append("text \"${escapeQuotes(p2b)}\" at (${cx - cell - 45}, ${cy + cell / 2}) size:34 in 0.25s\n")
                val cells = listOf(
                    Triple(cx - cell / 2, cy - cell / 2, combine(p1a, p2a)),
                    Triple(cx + cell / 2, cy - cell / 2, combine(p1b, p2a)),
                    Triple(cx - cell / 2, cy + cell / 2, combine(p1a, p2b)),
                    Triple(cx + cell / 2, cy + cell / 2, combine(p1b, p2b))
                )
                cells.forEachIndexed { idx, (gx, gy, geno) ->
                    sb.append("#id:${baseId}_$idx card at ($gx, $gy) size:($cell, $cell) radius:8 in 0.35s\n")
                    sb.append("  text \"${escapeQuotes(geno)}\" size:36 in 0.25s")
                    if (idx < cells.lastIndex) sb.append("\n")
                }
                sb.toString()
            }
            "ph_scale" -> {
                val cx = args.floatVal("x")?.toInt() ?: 960
                val cy = args.floatVal("y")?.toInt() ?: 540
                val totalW = (args.intVal("width") ?: 980).coerceIn(420, 1600)
                val bands = listOf(
                    Triple("0", "#DC2626", "Acidic"),
                    Triple("3", "#F97316", ""),
                    Triple("5", "#EAB308", ""),
                    Triple("7", "#22C55E", "Neutral"),
                    Triple("9", "#06B6D4", ""),
                    Triple("11", "#3B82F6", ""),
                    Triple("14", "#7C3AED", "Basic")
                )
                val bandW = totalW / bands.size
                val startX = cx - totalW / 2 + bandW / 2
                val sb = StringBuilder()
                bands.forEachIndexed { idx, (ph, hex, lbl) ->
                    val bx = startX + idx * bandW
                    if (idx > 0) sb.append("\n")
                    sb.append("${if (idx == 0) timing else ""}shape rect at ($bx, $cy) size:($bandW, 76) fill:$hex color:$hex in 0.25s\n")
                    sb.append("text \"$ph\" at ($bx, ${cy + 62}) size:22 in 0.2s")
                    if (lbl.isNotEmpty()) {
                        sb.append("\ntext \"$lbl\" at ($bx, ${cy - 62}) size:22 in 0.2s")
                    }
                }
                sb.toString()
            }
            "periodic_tile" -> {
                val symbol = args.rawStr("text") ?: "C"
                val name = args.rawStr("title") ?: "Carbon"
                val number = args.rawStr("label") ?: args.rawStr("value") ?: "6"
                val mass = args.rawStr("subtitle") ?: args.rawStr("caption") ?: "12.011"
                val cx = args.floatVal("x")?.toInt() ?: 960
                val cy = args.floatVal("y")?.toInt() ?: 540
                val w = (args.intVal("width") ?: 220).coerceIn(140, 480)
                val h = (args.intVal("height") ?: 250).coerceIn(160, 520)
                val baseId = (args.str("id") ?: "elem_${System.currentTimeMillis() % 10000}").removePrefix("#")
                val accent = args.str("color") ?: "#0284C7"
                buildString {
                    append("${timing}#id:$baseId card at ($cx, $cy) size:($w, $h) color:$accent radius:16 shadow:card in 0.45s\n")
                    append("  text \"${escapeQuotes(number)}\" at (${cx - w / 2 + 28}, ${cy - h / 2 + 32}) size:24 in 0.2s\n")
                    append("  text \"${escapeQuotes(symbol)}\" at ($cx, ${cy - 14}) size:64 color:$accent in 0.3s\n")
                    append("  text \"${escapeQuotes(name)}\" at ($cx, ${cy + 46}) size:24 in 0.25s\n")
                    append("  text \"${escapeQuotes(mass)}\" at ($cx, ${cy + 78}) size:20 in 0.2s")
                }
            }
            "reaction_equation" -> {
                val items = args.listVal("items")?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }
                    ?: listOf("2H₂ + O₂", "Δ", "2H₂O")
                val reactants = items.getOrElse(0) { "A + B" }
                val condition = if (items.size >= 3) items[1] else args.rawStr("label")
                val products = if (items.size >= 3) items[2] else items.getOrElse(1) { "AB" }
                val cx = args.floatVal("x")?.toInt() ?: 960
                val cy = args.floatVal("y")?.toInt() ?: 540
                val baseId = (args.str("id") ?: "rxn_${System.currentTimeMillis() % 10000}").removePrefix("#")
                buildString {
                    append("${timing}#id:${baseId}_r card at (${cx - 300}, $cy) size:(320, 120) radius:16 shadow:card in 0.4s\n")
                    append("  text \"${escapeQuotes(reactants)}\" size:32 in 0.3s\n")
                    append("#id:${baseId}_p card at (${cx + 300}, $cy) size:(320, 120) radius:16 shadow:card in 0.4s\n")
                    append("  text \"${escapeQuotes(products)}\" size:32 in 0.3s\n")
                    append("connect ${baseId}_r to ${baseId}_p")
                    if (!condition.isNullOrBlank()) append(" label:\"${escapeQuotes(condition)}\"")
                    append(" arrows:end in 0.4s")
                }
            }
            "legend" -> {
                val rawItems = args.listVal("items")?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }
                    ?: listOf("Group A:#2563EB", "Group B:#10B981", "Group C:#F59E0B")
                val cx = args.floatVal("x")?.toInt() ?: 1540
                val cy = args.floatVal("y")?.toInt() ?: 340
                val w = (args.intVal("width") ?: 340).coerceIn(200, 720)
                val rowH = 56
                val h = (rawItems.size * rowH + 54).coerceIn(120, 900)
                val topY = cy - h / 2 + 48
                val baseId = (args.str("id") ?: "legend_${System.currentTimeMillis() % 10000}").removePrefix("#")
                val palette = listOf("#2563EB", "#10B981", "#F59E0B", "#EF4444", "#8B5CF6", "#06B6D4")
                val sb = StringBuilder()
                sb.append("${timing}#id:$baseId card at ($cx, $cy) size:($w, $h) radius:16 shadow:card in 0.4s")
                rawItems.forEachIndexed { idx, entry ->
                    val parts = entry.split(":", limit = 2)
                    val label = parts[0].trim()
                    val color = parts.getOrNull(1)?.trim()?.takeIf { it.startsWith("#") } ?: palette[idx % palette.size]
                    val ry = topY + idx * rowH
                    sb.append("\nshape circle at (${cx - w / 2 + 38}, $ry) size:(26, 26) fill:$color color:$color in 0.2s")
                    sb.append("\ntext \"${escapeQuotes(label)}\" at (${cx - w / 2 + 72}, $ry) align:left size:24 in 0.25s")
                }
                sb.toString()
            }
            "chart" -> {
                val chartKind = (args.str("chartKind") ?: args.str("chartType") ?: "bar").lowercase(Locale.US)
                val entriesText = formatChartEntries(args) ?: "A:25, B:55, C:85"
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
                args.rawStr("label")?.takeIf { it.isNotBlank() }?.let { sb.append(" label:\"${escapeQuotes(it)}\"") }
                args.str("style")?.let { sb.append(" style:${it.trim()}") }
                args.str("route")?.let { sb.append(" route:${it.trim()}") }
                args.str("arrows")?.let { sb.append(" arrows:${it.trim()}") }
                args.str("head")?.let { sb.append(" head:${it.trim()}") }
                args.boolVal("dashed")?.let { sb.append(" dashed:$it") }
                args.boolVal("flow")?.let { sb.append(" flow:$it") }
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
                args.floatVal("tiltX")?.let { sb.append(" tilt_x:${String.format(Locale.US, "%.1f", it)}") }
                args.floatVal("tiltY")?.let { sb.append(" tilt_y:${String.format(Locale.US, "%.1f", it)}") }
                args.floatVal("roll")?.let { sb.append(" roll:${String.format(Locale.US, "%.1f", it)}") }
                args.boolVal("drift")?.let { sb.append(" drift:$it") }
                sb.append(" in ${dur ?: "0.8s"}")
                args.str("ease")?.let { sb.append(" ease:${it.trim()}") }
                sb.toString()
            }
            "erase" -> {
                val target = args.str("target") ?: "all"
                val sfx = args.str("sfx")?.let { " sfx:${it.trim()}" } ?: ""
                val vol = (args.floatVal("sfxVolume") ?: args.floatVal("sfx_volume") ?: args.floatVal("volume") ?: args.floatVal("gain"))?.let {
                    " volume:${String.format(Locale.US, "%.2f", it.coerceIn(0f, 2f))}"
                } ?: ""
                "${timing}erase $target$sfx$vol in ${dur ?: "0.6s"}"
            }
            "sfx" -> {
                val sound = args.str("sfx") ?: args.str("sound") ?: "chime"
                val vol = (args.floatVal("sfxVolume") ?: args.floatVal("sfx_volume") ?: args.floatVal("volume") ?: args.floatVal("gain"))?.let {
                    " volume:${String.format(Locale.US, "%.2f", it.coerceIn(0f, 2f))}"
                } ?: ""
                "${timing}sfx $sound$vol"
            }
            "wait" -> "wait ${dur ?: "0.5s"}"
            "transition" -> {
                val style = args.str("style") ?: args.str("transition") ?: "wipe_left"
                val sfx = args.str("sfx")?.let { " sfx:$it" } ?: ""
                val vol = (args.floatVal("sfxVolume") ?: args.floatVal("sfx_volume") ?: args.floatVal("volume") ?: args.floatVal("gain"))?.let {
                    " volume:${String.format(Locale.US, "%.2f", it.coerceIn(0f, 2f))}"
                } ?: ""
                "transition $style$sfx$vol in ${dur ?: "0.5s"}"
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
        fun recompile(s: String): TimelineOp =
            DslCompiler.compile(s).ops.firstOrNull { it.opId == op.opId } ?: op

        fun patchSpan(transform: (String) -> String) {
            val freshOp = recompile(current)
            val span = freshOp.sourceSpan
            if (span.startOffset in 0..current.length && span.endOffset in span.startOffset..current.length) {
                val line = current.substring(span.startOffset, span.endOffset)
                val updated = transform(line)
                if (updated != line) {
                    current = current.substring(0, span.startOffset) + updated + current.substring(span.endOffset)
                }
            }
        }

        // 1. Timing prefix (e.g. "+0.3s", "@1.5s", "->", or "sequential"/"none" to clear)
        args.str("timing")?.let { rawTiming ->
            patchSpan { line ->
                val stripped = line.replace(Regex("^(?:->|[+@]\\d+(?:\\.\\d+)?(?:ms|s))\\s*"), "")
                val t = rawTiming.trim()
                if (t.isEmpty() || t.equals("sequential", true) || t.equals("none", true)) {
                    stripped
                } else {
                    "$t $stripped"
                }
            }
        }

        // 2. Position (x, y) — supports partial x or y, and maps camera to pan:(x, y)
        val reqX = args.floatVal("x")
        val reqY = args.floatVal("y")
        if (reqX != null || reqY != null) {
            val freshOp = recompile(current)
            if (freshOp.payload is OpPayload.Camera) {
                val nx = (reqX ?: freshOp.bounds.cx).roundToInt()
                val ny = (reqY ?: freshOp.bounds.cy).roundToInt()
                patchSpan { line ->
                    val panRegex = Regex("\\bpan:\\([^)]*\\)", RegexOption.IGNORE_CASE)
                    val targetRegex = Regex("\\bto\\s+[A-Za-z0-9_.-]+(?:\\.[A-Za-z0-9_.-]+(?:\\[\\d+\\])?)?", RegexOption.IGNORE_CASE)
                    when {
                        panRegex.containsMatchIn(line) -> panRegex.replaceFirst(line, "pan:($nx, $ny)")
                        targetRegex.containsMatchIn(line) -> targetRegex.replaceFirst(line, "pan:($nx, $ny)")
                        else -> insertBeforeInClause(line, "pan:($nx, $ny)")
                    }
                }
            } else if (freshOp.payload !is OpPayload.Callout &&
                freshOp.payload !is OpPayload.Connect &&
                freshOp.payload !is OpPayload.Erase
            ) {
                val nx = reqX ?: freshOp.bounds.cx
                val ny = reqY ?: freshOp.bounds.cy
                current = DslCompiler.patchPositionInScript(current, freshOp, nx, ny)
            }
        }

        // 3. Asset / structural updates
        val currentPayload = recompile(current).payload
        if (currentPayload is OpPayload.DrawSvg || currentPayload is OpPayload.DrawImage) {
            val newAssetToken = when {
                args.str("icon") != null -> "icon:${args.str("icon")!!.trim()}"
                args.str("shape") != null -> "shape:${args.str("shape")!!.trim()}"
                args.str("svg") != null -> "svg:\"${escapeQuotes(args.str("svg")!!.trim())}\""
                args.str("image") != null -> "img:\"${escapeQuotes(args.str("image")!!.trim())}\""
                else -> null
            }
            if (newAssetToken != null) {
                patchSpan { line ->
                    val regex = Regex("\\bdraw\\s+(?:icon|svg|shape|img|image|photo):(?:\"(?:[^\"\\\\]|\\\\.)*\"|\\S+)", RegexOption.IGNORE_CASE)
                    regex.replaceFirst(line, Regex.escapeReplacement("draw $newAssetToken"))
                }
            }
        }

        if (currentPayload is OpPayload.Chart) {
            (args.str("chartKind") ?: args.str("chartType"))?.let { ck ->
                patchSpan { line ->
                    Regex("\\bchart\\s+\\S+", RegexOption.IGNORE_CASE)
                        .replaceFirst(line, Regex.escapeReplacement("chart ${ck.trim().lowercase(Locale.US)}"))
                }
            }
            formatChartEntries(args)?.let { entriesText ->
                patchSpan { line ->
                    Regex("\\[[^\\]]*\\]")
                        .replaceFirst(line, Regex.escapeReplacement("[$entriesText]"))
                }
            }
        }

        if (currentPayload is OpPayload.Counter) {
            val newFrom = args.floatVal("from")
            val newTo = args.floatVal("to")
            if (newFrom != null || newTo != null) {
                val f = newFrom ?: currentPayload.fromValue
                val t = newTo ?: currentPayload.toValue
                patchSpan { line ->
                    val regex = Regex("\\bcounter\\s+[-+]?\\d+(?:\\.\\d+)?(?:\\s+to\\s+[-+]?\\d+(?:\\.\\d+)?)?", RegexOption.IGNORE_CASE)
                    regex.replaceFirst(line, "counter ${fmtNum(f)} to ${fmtNum(t)}")
                }
            }
        }

        args.str("target")?.let { rawTarget ->
            val t = rawTarget.trim()
            if (t.isNotEmpty()) {
                when (recompile(current).payload) {
                    is OpPayload.Callout -> patchSpan { line ->
                        Regex("\\bto\\s+[A-Za-z0-9_.-]+(?:\\.[A-Za-z0-9_.-]+(?:\\[\\d+\\])?)?", RegexOption.IGNORE_CASE)
                            .replaceFirst(line, Regex.escapeReplacement("to $t"))
                    }
                    is OpPayload.Erase -> patchSpan { line ->
                        Regex("\\berase\\s+(?:all|[A-Za-z0-9_.-]+(?:\\.[A-Za-z0-9_.-]+(?:\\[\\d+\\])?)?)", RegexOption.IGNORE_CASE)
                            .replaceFirst(line, Regex.escapeReplacement("erase $t"))
                    }
                    is OpPayload.Camera -> patchSpan { line ->
                        val targetRegex = Regex("\\bto\\s+[A-Za-z0-9_.-]+(?:\\.[A-Za-z0-9_.-]+(?:\\[\\d+\\])?)?", RegexOption.IGNORE_CASE)
                        val panRegex = Regex("\\bpan:\\([^)]*\\)", RegexOption.IGNORE_CASE)
                        when {
                            targetRegex.containsMatchIn(line) -> targetRegex.replaceFirst(line, Regex.escapeReplacement("to $t"))
                            panRegex.containsMatchIn(line) -> panRegex.replaceFirst(line, Regex.escapeReplacement("to $t"))
                            else -> insertBeforeInClause(line, "to $t")
                        }
                    }
                    else -> Unit
                }
            }
        }

        val newFromT = args.str("fromTarget")
        val newToT = args.str("toTarget")
        if ((newFromT != null || newToT != null) && recompile(current).payload is OpPayload.Connect) {
            patchSpan { line ->
                val regex = Regex("\\bconnect\\s+(\\S+)\\s+to\\s+(\\S+)", RegexOption.IGNORE_CASE)
                val match = regex.find(line)
                if (match != null) {
                    val f = newFromT?.trim()?.takeIf { it.isNotEmpty() } ?: match.groupValues[1]
                    val t = newToT?.trim()?.takeIf { it.isNotEmpty() } ?: match.groupValues[2]
                    regex.replaceFirst(line, Regex.escapeReplacement("connect $f to $t"))
                } else {
                    line
                }
            }
        }

        // 4. Text / caption / label update (safe across draw svg:"..." and counter prefix/suffix)
        val newText = args.rawStr("text") ?: args.rawStr("content") ?: args.rawStr("label")
        if (newText != null) {
            val escapedQuoted = "\"${escapeQuotes(newText)}\""
            when (recompile(current).payload) {
                is OpPayload.Text -> patchSpan { line ->
                    val r = Regex("(\\btext\\s+)\"(?:[^\"\\\\]|\\\\.)*\"", RegexOption.IGNORE_CASE)
                    val m = r.find(line)
                    if (m != null) {
                        line.substring(0, m.range.first) + m.groupValues[1] + escapedQuoted + line.substring(m.range.last + 1)
                    } else line
                }
                is OpPayload.Callout -> patchSpan { line ->
                    val r = Regex("(\\bcallout\\s+)\"(?:[^\"\\\\]|\\\\.)*\"", RegexOption.IGNORE_CASE)
                    val m = r.find(line)
                    if (m != null) {
                        line.substring(0, m.range.first) + m.groupValues[1] + escapedQuoted + line.substring(m.range.last + 1)
                    } else line
                }
                is OpPayload.DrawSvg, is OpPayload.DrawImage -> patchSpan { line ->
                    val r = Regex("(\\bdraw\\s+(?:icon|svg|shape|img|image|photo):(?:\"(?:[^\"\\\\]|\\\\.)*\"|\\S+))(\\s+\"(?:[^\"\\\\]|\\\\.)*\")?", RegexOption.IGNORE_CASE)
                    val m = r.find(line)
                    if (m != null) {
                        val replacement = if (newText.isEmpty()) m.groupValues[1] else "${m.groupValues[1]} $escapedQuoted"
                        line.substring(0, m.range.first) + replacement + line.substring(m.range.last + 1)
                    } else line
                }
                is OpPayload.Counter -> patchSpan { line ->
                    val r = Regex("(\\bcounter\\s+[-+]?\\d+(?:\\.\\d+)?(?:\\s+to\\s+[-+]?\\d+(?:\\.\\d+)?)?)(\\s+\"(?:[^\"\\\\]|\\\\.)*\")?", RegexOption.IGNORE_CASE)
                    val m = r.find(line)
                    if (m != null) {
                        val replacement = if (newText.isEmpty()) m.groupValues[1] else "${m.groupValues[1]} $escapedQuoted"
                        line.substring(0, m.range.first) + replacement + line.substring(m.range.last + 1)
                    } else line
                }
                else -> Unit
            }
        }

        // 5. Duration & prop:value attributes
        args.floatVal("durationSec")?.let { dur ->
            current = DslCompiler.patchDurationInScript(current, recompile(current), dur)
        }
        args.str("color")?.let { col ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "color", ensureHashColor(col))
        }
        args.str("accent")?.let { acc ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "accent", ensureHashColor(acc))
        }
        args.str("bg")?.let { bg ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "bg", ensureHashColor(bg))
        }
        args.floatVal("scale")?.let { sc ->
            current = DslCompiler.patchPropertyInScript(
                current,
                recompile(current),
                "scale",
                String.format(Locale.US, "%.2f", sc.coerceIn(0.2f, 5f))
            )
        }
        args.intVal("size")?.let { sz ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "size", sz.toString())
        }
        val reqW = args.intVal("width")
        val reqH = args.intVal("height")
        if (reqW != null || reqH != null) {
            val freshOp = recompile(current)
            when (freshOp.payload) {
                is OpPayload.Text -> if (reqW != null) {
                    current = DslCompiler.patchPropertyInScript(current, freshOp, "width", reqW.coerceIn(120, 3600).toString())
                }
                is OpPayload.Chart -> {
                    val w = (reqW ?: freshOp.bounds.width.roundToInt()).coerceIn(220, 1800)
                    val h = (reqH ?: freshOp.bounds.height.roundToInt()).coerceIn(180, 1600)
                    current = DslCompiler.patchPropertyInScript(current, freshOp, "size", "($w, $h)")
                }
                is OpPayload.DrawSvg, is OpPayload.DrawImage -> if (reqW != null && reqH != null) {
                    current = DslCompiler.patchPropertyInScript(
                        current,
                        freshOp,
                        "size",
                        "(${reqW.coerceIn(48, 3600)}, ${reqH.coerceIn(48, 3600)})"
                    )
                }
                else -> Unit
            }
        }
        args.str("hand")?.let { h ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "hand", h.trim())
        }
        args.str("style")?.let { st ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "style", st.trim())
        }
        args.str("align")?.let { al ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "align", al.trim())
        }
        args.str("ease")?.let { ea ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "ease", ea.trim())
        }
        args.str("sfx")?.let { sfx ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "sfx", sfx.trim())
        }
        (args.floatVal("sfxVolume") ?: args.floatVal("sfx_volume") ?: args.floatVal("volume") ?: args.floatVal("gain"))?.let { vol ->
            current = DslCompiler.patchPropertyInScript(
                current,
                recompile(current),
                "volume",
                String.format(Locale.US, "%.2f", vol.coerceIn(0f, 2f))
            )
        }
        args.str("outline")?.let { ol ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "outline", ol.trim())
        }
        args.str("order")?.let { ord ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "order", ord.trim())
        }
        args.floatVal("stroke")?.let { st ->
            current = DslCompiler.patchPropertyInScript(
                current,
                recompile(current),
                "stroke",
                String.format(Locale.US, "%.1f", st.coerceIn(1f, 32f))
            )
        }
        args.floatVal("radius")?.let { rad ->
            current = DslCompiler.patchPropertyInScript(
                current,
                recompile(current),
                "radius",
                rad.toInt().coerceIn(0, 80).toString()
            )
        }
        args.boolVal("dashed")?.let { d ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "dashed", d.toString())
        }
        args.floatVal("zoom")?.let { z ->
            current = DslCompiler.patchPropertyInScript(
                current,
                recompile(current),
                "zoom",
                String.format(Locale.US, "%.2f", z.coerceIn(0.4f, 4.0f))
            )
        }
        args.intVal("decimals")?.let { dec ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "decimals", dec.coerceIn(0, 4).toString())
        }
        args.rawStr("prefix")?.let { p ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "prefix", "\"${escapeQuotes(p)}\"")
        }
        args.rawStr("suffix")?.let { s ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "suffix", "\"${escapeQuotes(s)}\"")
        }
        args.rawStr("title")?.let { t ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "title", "\"${escapeQuotes(t)}\"")
        }
        args.str("material")?.let { m ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "material", m.trim())
        }
        args.str("shadow")?.let { sh ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "shadow", sh.trim())
        }
        args.floatVal("tilt")?.let { t ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "tilt", String.format(Locale.US, "%.1f", t))
        }
        args.floatVal("glow")?.let { g ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "glow", String.format(Locale.US, "%.2f", g.coerceIn(0f, 1f)))
        }
        args.floatVal("opacity")?.let { opVal ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "opacity", String.format(Locale.US, "%.2f", opVal.coerceIn(0f, 1f)))
        }
        args.str("fill")?.let { f ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "fill", ensureHashColor(f))
        }
        args.str("border")?.let { b ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "border", ensureHashColor(b))
        }
        args.str("route")?.let { r ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "route", r.trim())
        }
        args.str("arrows")?.let { a ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "arrows", a.trim())
        }
        args.str("head")?.let { h ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "head", h.trim())
        }
        args.floatVal("tiltX")?.let { tx ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "tilt_x", String.format(Locale.US, "%.1f", tx))
        }
        args.floatVal("tiltY")?.let { ty ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "tilt_y", String.format(Locale.US, "%.1f", ty))
        }
        args.floatVal("roll")?.let { r ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "roll", String.format(Locale.US, "%.1f", r))
        }
        args.boolVal("drift")?.let { d ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "drift", d.toString())
        }
        args.boolVal("halo")?.let { h ->
            current = DslCompiler.patchPropertyInScript(current, recompile(current), "halo", h.toString())
        }
        val reqOx = args.intVal("offsetX")
        val reqOy = args.intVal("offsetY")
        if ((reqOx != null || reqOy != null) && recompile(current).payload is OpPayload.Callout) {
            val freshOp = recompile(current)
            val span = freshOp.sourceSpan
            val line = if (span.startOffset in 0..current.length && span.endOffset in span.startOffset..current.length) {
                current.substring(span.startOffset, span.endOffset)
            } else ""
            val curOffsetMatch = Regex("\\boffset:\\(\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*\\)", RegexOption.IGNORE_CASE).find(line)
            val ox = reqOx ?: curOffsetMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            val oy = reqOy ?: curOffsetMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
            current = DslCompiler.patchPropertyInScript(current, freshOp, "offset", "($ox, $oy)")
        }

        return current
    }

    private fun formatChartEntries(args: Map<String, Any?>): String? {
        val entriesList = args.listVal("entries") ?: args.listVal("data")
        if (entriesList != null) {
            return entriesList.mapNotNull { item ->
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
        }
        return args.str("entries") ?: args.str("data")
    }

    private fun insertBeforeInClause(line: String, token: String): String {
        val inMatch = Regex("\\s+in\\s+\\d+(?:\\.\\d+)?(?:ms|s)\\b", RegexOption.IGNORE_CASE).find(line)
        return if (inMatch != null) {
            line.substring(0, inMatch.range.first) + " $token" + line.substring(inMatch.range.first)
        } else {
            "$line $token"
        }
    }

    private fun fmtNum(v: Float): String =
        if (v % 1f == 0f) v.toInt().toString() else String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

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
