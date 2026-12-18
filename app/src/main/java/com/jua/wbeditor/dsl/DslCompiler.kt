package com.jua.wbeditor.dsl

import kotlin.math.max
import kotlin.math.roundToInt

data class ThemeDefaults(
    val bgArgb: Int,
    val inkArgb: Int,
    val accentArgb: Int,
    val secondaryArgb: Int
)

object DslCompiler {

    fun compile(
        source: String,
        defaultCursorOverride: CursorStyle? = null,
        voiceDurationProvider: VoiceDurationProvider = DeterministicVoiceEstimator,
        defaultOverrideSource: String? = null
    ): CompiledTimeline {
        val (tokens, lexDiagnostics) = DslLexer.tokenize(source)
        val (ast, parseDiagnostics) = DslParser(tokens, lexDiagnostics).parse()
        val diagnostics = parseDiagnostics.toMutableList()

        val defaultOverrideSpec = if (!defaultOverrideSource.isNullOrBlank()) {
            OverrideScriptHelper.parseOverrideOnly(defaultOverrideSource).spec
        } else {
            OverrideSpec()
        }
        val scriptOverrideSpec = OverrideScriptHelper.fromAstList(ast.overrides, diagnostics)
        val overrideSpec = defaultOverrideSpec.merge(scriptOverrideSpec)

        val logicalW = ast.canvasWidth
        val logicalH = ast.canvasHeight
        val effectiveThemeName = overrideSpec.themeName ?: ast.themeName
        val effectiveFontName = overrideSpec.fontName ?: ast.fontName
        val theme = resolveTheme(effectiveThemeName)
        val scriptDefaultHand = overrideSpec.hand ?: ast.defaultHand ?: defaultCursorOverride ?: CursorStyle.MARKER
        val effectiveOverrideSfx = overrideSpec.sfx?.takeIf { it != SfxKind.AUTO }
        val scriptDefaultSfx = ast.defaultSfx?.takeIf { it != SfxKind.AUTO }
        val effectiveSpeed = (overrideSpec.speed?.apply(1.0f) ?: 1.0f).coerceIn(0.15f, 8.0f)
        val motionScale = (overrideSpec.movement?.apply(1.0f) ?: 1.0f).coerceIn(0f, 3.5f)

        fun applyDurationConstraint(rawNs: Long, minNs: Long = 100_000_000L): Long {
            if (rawNs <= 0L) return 0L
            if (effectiveSpeed == 1.0f && overrideSpec.durationSec == null) {
                return rawNs.coerceAtLeast(minNs)
            }
            var sec = (rawNs / 1_000_000_000.0) / effectiveSpeed
            overrideSpec.durationSec?.let { constraint ->
                sec = constraint.apply(sec.toFloat()).toDouble()
            }
            return (sec * 1_000_000_000.0).toLong().coerceAtLeast(minNs)
        }

        val scenesIr = mutableListOf<SceneIR>()
        val ops = mutableListOf<TimelineOp>()
        val authoredOps = mutableListOf<TimelineOp>()
        val sfxEvents = mutableListOf<SfxEvent>()
        val anchors = mutableMapOf<String, AnchorBounds>()
        val opsById = mutableMapOf<String, TimelineOp>()
        val calloutTargets = mutableMapOf<String, Pair<TargetRef, Boolean>>()
        val connectTargets = mutableMapOf<String, Pair<TargetRef, TargetRef>>()

        var timelineCursorNs = 0L
        var opCounter = 0
        var hasEstimatedVoice = false

        val sceneList = if (ast.scenes.isEmpty()) {
            listOf(SceneAst(id = "scene_1", line = 1, props = emptyMap(), statements = emptyList()))
        } else {
            ast.scenes
        }

        val seenSceneIds = mutableSetOf<String>()

        sceneList.forEachIndexed { sceneIndex, scene ->
            if (!seenSceneIds.add(scene.id)) {
                diagnostics.add(
                    Diagnostic(
                        line = scene.line,
                        colStart = 1,
                        colEnd = scene.id.length + 7,
                        message = "Duplicate scene ID '${scene.id}'",
                        hint = "Use a unique @scene id for each scene",
                        severity = DiagnosticSeverity.ERROR,
                        code = "DUPLICATE_SCENE_ID",
                        suggestedFix = "Rename '@scene ${scene.id}' to a unique identifier"
                    )
                )
            }
            val sceneStartNs = timelineCursorNs
            val sceneOpsStartIdx = ops.size
            val bgColor = overrideSpec.bgColorArgb ?: parseColorValidated(scene.props["bg"], theme.bgArgb, scene.line, diagnostics)
            val sceneHand = overrideSpec.hand ?: scene.props["hand"]?.let { CursorStyle.fromDsl(it) } ?: scriptDefaultHand
            val sceneSfx = scene.props["sfx"]?.let { SfxKind.fromDsl(it) }?.takeIf { it != SfxKind.AUTO }
            val sceneSfxVolume = parseVolumeGain(scene.props["sfx_volume"] ?: scene.props["sfx_gain"] ?: scene.props["volume"] ?: scene.props["gain"])
            val sceneWriteVolume = parseVolumeGain(scene.props["write_volume"] ?: scene.props["scribble_volume"] ?: scene.props["write_gain"] ?: scene.props["scribble_gain"])
            val sceneTransitionVolume = parseVolumeGain(scene.props["transition_volume"] ?: scene.props["transition_gain"])
            val sceneCameraVolume = parseVolumeGain(scene.props["camera_volume"] ?: scene.props["camera_gain"])
            val sceneEraseVolume = parseVolumeGain(scene.props["erase_volume"] ?: scene.props["erase_gain"])

            fun resolveEffectiveSfx(cmdSfx: SfxKind): SfxKind =
                effectiveOverrideSfx
                    ?: cmdSfx.takeIf { it != SfxKind.AUTO }
                    ?: sceneSfx
                    ?: scriptDefaultSfx
                    ?: SfxKind.AUTO

            fun cmdVolumeProp(props: Map<String, String>): Float? =
                parseVolumeGain(props["sfx_volume"] ?: props["sfx_gain"] ?: props["volume"] ?: props["gain"])

            fun emitSfx(
                timeNs: Long,
                kind: SfxKind,
                durationNs: Long,
                defaultGain: Float,
                cmdVolume: Float? = null,
                categoryOverride: NumericConstraint? = null,
                sceneCategoryVolume: Float? = null,
                customPath: String? = null
            ) {
                if (kind == SfxKind.NONE || kind == SfxKind.AUTO) return
                val effectiveCatOverride = categoryOverride ?: when (kind) {
                    SfxKind.SCRIBBLE, SfxKind.TICK -> overrideSpec.writeVolume
                    SfxKind.ERASE -> overrideSpec.eraseVolume
                    else -> null
                }
                val effectiveSceneCat = sceneCategoryVolume ?: when (kind) {
                    SfxKind.SCRIBBLE, SfxKind.TICK -> sceneWriteVolume
                    SfxKind.ERASE -> sceneEraseVolume
                    else -> null
                }
                val base = cmdVolume ?: effectiveSceneCat ?: sceneSfxVolume ?: defaultGain
                val finalGain = ((effectiveCatOverride ?: overrideSpec.sfxVolume)?.apply(base) ?: base).coerceIn(0f, 2.0f)
                if (finalGain > 0.001f) {
                    sfxEvents.add(SfxEvent(timeNs, kind, durationNs, gain = finalGain, customPath = customPath))
                }
            }
            val voiceText = scene.props["voice"]?.takeIf { it.isNotBlank() }
            val voiceFile = scene.props["voice_file"]?.takeIf { it.isNotBlank() }
            val musicPath = scene.props["music"]?.takeIf { it.isNotBlank() }
            val sceneMusicVolume = parseVolumeGain(scene.props["music_volume"] ?: scene.props["music_gain"]) ?: 0.34f
            val sceneVoiceVolume = parseVolumeGain(scene.props["voice_volume"] ?: scene.props["voice_gain"]) ?: 1.0f
            val isNotebookTheme = effectiveThemeName == "notebook_paper" || effectiveThemeName == "notebook_dark"
            val scenePattern = BoardPattern.fromDslOrNull(scene.props["pattern"])
                ?: when (effectiveThemeName) {
                    "notebook_paper", "notebook_dark" -> BoardPattern.DOTS_DENSE
                    "blueprint" -> BoardPattern.CROSSHAIR
                    "chalkboard", "kraft_paper", "midnight_oled" -> BoardPattern.NONE
                    "cyber_neon" -> BoardPattern.GRID
                    else -> BoardPattern.DOTS_SUBTLE
                }
            val sceneGrain = scene.props["grain"]?.toFloatOrNull()?.coerceIn(0f, 1f)
                ?: when (effectiveThemeName) {
                    "notebook_paper", "kraft_paper" -> 0.38f
                    "notebook_dark", "chalkboard" -> 0.32f
                    else -> 0f
                }
            val sceneVignette = scene.props["vignette"]?.toFloatOrNull()?.coerceIn(0f, 1f)
                ?: when (effectiveThemeName) {
                    "notebook_paper", "kraft_paper" -> 0.14f
                    "notebook_dark", "chalkboard", "blueprint" -> 0.24f
                    else -> 0f
                }

            var sceneLocalCursorNs = 0L
            var prevLocalStartNs = 0L
            var transitionKind = TransitionKind.NONE
            var transitionDurationNs = 0L
            var zCounter = 1

            fun computeStartLocal(timing: TimingPrefix): Long = when (timing) {
                is TimingPrefix.Sequential -> sceneLocalCursorNs
                is TimingPrefix.ParallelOffset -> if (effectiveSpeed == 1.0f) {
                    (prevLocalStartNs + timing.offsetNs).coerceAtLeast(0L)
                } else {
                    (prevLocalStartNs + (timing.offsetNs / effectiveSpeed).toLong()).coerceAtLeast(0L)
                }
                is TimingPrefix.Absolute -> if (effectiveSpeed == 1.0f) {
                    timing.timeNs.coerceAtLeast(0L)
                } else {
                    (timing.timeNs / effectiveSpeed).toLong().coerceAtLeast(0L)
                }
            }

            fun emitOp(
                stmt: StatementAst,
                cmd: CommandAst,
                slotBounds: AnchorBounds? = null,
                explicitTimingStart: Long? = null,
                parentId: String? = null
            ) {
                stmt.idTag?.let { tag ->
                    if (opsById.containsKey(tag)) {
                        diagnostics.add(
                            Diagnostic(
                                line = stmt.line,
                                colStart = 1,
                                colEnd = tag.length + 4,
                                message = "Duplicate element ID '#id:$tag'",
                                hint = "Each #id in a script must be unique",
                                severity = DiagnosticSeverity.ERROR,
                                code = "DUPLICATE_ELEMENT_ID",
                                suggestedFix = "Change '#id:$tag' to a unique ID"
                            )
                        )
                    }
                }
                val localStart = explicitTimingStart ?: computeStartLocal(stmt.timing)
                val absStart = sceneStartNs + localStart

                when (cmd) {
                    is CommandAst.Wait -> {
                        val waitDur = applyDurationConstraint(cmd.durationNs, minNs = 50_000_000L)
                        val endLocal = localStart + waitDur
                        prevLocalStartNs = localStart
                        sceneLocalCursorNs = max(sceneLocalCursorNs, endLocal)
                    }
                    is CommandAst.Transition -> {
                        transitionKind = cmd.kind
                        val transDur = applyDurationConstraint(cmd.durationNs, minNs = 80_000_000L)
                        transitionDurationNs = transDur
                        val effectiveSfx = resolveEffectiveSfx(cmd.sfx)
                        if (cmd.kind != TransitionKind.NONE && effectiveSfx != SfxKind.NONE) {
                            val chosenSfx = if (effectiveSfx == SfxKind.AUTO) SfxKind.WHOOSH else effectiveSfx
                            val sceneEndGuess = sceneStartNs + max(sceneLocalCursorNs, localStart + transDur)
                            val transStart = (sceneEndGuess - transDur).coerceAtLeast(sceneStartNs)
                            emitSfx(
                                transStart,
                                chosenSfx,
                                transDur.coerceIn(180_000_000L, 650_000_000L),
                                defaultGain = 0.78f,
                                cmdVolume = cmd.volume,
                                categoryOverride = overrideSpec.transitionVolume,
                                sceneCategoryVolume = sceneTransitionVolume
                            )
                        }
                        prevLocalStartNs = localStart
                        sceneLocalCursorNs = max(sceneLocalCursorNs, localStart + transDur)
                    }
                    is CommandAst.Sfx -> {
                        val chosen = resolveEffectiveSfx(cmd.kind)
                        emitSfx(
                            absStart,
                            chosen,
                            380_000_000L,
                            defaultGain = 0.85f,
                            cmdVolume = cmd.volume,
                            customPath = if (chosen == SfxKind.CUSTOM) cmd.customPath else null
                        )
                    }
                    is CommandAst.LayoutBlock -> {
                        val gap = cmd.props["gap"]?.toFloatOrNull() ?: 48f
                        val margin = cmd.props["margin"]?.toFloatOrNull() ?: 110f
                        val count = cmd.items.size.coerceAtLeast(1)
                        val (cols, rows) = when (cmd.kind) {
                            LayoutKind.ROW -> count to 1
                            LayoutKind.COL -> 1 to count
                            LayoutKind.GRID -> cmd.cols to cmd.rows
                        }
                        val availW = (logicalW - margin * 2f).coerceAtLeast(200f)
                        val availH = (logicalH - margin * 2f).coerceAtLeast(200f)
                        val cellW = ((availW - gap * (cols - 1)) / cols).coerceAtLeast(80f)
                        val cellH = ((availH - gap * (rows - 1)) / rows).coerceAtLeast(80f)

                        cmd.items.forEachIndexed { idx, item ->
                            val r = idx / cols
                            val c = idx % cols
                            val cx = margin + c * (cellW + gap) + cellW / 2f
                            val cy = margin + r * (cellH + gap) + cellH / 2f
                            val bounds = AnchorBounds(cx, cy, cellW * 0.85f, cellH * 0.85f)
                            val itemStart = if (idx == 0) localStart else when (item.timing) {
                                is TimingPrefix.ParallelOffset -> (prevLocalStartNs + (item.timing.offsetNs / effectiveSpeed).toLong()).coerceAtLeast(0L)
                                is TimingPrefix.Absolute -> (item.timing.timeNs / effectiveSpeed).toLong()
                                is TimingPrefix.Sequential -> sceneLocalCursorNs
                            }
                            emitOp(item, item.command, bounds, itemStart)
                        }
                    }
                    is CommandAst.Card -> {
                        val opId = stmt.idTag ?: "card_${++opCounter}"
                        val (cx, cy) = resolvePoint(
                            cmd.position,
                            logicalW,
                            logicalH,
                            slotBounds?.cx ?: (logicalW * 0.5f),
                            slotBounds?.cy ?: (logicalH * 0.5f)
                        )
                        val sizePair = parseSizePair(cmd.props["size"])
                        val w = (sizePair?.first ?: slotBounds?.width ?: 520f).coerceIn(140f, 3840f)
                        val h = (sizePair?.second ?: slotBounds?.height ?: 320f).coerceIn(100f, 2160f)
                        val bounds = AnchorBounds(cx, cy, w, h)
                        anchors[opId] = bounds

                        val dur = applyDurationConstraint(cmd.durationNs, minNs = 100_000_000L)
                        val title = cmd.props["title"]?.takeIf { it.isNotBlank() }
                        val isDarkTheme = effectiveThemeName in listOf("notebook_dark", "dark_slate", "chalkboard", "blueprint", "midnight_oled", "cyber_neon")
                        val isTransparent = cmd.props["transparent"]?.equals("true", ignoreCase = true) == true
                        val defaultFill = if (isTransparent) 0x00000000 else if (isDarkTheme) 0xFF1E293B.toInt() else 0xFFFBF8F1.toInt()
                        val fillArgb = if (isTransparent) 0x00000000 else parseColorOrDefault(cmd.props["fill"] ?: cmd.props["bg"], defaultFill)
                        val borderArgb = if (isTransparent) 0x00000000 else (overrideSpec.colorArgb ?: parseColorOrDefault(cmd.props["border"] ?: cmd.props["color"], theme.accentArgb))
                        val titleColorArgb = parseColorOrDefault(cmd.props["title_color"], if (isTransparent) theme.inkArgb else borderArgb)
                        val radius = cmd.props["radius"]?.toFloatOrNull()?.coerceIn(0f, 100f) ?: 22f
                        val borderW = if (isTransparent) 0f else (cmd.props["stroke"]?.toFloatOrNull()?.coerceIn(0f, 16f) ?: 2.5f)
                        val headerDivider = cmd.props["divider"]?.equals("true", ignoreCase = true) == true
                        val hand = overrideSpec.hand ?: cmd.props["hand"]?.let { CursorStyle.fromDsl(it) } ?: CursorStyle.NONE
                        val easing = overrideSpec.easing ?: EasingType.fromDsl(cmd.props["ease"])
                        val sfxProp = resolveEffectiveSfx(SfxKind.fromDsl(cmd.props["sfx"]))
                        val rawVs = parseVisualStyle(cmd.props)
                        val cardVs = if (isTransparent || cmd.props.containsKey("shadow")) rawVs else rawVs.copy(shadow = ShadowStyle.CARD)

                        val cardOp = TimelineOp(
                            opId = opId,
                            sceneIndex = sceneIndex,
                            startNs = absStart,
                            endNs = absStart + dur,
                            zIndex = zCounter++,
                            easing = easing,
                            bounds = bounds,
                            line = stmt.line,
                            sourceSpan = stmt.lineSpan,
                            positionSpan = cmd.position?.span ?: cmd.atKeywordSpan,
                            hasExplicitPosition = cmd.position != null,
                            payload = OpPayload.Card(
                                title = title,
                                fillArgb = fillArgb,
                                borderArgb = borderArgb,
                                titleColorArgb = titleColorArgb,
                                cornerRadius = radius,
                                borderWidth = borderW,
                                headerDivider = headerDivider,
                                hand = hand
                            ),
                            visualStyle = cardVs,
                            parentId = parentId
                        )
                        ops.add(cardOp)
                        opsById[opId] = cardOp
                        emitSfx(absStart, sfxProp, 280_000_000L, defaultGain = 0.65f, cmdVolume = cmdVolumeProp(cmd.props))
                        prevLocalStartNs = localStart
                        sceneLocalCursorNs = max(sceneLocalCursorNs, localStart + dur)

                        if (cmd.items.isNotEmpty()) {
                            val pad = cmd.props["padding"]?.toFloatOrNull()?.coerceIn(8f, 120f) ?: 28f
                            val gap = cmd.props["gap"]?.toFloatOrNull()?.coerceIn(0f, 100f) ?: 14f
                            val headerH = if (title != null) 56f else 0f
                            val innerTop = (cy - h * 0.5f) + pad + headerH
                            val innerH = (h - pad * 2f - headerH).coerceAtLeast(48f)
                            val innerW = (w - pad * 2f).coerceAtLeast(80f)
                            val n = cmd.items.size
                            val slotH = ((innerH - gap * (n - 1)) / n).coerceAtLeast(28f)
                            cmd.items.forEachIndexed { idx, child ->
                                val childCy = innerTop + idx * (slotH + gap) + slotH * 0.5f
                                val childBounds = AnchorBounds(cx, childCy, innerW, slotH)
                                val childStart = when (child.timing) {
                                    is TimingPrefix.ParallelOffset -> (prevLocalStartNs + (child.timing.offsetNs / effectiveSpeed).toLong()).coerceAtLeast(0L)
                                    is TimingPrefix.Absolute -> (child.timing.timeNs / effectiveSpeed).toLong()
                                    is TimingPrefix.Sequential -> sceneLocalCursorNs
                                }
                                emitOp(child, child.command, childBounds, childStart, parentId = opId)
                            }
                        }
                    }
                    is CommandAst.Draw -> {
                        val opId = stmt.idTag ?: "op_${++opCounter}"
                        val rawScale = cmd.props["scale"]?.toFloatOrNull()?.coerceIn(0.2f, 5f) ?: 1.0f
                        var scale = (overrideSpec.iconScale?.apply(rawScale) ?: rawScale).coerceIn(0.15f, 6f)
                        val defaultDim = minOf(logicalW, logicalH) * 0.24f
                        val baseSize = defaultDim * scale
                        val (cx, cy) = resolvePoint(
                            cmd.position,
                            logicalW,
                            logicalH,
                            slotBounds?.cx ?: (logicalW / 2f),
                            slotBounds?.cy ?: (logicalH / 2f)
                        )
                        val clamped = clampPoint(cx, cy, logicalW, logicalH, 60f)
                        val sizePair = parseSizePair(cmd.props["size"])
                        val hasExplicitScale = cmd.props.containsKey("scale") || overrideSpec.iconScale != null
                        var w = sizePair?.first ?: if (slotBounds != null) {
                            if (hasExplicitScale) slotBounds.width * scale else slotBounds.width
                        } else baseSize
                        var h = sizePair?.second ?: if (slotBounds != null) {
                            if (hasExplicitScale) slotBounds.height * scale else slotBounds.height
                        } else baseSize

                        overrideSpec.iconSize?.let { c ->
                            w = c.apply(w).coerceIn(24f, 4000f)
                            h = c.apply(h).coerceIn(24f, 4000f)
                        }
                        overrideSpec.universalSize?.let { c ->
                            w = c.apply(w).coerceIn(24f, 4000f)
                            h = c.apply(h).coerceIn(24f, 4000f)
                        }
                        if (overrideSpec.iconSize != null || overrideSpec.universalSize != null) {
                            scale = (minOf(w, h) / defaultDim.coerceAtLeast(1f)).coerceIn(0.15f, 6f)
                        }

                        val bounds = AnchorBounds(clamped.first, clamped.second, w, h)
                        anchors[opId] = bounds

                        val dur = applyDurationConstraint(cmd.durationNs, minNs = 100_000_000L)
                        val absEnd = absStart + dur
                        val hand = overrideSpec.hand ?: cmd.props["hand"]?.let { CursorStyle.fromDsl(it) } ?: sceneHand
                        val color = overrideSpec.colorArgb ?: parseColorValidated(cmd.props["color"], theme.inkArgb, stmt.line, diagnostics)
                        if (cmd.asset is AssetRef.Icon && com.jua.wbeditor.svg.BundledIconCatalog.find(cmd.asset.name) == null) {
                            diagnostics.add(
                                Diagnostic(
                                    line = stmt.line,
                                    colStart = 1,
                                    colEnd = 20,
                                    message = "Unknown bundled icon '${cmd.asset.name}'",
                                    hint = "Use list_icons to see supported bundled icons",
                                    severity = DiagnosticSeverity.ERROR,
                                    code = "UNKNOWN_ICON",
                                    suggestedFix = "Replace 'icon:${cmd.asset.name}' with a valid icon from list_icons"
                                )
                            )
                        }
                        val rawStroke = cmd.props["stroke"]?.toFloatOrNull()?.coerceIn(1f, 32f) ?: 6f
                        val strokeW = (overrideSpec.strokeWidth?.apply(rawStroke) ?: rawStroke).coerceIn(1f, 36f)
                        val natural = cmd.props["order"]?.equals("natural", ignoreCase = true) ?: true
                        val fillMode = overrideSpec.fillMode ?: SvgFillMode.fromDsl(cmd.props["outline"])
                        val easing = overrideSpec.easing ?: EasingType.fromDsl(cmd.props["ease"])
                        val sfxProp = resolveEffectiveSfx(SfxKind.fromDsl(cmd.props["sfx"]))

                        val shapeKind = (cmd.asset as? AssetRef.Shape)?.let { ShapeKind.fromDslOrNull(it.name) }
                        val payload: OpPayload = if (cmd.asset is AssetRef.Image) {
                            OpPayload.DrawImage(
                                path = cmd.asset.path,
                                label = cmd.label,
                                scale = scale,
                                cornerRadius = cmd.props["radius"]?.toFloatOrNull()?.coerceIn(0f, 80f) ?: 18f,
                                hand = hand
                            )
                        } else if (shapeKind != null) {
                            val fillColor = cmd.props["fill"]?.let { parseColorOrDefault(it, theme.accentArgb) }
                            val strokeColor = overrideSpec.colorArgb ?: parseColorOrDefault(cmd.props["color"] ?: cmd.props["border"], theme.inkArgb)
                            val radius = cmd.props["radius"]?.toFloatOrNull()?.coerceIn(0f, 200f) ?: 20f
                            val dashed = cmd.props["dashed"]?.equals("true", ignoreCase = true) == true
                            val rings = cmd.props["rings"]?.toIntOrNull()?.coerceIn(1, 8) ?: 3
                            val showNucleus = cmd.props["nucleus"]?.equals("false", ignoreCase = true) != true
                            val direction = cmd.props["direction"]?.lowercase() ?: cmd.props["dir"]?.lowercase() ?: "right"
                            val points = (cmd.props["points"] ?: cmd.props["sides"])?.toIntOrNull()?.coerceIn(3, 12) ?: 5
                            val cycles = cmd.props["cycles"]?.toFloatOrNull()?.coerceIn(0.5f, 12f) ?: 2f
                            val startAngle = cmd.props["start_angle"]?.toFloatOrNull() ?: -90f
                            val sweep = cmd.props["sweep"]?.toFloatOrNull()?.coerceIn(-360f, 360f) ?: 270f
                            val sketch = cmd.props["sketch"]?.equals("true", ignoreCase = true) == true
                            OpPayload.Shape(
                                kind = shapeKind,
                                fillArgb = fillColor,
                                strokeArgb = strokeColor,
                                strokeWidth = strokeW,
                                cornerRadius = radius,
                                dashed = dashed,
                                rings = rings,
                                showNucleus = showNucleus,
                                hand = hand,
                                direction = direction,
                                points = points,
                                cycles = cycles,
                                startAngleDeg = startAngle,
                                sweepDeg = sweep,
                                sketch = sketch
                            )
                        } else {
                            OpPayload.DrawSvg(
                                asset = cmd.asset,
                                label = cmd.label,
                                colorArgb = color,
                                strokeWidth = strokeW,
                                scale = scale,
                                hand = hand,
                                naturalOrder = natural,
                                fillMode = fillMode
                            )
                        }
                        val effectiveBounds = if (shapeKind != null && sizePair == null && slotBounds == null) {
                            val (defW, defH) = when (shapeKind) {
                                ShapeKind.DIVIDER -> 460f to 16f
                                ShapeKind.DOT -> 36f to 36f
                                ShapeKind.PILL -> 220f to 56f
                                ShapeKind.BRACE -> if (cmd.props["direction"]?.lowercase() in listOf("up", "down")) 220f to 64f else 64f to 220f
                                ShapeKind.ELLIPSE -> 280f to 160f
                                ShapeKind.ORBITAL -> 240f to 240f
                                ShapeKind.WAVE -> 420f to 110f
                                ShapeKind.AXIS -> 420f to 280f
                                ShapeKind.HIGHLIGHT_BAND -> 380f to 54f
                                ShapeKind.ARROW_BLOCK -> 240f to 110f
                                ShapeKind.SPEECH_BUBBLE, ShapeKind.THOUGHT_BUBBLE -> 320f to 180f
                                ShapeKind.CLOUD -> 280f to 180f
                                ShapeKind.COORDINATE_PLANE -> 440f to 340f
                                ShapeKind.RESISTOR, ShapeKind.SPRING_COIL -> 220f to 90f
                                ShapeKind.LENS_CONVEX -> 100f to 220f
                                else -> 220f to 220f
                            }
                            val sb = AnchorBounds(bounds.cx, bounds.cy, defW * scale, defH * scale)
                            anchors[opId] = sb
                            sb
                        } else {
                            bounds
                        }

                        val drawOp = TimelineOp(
                            opId = opId,
                            sceneIndex = sceneIndex,
                            startNs = absStart,
                            endNs = absEnd,
                            zIndex = zCounter++,
                            easing = easing,
                            bounds = effectiveBounds,
                            line = stmt.line,
                            sourceSpan = stmt.lineSpan,
                            positionSpan = cmd.position?.span ?: cmd.atKeywordSpan,
                            hasExplicitPosition = cmd.position != null,
                            payload = payload,
                            visualStyle = parseVisualStyle(cmd.props),
                            parentId = parentId
                        )
                        ops.add(drawOp)
                        opsById[opId] = drawOp
                        val drawSfx = when (sfxProp) {
                            SfxKind.AUTO -> if (cmd.asset is AssetRef.Image) SfxKind.POP else SfxKind.SCRIBBLE
                            else -> sfxProp
                        }
                        if (drawSfx != SfxKind.NONE) {
                            val sfxDur = if (drawSfx == SfxKind.SCRIBBLE) dur else 300_000_000L
                            emitSfx(
                                absStart,
                                drawSfx,
                                sfxDur,
                                defaultGain = if (drawSfx == SfxKind.SCRIBBLE) 0.68f else 0.78f,
                                cmdVolume = cmdVolumeProp(cmd.props)
                            )
                        }
                        prevLocalStartNs = localStart
                        sceneLocalCursorNs = max(sceneLocalCursorNs, localStart + dur)
                    }
                    is CommandAst.Chart -> {
                        val opId = stmt.idTag ?: "chart_${++opCounter}"
                        val sizePair = parseSizePair(cmd.props["size"])
                        val chartScale = (overrideSpec.chartScale?.apply(1.0f) ?: 1.0f).coerceIn(0.25f, 3.0f)
                        var w = (sizePair?.first ?: (slotBounds?.width ?: (logicalW * 0.42f))) * chartScale
                        var h = (sizePair?.second ?: (slotBounds?.height ?: (logicalH * 0.44f))) * chartScale
                        overrideSpec.chartSize?.let { c ->
                            w = c.apply(w).coerceIn(120f, 4000f)
                            h = c.apply(h).coerceIn(120f, 4000f)
                        }
                        overrideSpec.universalSize?.let { c ->
                            w = c.apply(w).coerceIn(120f, 4000f)
                            h = c.apply(h).coerceIn(120f, 4000f)
                        }
                        val (cx, cy) = resolvePoint(
                            cmd.position,
                            logicalW,
                            logicalH,
                            slotBounds?.cx ?: (logicalW * 0.56f),
                            slotBounds?.cy ?: (logicalH * 0.52f)
                        )
                        val hasTitle = !cmd.props["title"].isNullOrBlank()
                        val subAnchors = computeChartSubAnchors(cmd.kind, cmd.entries, cx, cy, w, h, hasTitle)
                        val bounds = AnchorBounds(cx, cy, w, h, subAnchors)
                        anchors[opId] = bounds

                        val dur = applyDurationConstraint(cmd.durationNs, minNs = 120_000_000L)
                        val color = overrideSpec.colorArgb ?: parseColorOrDefault(cmd.props["color"], theme.accentArgb)
                        val accent = overrideSpec.accentArgb ?: parseColorOrDefault(cmd.props["accent"], theme.secondaryArgb)
                        val hand = overrideSpec.hand ?: cmd.props["hand"]?.let { CursorStyle.fromDsl(it) } ?: sceneHand
                        val easing = overrideSpec.easing ?: EasingType.fromDsl(cmd.props["ease"])
                        val sfxProp = resolveEffectiveSfx(SfxKind.fromDsl(cmd.props["sfx"]))

                        val chartOp = TimelineOp(
                            opId = opId,
                            sceneIndex = sceneIndex,
                            startNs = absStart,
                            endNs = absStart + dur,
                            zIndex = zCounter++,
                            easing = easing,
                            bounds = bounds,
                            line = stmt.line,
                            sourceSpan = stmt.lineSpan,
                            positionSpan = cmd.position?.span ?: cmd.atKeywordSpan,
                            hasExplicitPosition = cmd.position != null,
                            payload = OpPayload.Chart(
                                kind = cmd.kind,
                                entries = cmd.entries,
                                colorArgb = color,
                                accentArgb = accent,
                                textColorArgb = theme.inkArgb,
                                title = cmd.props["title"],
                                hand = hand
                            ),
                            visualStyle = parseVisualStyle(cmd.props),
                            parentId = parentId
                        )
                        ops.add(chartOp)
                        opsById[opId] = chartOp
                        val chartSfx = if (sfxProp == SfxKind.AUTO) SfxKind.SCRIBBLE else sfxProp
                        emitSfx(absStart, chartSfx, dur, defaultGain = 0.66f, cmdVolume = cmdVolumeProp(cmd.props))
                        prevLocalStartNs = localStart
                        sceneLocalCursorNs = max(sceneLocalCursorNs, localStart + dur)
                    }
                    is CommandAst.Counter -> {
                        val opId = stmt.idTag ?: "counter_${++opCounter}"
                        val (cx, cy) = resolvePoint(
                            cmd.position,
                            logicalW,
                            logicalH,
                            slotBounds?.cx ?: (logicalW / 2f),
                            slotBounds?.cy ?: (logicalH / 2f)
                        )
                        val rawFontSize = cmd.props["size"]?.toFloatOrNull()?.coerceIn(24f, 240f) ?: 92f
                        val fontSize = (overrideSpec.counterSize?.apply(rawFontSize)
                            ?: overrideSpec.universalSize?.apply(rawFontSize)
                            ?: overrideSpec.fontSize?.apply(rawFontSize)
                            ?: rawFontSize).coerceIn(18f, 260f)
                        val bounds = AnchorBounds(cx, cy, slotBounds?.width ?: 420f, slotBounds?.height ?: 160f)
                        anchors[opId] = bounds

                        val dur = applyDurationConstraint(cmd.durationNs, minNs = 120_000_000L)
                        val color = overrideSpec.colorArgb ?: parseColorOrDefault(cmd.props["color"], theme.accentArgb)
                        val decimals = cmd.props["decimals"]?.toIntOrNull()?.coerceIn(0, 4)
                            ?: if (cmd.toValue % 1f != 0f || cmd.fromValue % 1f != 0f) 1 else 0
                        val prefix = cmd.props["prefix"] ?: ""
                        val suffix = cmd.props["suffix"] ?: ""
                        val easing = overrideSpec.easing ?: EasingType.fromDsl(cmd.props["ease"])
                        val sfxProp = resolveEffectiveSfx(SfxKind.fromDsl(cmd.props["sfx"]))

                        val counterOp = TimelineOp(
                            opId = opId,
                            sceneIndex = sceneIndex,
                            startNs = absStart,
                            endNs = absStart + dur,
                            zIndex = zCounter++,
                            easing = easing,
                            bounds = bounds,
                            line = stmt.line,
                            sourceSpan = stmt.lineSpan,
                            positionSpan = cmd.position?.span ?: cmd.atKeywordSpan,
                            hasExplicitPosition = cmd.position != null,
                            payload = OpPayload.Counter(
                                fromValue = cmd.fromValue,
                                toValue = cmd.toValue,
                                label = cmd.label,
                                prefix = prefix,
                                suffix = suffix,
                                decimals = decimals,
                                colorArgb = color,
                                fontSize = fontSize
                            ),
                            visualStyle = parseVisualStyle(cmd.props),
                            parentId = parentId
                        )
                        ops.add(counterOp)
                        opsById[opId] = counterOp
                        val counterSfx = if (sfxProp == SfxKind.AUTO) SfxKind.TICK else sfxProp
                        if (counterSfx != SfxKind.NONE) {
                            val cVol = cmdVolumeProp(cmd.props)
                            emitSfx(absStart, counterSfx, (dur - 120_000_000L).coerceAtLeast(150_000_000L), defaultGain = 0.65f, cmdVolume = cVol)
                            if (sfxProp == SfxKind.AUTO) {
                                emitSfx((absStart + dur - 120_000_000L).coerceAtLeast(absStart), SfxKind.CHIME, 320_000_000L, defaultGain = 0.72f, cmdVolume = cVol)
                            }
                        }
                        prevLocalStartNs = localStart
                        sceneLocalCursorNs = max(sceneLocalCursorNs, localStart + dur)
                    }
                    is CommandAst.Text -> {
                        val opId = stmt.idTag ?: "text_${++opCounter}"
                        val (cx, cy) = resolvePoint(
                            cmd.position,
                            logicalW,
                            logicalH,
                            slotBounds?.cx ?: (logicalW / 2f),
                            slotBounds?.cy ?: (logicalH * 0.16f)
                        )
                        val rawFontSize = cmd.props["size"]?.toFloatOrNull()?.coerceIn(10f, 180f) ?: 56f
                        val fontSize = (overrideSpec.fontSize?.apply(rawFontSize)
                            ?: overrideSpec.universalSize?.apply(rawFontSize)
                            ?: rawFontSize).coerceIn(10f, 200f)
                        val maxW = cmd.props["width"]?.toFloatOrNull() ?: (slotBounds?.width ?: (logicalW * 0.8f))
                        val bounds = AnchorBounds(cx, cy, maxW, fontSize * 2.2f)
                        anchors[opId] = bounds

                        val dur = applyDurationConstraint(cmd.durationNs, minNs = 100_000_000L)
                        val color = overrideSpec.colorArgb ?: parseColorOrDefault(cmd.props["color"], theme.inkArgb)
                        val highlight = overrideSpec.accentArgb?.let { (it and 0x00FFFFFF) or 0x66000000 }
                            ?: parseColorOrDefault(cmd.props["bg"], 0x66FFE066)
                        val style = overrideSpec.textStyle ?: TextAnimStyle.fromDsl(cmd.props["style"])
                        val alignCenter = cmd.props["align"]?.lowercase() != "left"
                        val hand = overrideSpec.hand ?: cmd.props["hand"]?.let { CursorStyle.fromDsl(it) } ?: sceneHand
                        val easing = overrideSpec.easing ?: EasingType.fromDsl(cmd.props["ease"])
                        val sfxProp = resolveEffectiveSfx(SfxKind.fromDsl(cmd.props["sfx"]))

                        val textOp = TimelineOp(
                            opId = opId,
                            sceneIndex = sceneIndex,
                            startNs = absStart,
                            endNs = absStart + dur,
                            zIndex = zCounter++,
                            easing = easing,
                            bounds = bounds,
                            line = stmt.line,
                            sourceSpan = stmt.lineSpan,
                            positionSpan = cmd.position?.span ?: cmd.atKeywordSpan,
                            hasExplicitPosition = cmd.position != null,
                            payload = OpPayload.Text(
                                content = cmd.content,
                                colorArgb = color,
                                highlightArgb = highlight,
                                fontSize = fontSize,
                                style = style,
                                alignCenter = alignCenter,
                                maxWidth = maxW,
                                hand = hand
                            ),
                            visualStyle = parseVisualStyle(cmd.props),
                            parentId = parentId
                        )
                        ops.add(textOp)
                        opsById[opId] = textOp
                        val textSfx = when (sfxProp) {
                            SfxKind.AUTO -> when (style) {
                                TextAnimStyle.POP -> SfxKind.POP
                                TextAnimStyle.HIGHLIGHT -> SfxKind.SWIPE
                                TextAnimStyle.WRITE -> SfxKind.SCRIBBLE
                                TextAnimStyle.TYPE -> SfxKind.TICK
                                TextAnimStyle.FADE -> SfxKind.NONE
                            }
                            else -> sfxProp
                        }
                        if (textSfx != SfxKind.NONE) {
                            val sfxDur = if (textSfx == SfxKind.SCRIBBLE || textSfx == SfxKind.TICK) dur else 280_000_000L
                            emitSfx(
                                absStart,
                                textSfx,
                                sfxDur,
                                defaultGain = if (textSfx == SfxKind.SCRIBBLE) 0.62f else 0.75f,
                                cmdVolume = cmdVolumeProp(cmd.props)
                            )
                        }
                        prevLocalStartNs = localStart
                        sceneLocalCursorNs = max(sceneLocalCursorNs, localStart + dur)
                    }
                    is CommandAst.Callout -> {
                        val opId = stmt.idTag ?: "callout_${++opCounter}"
                        val targetResolved = anchors.containsKey(cmd.target.id)
                        calloutTargets[opId] = cmd.target to targetResolved
                        val targetBox = resolveTargetBox(
                            ref = cmd.target,
                            anchors = anchors,
                            opsById = opsById,
                            diagnostics = diagnostics,
                            line = stmt.line,
                            includeBarValueClearance = true
                        )
                        val targetRect = targetBox.rect
                        val badgeW = (cmd.content.length * 18.5f + 48f).coerceAtLeast(100f)
                        val badgeHalfW = badgeW * 0.5f
                        val badgeHalfH = 28f
                        val minX = (badgeHalfW + 24f).coerceAtMost(logicalW * 0.5f)
                        val maxX = (logicalW - badgeHalfW - 24f).coerceAtLeast(minX)
                        val minY = (badgeHalfH + 24f).coerceAtMost(logicalH * 0.5f)
                        val maxY = (logicalH - badgeHalfH - 24f).coerceAtLeast(minY)

                        val explicitOffset = parseSizePair(cmd.props["offset"])
                        val badgeGap = 78f * motionScale.coerceAtLeast(0.55f)
                        var fromX: Float
                        var fromY: Float
                        if (explicitOffset == null) {
                            fromX = targetBox.aimX.coerceIn(minX, maxX)
                            val aboveY = targetRect.top - badgeHalfH - badgeGap
                            fromY = if (aboveY >= minY) {
                                aboveY
                            } else {
                                (targetRect.bottom + badgeHalfH + badgeGap).coerceIn(minY, maxY)
                            }
                        } else {
                            val ox = explicitOffset.first * motionScale
                            val oy = explicitOffset.second * motionScale
                            fromX = (targetBox.aimX + ox).coerceIn(minX, maxX)
                            fromY = (targetBox.aimY + oy).coerceIn(minY, maxY)
                            val safePadX = badgeHalfW + 28f
                            val safePadY = badgeHalfH + 28f
                            val overlapsTarget =
                                fromX > targetRect.left - safePadX &&
                                    fromX < targetRect.right + safePadX &&
                                    fromY > targetRect.top - safePadY &&
                                    fromY < targetRect.bottom + safePadY
                            if (overlapsTarget) {
                                val dirLen = kotlin.math.hypot(ox, oy)
                                val (ux, uy) = if (dirLen > 1f) (ox / dirLen) to (oy / dirLen) else 0f to -1f
                                val pushRect = VisualRect(
                                    targetRect.left - badgeHalfW,
                                    targetRect.top - badgeHalfH,
                                    targetRect.right + badgeHalfW,
                                    targetRect.bottom + badgeHalfH
                                )
                                val pushDist = rayRectExitDistance(targetBox.aimX, targetBox.aimY, ux, uy, pushRect, 28f)
                                fromX = (targetBox.aimX + ux * pushDist).coerceIn(minX, maxX)
                                fromY = (targetBox.aimY + uy * pushDist).coerceIn(minY, maxY)
                            }
                        }

                        val dxToTarget = targetBox.aimX - fromX
                        val dyToTarget = targetBox.aimY - fromY
                        val distToTarget = kotlin.math.hypot(dxToTarget, dyToTarget)
                        val (toX, toY) = if (distToTarget > 1f) {
                            val ux = -dxToTarget / distToTarget
                            val uy = -dyToTarget / distToTarget
                            val targetPad = 10f
                            val exitTarget = rayRectExitDistance(targetBox.aimX, targetBox.aimY, ux, uy, targetRect, targetPad)
                                .coerceAtMost((distToTarget - (badgeHalfH + 26f)).coerceAtLeast(0f))
                            (targetBox.aimX + ux * exitTarget) to (targetBox.aimY + uy * exitTarget)
                        } else {
                            targetBox.aimX to targetBox.aimY
                        }

                        val bounds = AnchorBounds(fromX, fromY, badgeW, 58f)
                        anchors[opId] = bounds

                        val dur = applyDurationConstraint(cmd.durationNs, minNs = 120_000_000L)
                        val color = overrideSpec.colorArgb ?: parseColorOrDefault(cmd.props["color"], theme.secondaryArgb)
                        val hand = overrideSpec.hand ?: cmd.props["hand"]?.let { CursorStyle.fromDsl(it) } ?: sceneHand
                        val easing = overrideSpec.easing ?: EasingType.CUBIC_OUT
                        val sfxProp = resolveEffectiveSfx(SfxKind.fromDsl(cmd.props["sfx"]))

                        val calloutOp = TimelineOp(
                            opId = opId,
                            sceneIndex = sceneIndex,
                            startNs = absStart,
                            endNs = absStart + dur,
                            zIndex = zCounter++,
                            easing = easing,
                            bounds = bounds,
                            line = stmt.line,
                            sourceSpan = stmt.lineSpan,
                            positionSpan = null,
                            hasExplicitPosition = false,
                            payload = OpPayload.Callout(
                                content = cmd.content,
                                fromX = fromX,
                                fromY = fromY,
                                toX = toX,
                                toY = toY,
                                colorArgb = color,
                                hand = hand
                            ),
                            visualStyle = parseVisualStyle(cmd.props),
                            parentId = parentId
                        )
                        ops.add(calloutOp)
                        opsById[opId] = calloutOp
                        val calloutSfx = if (sfxProp == SfxKind.AUTO) SfxKind.WHOOSH else sfxProp
                        emitSfx(absStart, calloutSfx, dur.coerceAtMost(420_000_000L), defaultGain = 0.75f, cmdVolume = cmdVolumeProp(cmd.props))
                        prevLocalStartNs = localStart
                        sceneLocalCursorNs = max(sceneLocalCursorNs, localStart + dur)
                    }
                    is CommandAst.Connect -> {
                        val opId = stmt.idTag ?: "conn_${++opCounter}"
                        connectTargets[opId] = cmd.fromTarget to cmd.toTarget
                        val boxA = resolveTargetBox(cmd.fromTarget, anchors, opsById, diagnostics, stmt.line)
                        val boxB = resolveTargetBox(cmd.toTarget, anchors, opsById, diagnostics, stmt.line)
                        val endpoints = clipConnectEndpoints(boxA, boxB, pad = 14f)
                        val bounds = AnchorBounds(
                            cx = (endpoints.fromX + endpoints.toX) * 0.5f,
                            cy = (endpoints.fromY + endpoints.toY) * 0.5f,
                            width = kotlin.math.abs(endpoints.toX - endpoints.fromX).coerceAtLeast(40f),
                            height = kotlin.math.abs(endpoints.toY - endpoints.fromY).coerceAtLeast(40f)
                        )
                        val dur = applyDurationConstraint(cmd.durationNs, minNs = 120_000_000L)
                        val color = overrideSpec.colorArgb ?: parseColorOrDefault(cmd.props["color"], theme.inkArgb)
                        val routeMode = when ((cmd.props["route"] ?: cmd.props["style"])?.lowercase()) {
                            "straight" -> "straight"
                            "elbow", "ortho", "step" -> "elbow"
                            "arc" -> "arc"
                            else -> "curved"
                        }
                        val curved = routeMode == "curved" || routeMode == "arc"
                        val arrowMode = when (cmd.props["arrows"]?.lowercase()) {
                            "both", "double" -> "both"
                            "start" -> "start"
                            "none", "off" -> "none"
                            else -> "end"
                        }
                        val headStyle = when (cmd.props["head"]?.lowercase()) {
                            "open" -> "open"
                            "dot", "circle" -> "dot"
                            "diamond" -> "diamond"
                            else -> "triangle"
                        }
                        val dashed = cmd.props["dashed"]?.equals("true", ignoreCase = true) ?: false
                        val flow = cmd.props["flow"]?.equals("true", ignoreCase = true) == true || cmd.props["animated"]?.equals("true", ignoreCase = true) == true
                        val connLabel = cmd.props["label"]?.takeIf { it.isNotBlank() }
                        val hand = overrideSpec.hand ?: cmd.props["hand"]?.let { CursorStyle.fromDsl(it) } ?: sceneHand
                        val easing = overrideSpec.easing ?: EasingType.CUBIC_IN_OUT
                        val sfxProp = resolveEffectiveSfx(SfxKind.fromDsl(cmd.props["sfx"]))

                        val connOp = TimelineOp(
                            opId = opId,
                            sceneIndex = sceneIndex,
                            startNs = absStart,
                            endNs = absStart + dur,
                            zIndex = zCounter++,
                            easing = easing,
                            bounds = bounds,
                            line = stmt.line,
                            sourceSpan = stmt.lineSpan,
                            positionSpan = null,
                            hasExplicitPosition = false,
                            payload = OpPayload.Connect(
                                fromX = endpoints.fromX,
                                fromY = endpoints.fromY,
                                toX = endpoints.toX,
                                toY = endpoints.toY,
                                colorArgb = color,
                                curved = curved,
                                dashed = dashed,
                                hand = hand,
                                arrowMode = arrowMode,
                                routeMode = routeMode,
                                headStyle = headStyle,
                                label = connLabel,
                                flow = flow
                            ),
                            visualStyle = parseVisualStyle(cmd.props),
                            parentId = parentId
                        )
                        ops.add(connOp)
                        opsById[opId] = connOp
                        val connSfx = if (sfxProp == SfxKind.AUTO) SfxKind.WHOOSH else sfxProp
                        emitSfx(absStart, connSfx, dur.coerceAtMost(420_000_000L), defaultGain = 0.68f, cmdVolume = cmdVolumeProp(cmd.props))
                        prevLocalStartNs = localStart
                        sceneLocalCursorNs = max(sceneLocalCursorNs, localStart + dur)
                    }
                    is CommandAst.Erase -> {
                        val opId = stmt.idTag ?: "erase_${++opCounter}"
                        val dur = applyDurationConstraint(cmd.durationNs, minNs = 100_000_000L)
                        ops.add(
                            TimelineOp(
                                opId = opId,
                                sceneIndex = sceneIndex,
                                startNs = absStart,
                                endNs = absStart + dur,
                                zIndex = zCounter++,
                                easing = EasingType.LINEAR,
                                bounds = AnchorBounds(logicalW / 2f, logicalH / 2f, logicalW.toFloat(), logicalH.toFloat()),
                                line = stmt.line,
                                sourceSpan = stmt.lineSpan,
                                positionSpan = null,
                                hasExplicitPosition = false,
                                payload = OpPayload.Erase(
                                    targetOpId = cmd.target?.id,
                                    eraseAll = cmd.eraseAll
                                )
                            )
                        )
                        val eraseSfx = resolveEffectiveSfx(cmd.sfx)
                        if (eraseSfx != SfxKind.NONE) {
                            val chosenErase = if (eraseSfx == SfxKind.AUTO) SfxKind.ERASE else eraseSfx
                            emitSfx(
                                absStart,
                                chosenErase,
                                dur,
                                defaultGain = 0.70f,
                                cmdVolume = cmd.sfxVolume,
                                categoryOverride = overrideSpec.eraseVolume,
                                sceneCategoryVolume = sceneEraseVolume
                            )
                        }
                        prevLocalStartNs = localStart
                        sceneLocalCursorNs = max(sceneLocalCursorNs, localStart + dur)
                    }
                    is CommandAst.Camera -> {
                        val opId = stmt.idTag ?: "cam_${++opCounter}"
                        val targetAnchor = cmd.target?.let { resolveTargetAnchor(it, anchors, diagnostics, stmt.line) }
                        val (panX, panY) = when {
                            cmd.pan != null -> resolvePoint(cmd.pan, logicalW, logicalH, logicalW / 2f, logicalH / 2f)
                            targetAnchor != null -> targetAnchor.cx to targetAnchor.cy
                            else -> (logicalW / 2f) to (logicalH / 2f)
                        }
                        val rawZoom = cmd.zoom ?: if (targetAnchor != null) 1.35f else 1.0f
                        val zoom = (overrideSpec.zoom?.apply(rawZoom) ?: rawZoom).coerceIn(0.4f, 4.0f)
                        val dur = applyDurationConstraint(cmd.durationNs, minNs = 120_000_000L)
                        val easing = overrideSpec.easing ?: cmd.easing
                        ops.add(
                            TimelineOp(
                                opId = opId,
                                sceneIndex = sceneIndex,
                                startNs = absStart,
                                endNs = absStart + dur,
                                zIndex = zCounter++,
                                easing = easing,
                                bounds = AnchorBounds(panX, panY, logicalW / zoom, logicalH / zoom),
                                line = stmt.line,
                                sourceSpan = stmt.lineSpan,
                                positionSpan = null,
                                hasExplicitPosition = false,
                                payload = OpPayload.Camera(
                                    targetZoom = zoom,
                                    targetPanX = panX,
                                    targetPanY = panY,
                                    targetTiltXDeg = cmd.tiltXDeg ?: 0f,
                                    targetTiltYDeg = cmd.tiltYDeg ?: 0f,
                                    targetRollDeg = cmd.rollDeg ?: 0f,
                                    targetDrift = cmd.drift ?: 0f
                                )
                            )
                        )
                        val camSfx = resolveEffectiveSfx(cmd.sfx)
                        if (camSfx != SfxKind.NONE) {
                            val chosenCam = if (camSfx == SfxKind.AUTO) SfxKind.WHOOSH else camSfx
                            emitSfx(
                                absStart,
                                chosenCam,
                                dur.coerceAtMost(450_000_000L),
                                defaultGain = 0.48f,
                                cmdVolume = cmd.sfxVolume,
                                categoryOverride = overrideSpec.cameraVolume,
                                sceneCategoryVolume = sceneCameraVolume
                            )
                        }
                        prevLocalStartNs = localStart
                        sceneLocalCursorNs = max(sceneLocalCursorNs, localStart + dur)
                    }
                    is CommandAst.Formula -> {
                        val opId = stmt.idTag ?: "formula_${++opCounter}"
                        val (cx, cy) = resolvePoint(
                            cmd.position,
                            logicalW,
                            logicalH,
                            slotBounds?.cx ?: (logicalW * 0.5f),
                            slotBounds?.cy ?: (logicalH * 0.5f)
                        )
                        val rawFontSize = cmd.props["size"]?.toFloatOrNull()?.coerceIn(22f, 200f) ?: 64f
                        val fontSize = (overrideSpec.fontSize?.apply(rawFontSize)
                            ?: overrideSpec.universalSize?.apply(rawFontSize)
                            ?: rawFontSize).coerceIn(18f, 220f)
                        val astNode = FormulaParser.parse(cmd.expr)
                        val estW = (cmd.expr.length * fontSize * 0.58f).coerceIn(140f, logicalW * 0.88f)
                        val estH = if (cmd.expr.contains("\\frac")) fontSize * 2.4f else fontSize * 1.45f
                        val bounds = AnchorBounds(cx, cy, estW, estH)
                        anchors[opId] = bounds

                        val dur = applyDurationConstraint(cmd.durationNs, minNs = 120_000_000L)
                        val color = overrideSpec.colorArgb ?: parseColorOrDefault(cmd.props["color"], theme.inkArgb)
                        val accent = overrideSpec.accentArgb ?: parseColorOrDefault(cmd.props["accent"], theme.accentArgb)
                        val style = overrideSpec.textStyle ?: TextAnimStyle.fromDsl(cmd.props["style"])
                        val hand = overrideSpec.hand ?: cmd.props["hand"]?.let { CursorStyle.fromDsl(it) } ?: sceneHand
                        val easing = overrideSpec.easing ?: EasingType.fromDsl(cmd.props["ease"])
                        val sfxProp = resolveEffectiveSfx(SfxKind.fromDsl(cmd.props["sfx"]))

                        val formulaOp = TimelineOp(
                            opId = opId,
                            sceneIndex = sceneIndex,
                            startNs = absStart,
                            endNs = absStart + dur,
                            zIndex = zCounter++,
                            easing = easing,
                            bounds = bounds,
                            line = stmt.line,
                            sourceSpan = stmt.lineSpan,
                            positionSpan = cmd.position?.span ?: cmd.atKeywordSpan,
                            hasExplicitPosition = cmd.position != null,
                            payload = OpPayload.Formula(
                                expr = cmd.expr,
                                ast = astNode,
                                colorArgb = color,
                                accentArgb = accent,
                                fontSize = fontSize,
                                style = style,
                                hand = hand
                            ),
                            visualStyle = parseVisualStyle(cmd.props),
                            parentId = parentId
                        )
                        ops.add(formulaOp)
                        opsById[opId] = formulaOp
                        val fSfx = if (sfxProp == SfxKind.AUTO && style == TextAnimStyle.POP) SfxKind.POP else sfxProp
                        emitSfx(absStart, fSfx, 260_000_000L, defaultGain = 0.65f, cmdVolume = cmdVolumeProp(cmd.props))
                        prevLocalStartNs = localStart
                        sceneLocalCursorNs = max(sceneLocalCursorNs, localStart + dur)
                    }
                    is CommandAst.Animate -> {
                        val opId = stmt.idTag ?: "anim_${++opCounter}"
                        val targetBounds = resolveTargetAnchor(cmd.target, anchors, diagnostics, stmt.line)
                        val dur = applyDurationConstraint(cmd.durationNs, minNs = 100_000_000L)
                        val easing = overrideSpec.easing ?: EasingType.fromDsl(cmd.props["ease"] ?: "cubic_in_out")
                        val movePair = parseSizePair(cmd.props["move"])
                        val toPair = parseSizePair(cmd.props["to"])
                        val dx = movePair?.first ?: (toPair?.first?.let { it - (targetBounds?.cx ?: 0f) } ?: 0f)
                        val dy = movePair?.second ?: (toPair?.second?.let { it - (targetBounds?.cy ?: 0f) } ?: 0f)
                        val scale = cmd.props["scale"]?.toFloatOrNull()?.coerceIn(0.05f, 8f) ?: 1f
                        val rotateDeg = cmd.props["rotate"]?.toFloatOrNull()?.coerceIn(-1080f, 1080f) ?: 0f
                        val opacity = cmd.props["opacity"]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f
                        val pulse = cmd.props["pulse"]?.equals("true", ignoreCase = true) == true
                        val bob = cmd.props["bob"]?.equals("true", ignoreCase = true) == true
                        val spin = cmd.props["spin"]?.equals("true", ignoreCase = true) == true
                        val shake = cmd.props["shake"]?.equals("true", ignoreCase = true) == true

                        ops.add(
                            TimelineOp(
                                opId = opId,
                                sceneIndex = sceneIndex,
                                startNs = absStart,
                                endNs = absStart + dur,
                                zIndex = zCounter++,
                                easing = easing,
                                bounds = targetBounds ?: AnchorBounds(logicalW * 0.5f, logicalH * 0.5f, 100f, 100f),
                                line = stmt.line,
                                sourceSpan = stmt.lineSpan,
                                positionSpan = null,
                                hasExplicitPosition = false,
                                payload = OpPayload.Animate(
                                    targetOpId = cmd.target.id,
                                    dx = dx,
                                    dy = dy,
                                    targetX = toPair?.first,
                                    targetY = toPair?.second,
                                    scale = scale,
                                    rotateDeg = rotateDeg,
                                    opacity = opacity,
                                    pulse = pulse,
                                    bob = bob,
                                    spin = spin,
                                    shake = shake
                                )
                            )
                        )
                        prevLocalStartNs = localStart
                        sceneLocalCursorNs = max(sceneLocalCursorNs, localStart + dur)
                    }
                }
            }

            scene.statements.forEach { stmt -> emitOp(stmt, stmt.command) }

            // Voice timing check & auto_pad
            var voiceDurNs = 0L
            var voiceEstimated = false
            if (voiceText != null || voiceFile != null) {
                val res = voiceDurationProvider.durationFor(VoiceKey(scene.id, voiceText ?: "", voiceFile = voiceFile))
                voiceDurNs = res.durationNs
                voiceEstimated = res.estimated
                if (res.estimated) hasEstimatedVoice = true
            }
            val minSceneDurationNs = maxOf(sceneLocalCursorNs, voiceDurNs, 1_000_000_000L)
            val sceneEndNs = sceneStartNs + minSceneDurationNs

            // Snapshot authored ops before automatic text/callout vs icon collision resolution so
            // script overlap diagnostics still pinpoint colliding authored coordinates.
            for (i in sceneOpsStartIdx until ops.size) {
                authoredOps.add(ops[i])
            }
            resolveSceneTextIconCollisions(
                ops = ops,
                sceneOpsStartIdx = sceneOpsStartIdx,
                sceneEndNs = sceneEndNs,
                logicalW = logicalW,
                logicalH = logicalH,
                anchors = anchors,
                opsById = opsById,
                calloutTargets = calloutTargets,
                connectTargets = connectTargets
            )

            scenesIr.add(
                SceneIR(
                    index = sceneIndex,
                    id = scene.id,
                    startNs = sceneStartNs,
                    endNs = sceneEndNs,
                    bgColorArgb = bgColor,
                    defaultHand = sceneHand,
                    voiceText = voiceText,
                    voiceEstimated = voiceEstimated,
                    voiceDurationNs = voiceDurNs,
                    musicPath = musicPath,
                    transitionKind = transitionKind,
                    transitionDurationNs = transitionDurationNs,
                    pattern = scenePattern,
                    grain = sceneGrain,
                    vignette = sceneVignette,
                    voiceFile = voiceFile,
                    musicVolume = sceneMusicVolume,
                    voiceVolume = sceneVoiceVolume
                )
            )
            timelineCursorNs = sceneEndNs
        }

        val sortedOps = ops.sortedWith(compareBy<TimelineOp> { it.startNs }.thenBy { it.zIndex })
        val sortedAuthoredOps = authoredOps.sortedWith(compareBy<TimelineOp> { it.startNs }.thenBy { it.zIndex })
        val sortedSfx = sfxEvents.sortedBy { it.timeNs }
        val overlaps = detectOverlaps(source, scenesIr, sortedAuthoredOps)
        runPostCompileQualityChecks(sortedAuthoredOps, scenesIr, logicalW, logicalH, diagnostics)
        return CompiledTimeline(
            logicalWidth = logicalW,
            logicalHeight = logicalH,
            fps = ast.fps,
            themeName = effectiveThemeName,
            fontName = effectiveFontName,
            totalDurationNs = maxOf(timelineCursorNs, 1_000_000_000L),
            scenes = scenesIr,
            ops = sortedOps,
            diagnostics = diagnostics,
            hasEstimatedVoice = hasEstimatedVoice,
            sfxEvents = sortedSfx,
            overlaps = overlaps,
            overrideSpec = overrideSpec
        )
    }

    /** Patches an op's `at (x, y)` coordinates directly back into the DSL script via AST SourceSpan. */
    fun patchPositionInScript(script: String, op: TimelineOp, newX: Float, newY: Float): String {
        val ix = newX.roundToInt()
        val iy = newY.roundToInt()
        val posSpan = op.positionSpan
        if (op.hasExplicitPosition && posSpan != null &&
            posSpan.startOffset in 0..script.length &&
            posSpan.endOffset in posSpan.startOffset..script.length
        ) {
            val replacement = if (script.substring(posSpan.startOffset, posSpan.endOffset).startsWith("at", ignoreCase = true)) {
                "at ($ix, $iy)"
            } else {
                "($ix, $iy)"
            }
            return script.substring(0, posSpan.startOffset) + replacement + script.substring(posSpan.endOffset)
        }
        val lineSpan = op.sourceSpan
        if (lineSpan.endOffset in 0..script.length) {
            return script.substring(0, lineSpan.endOffset) + " at ($ix, $iy)" + script.substring(lineSpan.endOffset)
        }
        return script
    }

    /** Replaces or appends a `prop:value` attribute on the statement's line. */
    fun patchPropertyInScript(script: String, op: TimelineOp, propName: String, propValue: String): String {
        val span = op.sourceSpan
        if (span.startOffset !in 0..script.length || span.endOffset !in span.startOffset..script.length) return script
        val lineText = script.substring(span.startOffset, span.endOffset)
        val regex = Regex("\\b${Regex.escape(propName)}:(?:\"(?:[^\"\\\\]|\\\\.)*\"|\\([^)]*\\)|\\S+)", RegexOption.IGNORE_CASE)
        val escapedReplacement = Regex.escapeReplacement("$propName:$propValue")
        val updatedLine = if (regex.containsMatchIn(lineText)) {
            regex.replaceFirst(lineText, escapedReplacement)
        } else {
            "$lineText $propName:$propValue"
        }
        return script.substring(0, span.startOffset) + updatedLine + script.substring(span.endOffset)
    }

    /** Replaces or appends `in <dur>s` on the statement's line. */
    fun patchDurationInScript(script: String, op: TimelineOp, durationSec: Float): String {
        val span = op.sourceSpan
        if (span.startOffset !in 0..script.length || span.endOffset !in span.startOffset..script.length) return script
        val lineText = script.substring(span.startOffset, span.endOffset)
        val clamped = durationSec.coerceIn(0.15f, 20f)
        val formatted = if (kotlin.math.abs(clamped * 10f - (clamped * 10f).roundToInt()) < 0.01f) {
            String.format(java.util.Locale.US, "%.1fs", clamped)
        } else {
            String.format(java.util.Locale.US, "%.2fs", clamped)
        }
        val regex = Regex("\\bin\\s+\\d+(?:\\.\\d+)?(?:ms|s)\\b", RegexOption.IGNORE_CASE)
        val updatedLine = if (regex.containsMatchIn(lineText)) {
            regex.replaceFirst(lineText, "in $formatted")
        } else {
            "$lineText in $formatted"
        }
        return script.substring(0, span.startOffset) + updatedLine + script.substring(span.endOffset)
    }

    /** Deletes the statement line corresponding to the selected op. */
    fun deleteStatementInScript(script: String, op: TimelineOp): String {
        val span = op.sourceSpan
        if (span.startOffset !in 0..script.length || span.endOffset !in span.startOffset..script.length) return script
        var start = span.startOffset
        while (start > 0 && script[start - 1] == ' ') start--
        var end = span.endOffset
        if (end < script.length && script[end] == '\n') end++
        else if (start > 0 && script[start - 1] == '\n') start--
        return script.substring(0, start) + script.substring(end)
    }

    private data class EndpointPair(
        val fromX: Float,
        val fromY: Float,
        val toX: Float,
        val toY: Float
    )

    private data class ResolvedTargetBox(
        val rect: VisualRect,
        val aimX: Float,
        val aimY: Float
    )

    private fun resolveTargetAnchor(
        ref: TargetRef,
        anchors: Map<String, AnchorBounds>,
        diagnostics: MutableList<Diagnostic>,
        line: Int
    ): AnchorBounds {
        val base = anchors[ref.id]
        if (base == null) {
            diagnostics.add(
                Diagnostic(
                    line = line,
                    colStart = 1,
                    colEnd = 10,
                    message = "Reference '#id:${ref.id}' not found yet",
                    hint = "Add #id:${ref.id} to an earlier element in the script",
                    severity = DiagnosticSeverity.WARNING
                )
            )
            return AnchorBounds(960f, 540f, 120f, 120f)
        }
        val subIdx = ref.index
        if (subIdx != null && base.subAnchors.isNotEmpty()) {
            return base.subAnchors.getOrElse(subIdx.coerceIn(0, base.subAnchors.lastIndex)) { base }
        }
        return base
    }

    private fun resolveTargetBox(
        ref: TargetRef,
        anchors: Map<String, AnchorBounds>,
        opsById: Map<String, TimelineOp>,
        diagnostics: MutableList<Diagnostic>,
        line: Int,
        includeBarValueClearance: Boolean = false
    ): ResolvedTargetBox {
        val base = anchors[ref.id]
        if (base == null) {
            resolveTargetAnchor(ref, anchors, diagnostics, line)
            return ResolvedTargetBox(VisualRect(900f, 480f, 1020f, 600f), 960f, 540f)
        }
        val targetOp = opsById[ref.id]
        val subIdx = ref.index
        if (subIdx != null && base.subAnchors.isNotEmpty()) {
            val sub = base.subAnchors.getOrElse(subIdx.coerceIn(0, base.subAnchors.lastIndex)) { base }
            val chartKind = (targetOp?.payload as? OpPayload.Chart)?.kind
            val barValueClearance = if (includeBarValueClearance && chartKind == ChartKind.BAR) 30f else 0f
            val rect = VisualRect(
                left = sub.cx - sub.width * 0.5f,
                top = sub.cy - sub.height * 0.5f - barValueClearance,
                right = sub.cx + sub.width * 0.5f,
                bottom = sub.cy + sub.height * 0.5f
            )
            return ResolvedTargetBox(rect, sub.cx, sub.cy)
        }
        val visual = targetOp?.let { computeVisualRect(it, includeCaption = true) }
            ?: VisualRect(
                left = base.cx - base.width * 0.5f,
                top = base.cy - base.height * 0.5f,
                right = base.cx + base.width * 0.5f,
                bottom = base.cy + base.height * 0.5f
            )
        return ResolvedTargetBox(visual, visual.centerX, visual.centerY)
    }

    private fun rayRectExitDistance(
        ox: Float,
        oy: Float,
        ux: Float,
        uy: Float,
        rect: VisualRect,
        pad: Float
    ): Float {
        val l = rect.left - pad
        val r = rect.right + pad
        val t = rect.top - pad
        val b = rect.bottom + pad
        val tx = when {
            ux > 1e-5f -> ((r - ox) / ux).coerceAtLeast(0f)
            ux < -1e-5f -> ((l - ox) / ux).coerceAtLeast(0f)
            else -> Float.POSITIVE_INFINITY
        }
        val ty = when {
            uy > 1e-5f -> ((b - oy) / uy).coerceAtLeast(0f)
            uy < -1e-5f -> ((t - oy) / uy).coerceAtLeast(0f)
            else -> Float.POSITIVE_INFINITY
        }
        return minOf(tx, ty)
    }

    private fun clipConnectEndpoints(
        fromBox: ResolvedTargetBox,
        toBox: ResolvedTargetBox,
        pad: Float
    ): EndpointPair {
        val dx = toBox.aimX - fromBox.aimX
        val dy = toBox.aimY - fromBox.aimY
        val dist = kotlin.math.hypot(dx, dy)
        if (dist <= 1f) {
            return EndpointPair(fromBox.aimX, fromBox.aimY, toBox.aimX, toBox.aimY)
        }
        val ux = dx / dist
        val uy = dy / dist
        val rawExitA = rayRectExitDistance(fromBox.aimX, fromBox.aimY, ux, uy, fromBox.rect, pad)
        val rawExitB = rayRectExitDistance(toBox.aimX, toBox.aimY, -ux, -uy, toBox.rect, pad)
        val minShaft = 24f
        val (exitA, exitB) = if (rawExitA + rawExitB <= dist - minShaft) {
            rawExitA to rawExitB
        } else {
            val available = (dist - minShaft).coerceAtLeast(0f)
            val sum = (rawExitA + rawExitB).coerceAtLeast(1f)
            (rawExitA * (available / sum)) to (rawExitB * (available / sum))
        }
        return EndpointPair(
            fromX = fromBox.aimX + ux * exitA,
            fromY = fromBox.aimY + uy * exitA,
            toX = toBox.aimX - ux * exitB,
            toY = toBox.aimY - uy * exitB
        )
    }

    private fun computeChartSubAnchors(
        kind: ChartKind,
        entries: List<ChartEntry>,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        hasTitle: Boolean = false
    ): List<AnchorBounds> {
        if (entries.isEmpty()) return emptyList()
        val maxVal = (entries.maxOfOrNull { it.value } ?: 1f).coerceAtLeast(0.001f)
        val left = cx - w / 2f
        val titleReserve = if (hasTitle) 46f else 0f
        val top = cy - h / 2f + titleReserve
        val effectiveH = (h - titleReserve).coerceAtLeast(120f)
        val bottom = cy + h / 2f

        return when (kind) {
            ChartKind.BAR, ChartKind.HISTOGRAM -> {
                val baseY = bottom - effectiveH * 0.14f
                val chartH = effectiveH * 0.74f
                val step = w / entries.size
                val barW = step * 0.56f
                entries.mapIndexed { i, e ->
                    val ratio = (e.value / maxVal).coerceIn(0f, 1f)
                    val fullH = chartH * ratio
                    val barCx = left + step * i + step / 2f
                    val barTopY = baseY - fullH
                    AnchorBounds(barCx, barTopY + fullH / 2f, barW, fullH.coerceAtLeast(8f))
                }
            }
            ChartKind.LINE, ChartKind.AREA, ChartKind.SCATTER, ChartKind.BOX_PLOT -> {
                val baseY = bottom - effectiveH * 0.14f
                val chartH = effectiveH * 0.72f
                val step = w / (entries.size - 1).coerceAtLeast(1)
                entries.mapIndexed { i, e ->
                    val ratio = (e.value / maxVal).coerceIn(0f, 1f)
                    val px = left + step * i
                    val py = baseY - ratio * chartH
                    AnchorBounds(px, py, 22f, 22f)
                }
            }
            ChartKind.HBAR -> {
                val labelW = w * 0.24f
                val maxBarW = w * 0.64f
                val step = (effectiveH * 0.86f) / entries.size
                val barH = step * 0.55f
                entries.mapIndexed { i, e ->
                    val ratio = (e.value / maxVal).coerceIn(0f, 1f)
                    val bw = maxBarW * ratio
                    val by = top + effectiveH * 0.08f + step * i + (step - barH) / 2f
                    AnchorBounds(left + labelW + bw / 2f, by + barH / 2f, bw.coerceAtLeast(8f), barH)
                }
            }
            ChartKind.DONUT, ChartKind.PIE -> {
                val total = entries.sumOf { it.value.toDouble() }.toFloat().coerceAtLeast(0.001f)
                val cols = entries.size.coerceIn(1, 3)
                val legendRows = kotlin.math.ceil(entries.size / cols.toFloat()).toInt().coerceAtLeast(1)
                val legendSpace = legendRows * 34f + 22f
                val pieCenterY = top + (effectiveH - legendSpace) * 0.5f
                val radius = minOf(w, (effectiveH - legendSpace).coerceAtLeast(80f)) * 0.40f
                val anchorR = if (kind == ChartKind.DONUT) radius else radius * 0.68f
                val boxDim = (radius * 0.36f).coerceAtLeast(36f)
                var angleDeg = -90f
                entries.map { e ->
                    val sweep = (e.value / total) * 360f
                    val midRad = Math.toRadians((angleDeg + sweep / 2f).toDouble())
                    angleDeg += sweep
                    AnchorBounds(
                        cx + (kotlin.math.cos(midRad) * anchorR).toFloat(),
                        pieCenterY + (kotlin.math.sin(midRad) * anchorR).toFloat(),
                        boxDim,
                        boxDim
                    )
                }
            }
            ChartKind.TABLE -> {
                val totalRows = entries.size + 1
                val rowH = effectiveH / totalRows
                entries.mapIndexed { i, _ ->
                    val ry = top + (i + 1) * rowH
                    AnchorBounds(cx, ry + rowH / 2f, w * 0.9f, rowH)
                }
            }
            ChartKind.GAUGE -> {
                listOf(AnchorBounds(cx, top + effectiveH * 0.55f, minOf(w, effectiveH) * 0.65f, minOf(w, effectiveH) * 0.65f))
            }
            ChartKind.FUNNEL -> {
                val stepH = effectiveH / entries.size.coerceAtLeast(1)
                entries.mapIndexed { i, e ->
                    val ratio = (e.value / maxVal).coerceIn(0.25f, 1f)
                    val fy = top + stepH * i + stepH * 0.5f
                    AnchorBounds(cx, fy, w * 0.85f * ratio, stepH * 0.82f)
                }
            }
            ChartKind.TIMELINE -> {
                val step = w / entries.size.coerceAtLeast(1)
                val nodeY = top + effectiveH * 0.45f
                entries.mapIndexed { i, _ ->
                    val nx = left + step * i + step * 0.5f
                    AnchorBounds(nx, nodeY, 44f, 44f)
                }
            }
            ChartKind.KPI -> {
                val cols = entries.size.coerceIn(1, 3)
                val rows = kotlin.math.ceil(entries.size / cols.toFloat()).toInt().coerceAtLeast(1)
                val cellW = w / cols
                val cellH = effectiveH / rows
                entries.mapIndexed { i, _ ->
                    val r = i / cols
                    val c = i % cols
                    AnchorBounds(left + c * cellW + cellW * 0.5f, top + r * cellH + cellH * 0.5f, cellW * 0.9f, cellH * 0.85f)
                }
            }
        }
    }

    private fun resolvePoint(
        point: PointExpr?,
        w: Int,
        h: Int,
        defaultX: Float,
        defaultY: Float
    ): Pair<Float, Float> {
        if (point == null) return defaultX to defaultY
        val rx = if (point.x.isPercent) (point.x.value / 100f) * w else point.x.value
        val ry = if (point.y.isPercent) (point.y.value / 100f) * h else point.y.value
        return rx to ry
    }

    private fun clampPoint(x: Float, y: Float, w: Int, h: Int, margin: Float): Pair<Float, Float> =
        x.coerceIn(margin, (w - margin).coerceAtLeast(margin)) to
            y.coerceIn(margin, (h - margin).coerceAtLeast(margin))

    private fun parseSizePair(raw: String?): Pair<Float, Float>? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split(",")
        if (parts.size != 2) return null
        val a = parts[0].removeSuffix("%").toFloatOrNull() ?: return null
        val b = parts[1].removeSuffix("%").toFloatOrNull() ?: return null
        return a to b
    }

    fun parseColorOrDefault(raw: String?, fallback: Int): Int {
        if (raw.isNullOrBlank()) return fallback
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
                else -> fallback
            }
        } catch (_: Exception) {
            fallback
        }
    }

    private fun parseColorValidated(
        raw: String?,
        fallback: Int,
        line: Int,
        diagnostics: MutableList<Diagnostic>
    ): Int {
        if (raw.isNullOrBlank()) return fallback
        val hex = raw.trim().removePrefix("#")
        val valid = (hex.length == 3 || hex.length == 6 || hex.length == 8) &&
            hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        if (!valid) {
            diagnostics.add(
                Diagnostic(
                    line = line,
                    colStart = 1,
                    colEnd = raw.length + 1,
                    message = "Invalid hex color '$raw'",
                    hint = "Use #RGB, #RRGGBB, or #AARRGGBB",
                    severity = DiagnosticSeverity.ERROR,
                    code = "INVALID_COLOR",
                    suggestedFix = "Replace '$raw' with a valid hex color like #1F2937"
                )
            )
            return fallback
        }
        return parseColorOrDefault(raw, fallback)
    }

    private fun runPostCompileQualityChecks(
        ops: List<TimelineOp>,
        scenes: List<SceneIR>,
        logicalW: Int,
        logicalH: Int,
        diagnostics: MutableList<Diagnostic>
    ) {
        val sceneMap = scenes.associateBy { it.index }
        val cardById = ops.mapNotNull { op ->
            val card = op.payload as? OpPayload.Card ?: return@mapNotNull null
            op.opId to card
        }.toMap()
        for (op in ops) {
            val rect = computeVisualRect(op, includeCaption = true)
            if (rect != null) {
                if (rect.right < 0f || rect.left > logicalW.toFloat() || rect.bottom < 0f || rect.top > logicalH.toFloat()) {
                    diagnostics.add(
                        Diagnostic(
                            line = op.line,
                            colStart = 1,
                            colEnd = 10,
                            message = "Element '${op.opId}' is completely off-canvas",
                            hint = "Move element inside (0..$logicalW, 0..$logicalH)",
                            severity = DiagnosticSeverity.WARNING,
                            code = "OFF_CANVAS",
                            suggestedFix = "Adjust 'at (x, y)' to keep '${op.opId}' within canvas bounds"
                        )
                    )
                } else if (rect.left < 0f || rect.right > logicalW.toFloat() || rect.top < 0f || rect.bottom > logicalH.toFloat()) {
                    diagnostics.add(
                        Diagnostic(
                            line = op.line,
                            colStart = 1,
                            colEnd = 10,
                            message = "Element '${op.opId}' extends outside canvas bounds",
                            hint = "Keep elements within 24px safe margin of 0..$logicalW x 0..$logicalH",
                            severity = DiagnosticSeverity.WARNING,
                            code = "SAFE_ZONE_MARGIN",
                            suggestedFix = "Reduce size/width or adjust 'at (x, y)' for '${op.opId}'"
                        )
                    )
                }
            }

            val sceneBg = sceneMap[op.sceneIndex]?.bgColorArgb ?: continue
            val parentCard = op.parentId?.let { cardById[it] }
            val containerBg = if (parentCard != null && ((parentCard.fillArgb ushr 24) and 0xFF) > 0) {
                compositeOver(parentCard.fillArgb, sceneBg)
            } else {
                sceneBg
            }
            when (val p = op.payload) {
                is OpPayload.Text -> {
                    if (p.fontSize < 16f) {
                        diagnostics.add(
                            Diagnostic(
                                line = op.line,
                                colStart = 1,
                                colEnd = 10,
                                message = "Text '${op.opId}' font size ${p.fontSize.toInt()}px is too small for mobile/video legibility",
                                hint = "Use size:20 or larger",
                                severity = DiagnosticSeverity.WARNING,
                                code = "SMALL_FONT_SIZE",
                                suggestedFix = "Increase size to at least 20"
                            )
                        )
                    }
                    val bg = if ((p.highlightArgb ushr 24) > 0) compositeOver(p.highlightArgb, containerBg) else containerBg
                    if (contrastRatio(compositeOver(p.colorArgb, bg), bg) < 2.2) {
                        diagnostics.add(
                            Diagnostic(
                                line = op.line,
                                colStart = 1,
                                colEnd = 10,
                                message = "Low color contrast on text '${op.opId}'",
                                hint = "Increase contrast between text color and background",
                                severity = DiagnosticSeverity.WARNING,
                                code = "LOW_CONTRAST",
                                suggestedFix = "Choose a darker or lighter text color with >= 3:1 contrast"
                            )
                        )
                    }
                }
                is OpPayload.Formula -> {
                    if (contrastRatio(compositeOver(p.colorArgb, containerBg), containerBg) < 2.2) {
                        diagnostics.add(
                            Diagnostic(
                                line = op.line,
                                colStart = 1,
                                colEnd = 10,
                                message = "Low color contrast on formula '${op.opId}'",
                                hint = "Increase contrast between formula color and background",
                                severity = DiagnosticSeverity.WARNING,
                                code = "LOW_CONTRAST",
                                suggestedFix = "Choose a darker or lighter formula color with >= 3:1 contrast"
                            )
                        )
                    }
                }
                is OpPayload.DrawSvg -> {
                    if (contrastRatio(compositeOver(p.colorArgb, containerBg), containerBg) < 1.8) {
                        diagnostics.add(
                            Diagnostic(
                                line = op.line,
                                colStart = 1,
                                colEnd = 10,
                                message = "Low color contrast on '${op.opId}' against background",
                                severity = DiagnosticSeverity.WARNING,
                                code = "LOW_CONTRAST",
                                suggestedFix = "Use a higher-contrast color for '${op.opId}'"
                            )
                        )
                    }
                }
                else -> Unit
            }
        }
    }

    private fun compositeOver(fgArgb: Int, bgArgb: Int): Int {
        val a = ((fgArgb ushr 24) and 0xFF) / 255.0
        if (a >= 0.999) return fgArgb
        if (a <= 0.001) return bgArgb
        val invA = 1.0 - a
        val r = (((fgArgb ushr 16) and 0xFF) * a + ((bgArgb ushr 16) and 0xFF) * invA).toInt().coerceIn(0, 255)
        val g = (((fgArgb ushr 8) and 0xFF) * a + ((bgArgb ushr 8) and 0xFF) * invA).toInt().coerceIn(0, 255)
        val b = ((fgArgb and 0xFF) * a + (bgArgb and 0xFF) * invA).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
        fun relLum(argb: Int): Double {
            fun ch(c: Int): Double {
                val s = c / 255.0
                return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
            }
            val r = ch((argb ushr 16) and 0xFF)
            val g = ch((argb ushr 8) and 0xFF)
            val b = ch(argb and 0xFF)
            return 0.2126 * r + 0.7152 * g + 0.0722 * b
        }
        val l1 = relLum(fgArgb)
        val l2 = relLum(bgArgb)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun resolveTheme(name: String): ThemeDefaults = when (name.lowercase()) {
        "dark_slate" -> ThemeDefaults(
            bgArgb = 0xFF0F172A.toInt(),
            inkArgb = 0xFFF8FAFC.toInt(),
            accentArgb = 0xFF38BDF8.toInt(),
            secondaryArgb = 0xFFFB7185.toInt()
        )
        "blueprint" -> ThemeDefaults(
            bgArgb = 0xFF0C2D48.toInt(),
            inkArgb = 0xFFF0F9FF.toInt(),
            accentArgb = 0xFF38BDF8.toInt(),
            secondaryArgb = 0xFFFDE047.toInt()
        )
        "chalkboard" -> ThemeDefaults(
            bgArgb = 0xFF1A2E22.toInt(),
            inkArgb = 0xFFF8FAFC.toInt(),
            accentArgb = 0xFF34D399.toInt(),
            secondaryArgb = 0xFFFBBF24.toInt()
        )
        "kraft_paper" -> ThemeDefaults(
            bgArgb = 0xFFE6D5B8.toInt(),
            inkArgb = 0xFF292524.toInt(),
            accentArgb = 0xFFB45309.toInt(),
            secondaryArgb = 0xFF15803D.toInt()
        )
        "midnight_oled" -> ThemeDefaults(
            bgArgb = 0xFF090D16.toInt(),
            inkArgb = 0xFFF8FAFC.toInt(),
            accentArgb = 0xFF818CF8.toInt(),
            secondaryArgb = 0xFF2DD4BF.toInt()
        )
        "warm_paper" -> ThemeDefaults(
            bgArgb = 0xFFFBF7EE.toInt(),
            inkArgb = 0xFF1F2421.toInt(),
            accentArgb = 0xFF2B6CB0.toInt(),
            secondaryArgb = 0xFFD97706.toInt()
        )
        "notebook_paper" -> ThemeDefaults(
            bgArgb = 0xFFFAF6EC.toInt(),
            inkArgb = 0xFF1E242B.toInt(),
            accentArgb = 0xFF2C5282.toInt(),
            secondaryArgb = 0xFFD97706.toInt()
        )
        "notebook_dark" -> ThemeDefaults(
            bgArgb = 0xFF141821.toInt(),
            inkArgb = 0xFFF1F5F9.toInt(),
            accentArgb = 0xFF60A5FA.toInt(),
            secondaryArgb = 0xFFF59E0B.toInt()
        )
        "pastel_kids" -> ThemeDefaults(
            bgArgb = 0xFFFFF5EE.toInt(),
            inkArgb = 0xFF2D3142.toInt(),
            accentArgb = 0xFFFF6B6B.toInt(),
            secondaryArgb = 0xFF4ECDC4.toInt()
        )
        "bold_comic" -> ThemeDefaults(
            bgArgb = 0xFFFFFFFF.toInt(),
            inkArgb = 0xFF111111.toInt(),
            accentArgb = 0xFFEF233C.toInt(),
            secondaryArgb = 0xFF2563EB.toInt()
        )
        "minimal_corporate" -> ThemeDefaults(
            bgArgb = 0xFFF8FAFC.toInt(),
            inkArgb = 0xFF0F172A.toInt(),
            accentArgb = 0xFF1D4ED8.toInt(),
            secondaryArgb = 0xFF0F766E.toInt()
        )
        "cyber_neon" -> ThemeDefaults(
            bgArgb = 0xFF0B0F1A.toInt(),
            inkArgb = 0xFFF1F5F9.toInt(),
            accentArgb = 0xFF22D3EE.toInt(),
            secondaryArgb = 0xFFF43F5E.toInt()
        )
        "sepia_vintage" -> ThemeDefaults(
            bgArgb = 0xFFF4ECD8.toInt(),
            inkArgb = 0xFF3B2F2F.toInt(),
            accentArgb = 0xFFB45309.toInt(),
            secondaryArgb = 0xFF9A3412.toInt()
        )
        "mint_studio" -> ThemeDefaults(
            bgArgb = 0xFFF0FDF4.toInt(),
            inkArgb = 0xFF14532D.toInt(),
            accentArgb = 0xFF059669.toInt(),
            secondaryArgb = 0xFF0284C7.toInt()
        )
        "clinical_lab" -> ThemeDefaults(
            bgArgb = 0xFFF8FAFC.toInt(),
            inkArgb = 0xFF0F172A.toInt(),
            accentArgb = 0xFF0891B2.toInt(),
            secondaryArgb = 0xFF059669.toInt()
        )
        "nature_doc" -> ThemeDefaults(
            bgArgb = 0xFF14261C.toInt(),
            inkArgb = 0xFFF5F5F0.toInt(),
            accentArgb = 0xFF4ADE80.toInt(),
            secondaryArgb = 0xFFFBBF24.toInt()
        )
        else -> ThemeDefaults(
            bgArgb = 0xFFFAFAFA.toInt(),
            inkArgb = 0xFF181C24.toInt(),
            accentArgb = 0xFF3B5BDB.toInt(),
            secondaryArgb = 0xFFE03131.toInt()
        )
    }

    private fun parseVisualStyle(props: Map<String, String>): VisualStyle {
        val material = MaterialKind.fromDsl(props["material"])
        val shadow = ShadowStyle.fromDsl(props["shadow"])
        val sticker = props["sticker"]?.equals("true", ignoreCase = true) == true
        val stickerColor = parseColorOrDefault(props["sticker_color"], 0xFFFFFFFF.toInt())
        val stickerOuter = props["sticker_outer"]?.let { parseColorOrDefault(it, 0xFF2C5282.toInt()) }
        val opacity = props["opacity"]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f
        val rotationDeg = props["rotate"]?.toFloatOrNull()?.coerceIn(-360f, 360f) ?: 0f
        return VisualStyle(
            material = material,
            shadow = shadow,
            sticker = sticker,
            stickerColorArgb = stickerColor,
            stickerOuterColorArgb = stickerOuter,
            opacity = opacity,
            rotationDeg = rotationDeg
        )
    }

    private data class VisualRect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val width: Float get() = (right - left).coerceAtLeast(0f)
        val height: Float get() = (bottom - top).coerceAtLeast(0f)
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
        val area: Float get() = width * height
    }

    private data class VisibleOpWindow(
        val op: TimelineOp,
        val visibleStartNs: Long,
        val visibleEndNs: Long,
        val rect: VisualRect
    )

    private fun detectOverlaps(
        source: String,
        scenes: List<SceneIR>,
        ops: List<TimelineOp>
    ): List<OverlapIssue> {
        if (ops.isEmpty() || scenes.isEmpty()) return emptyList()
        val lines = source.split('\n')
        val sceneMap = scenes.associateBy { it.index }
        val opsByScene = ops.groupBy { it.sceneIndex }
        val conflictMap = linkedMapOf<Int, MutableList<VisibleOpWindow>>()
        val windowByLine = linkedMapOf<Int, VisibleOpWindow>()

        for ((sceneIdx, sceneOps) in opsByScene) {
            val scene = sceneMap[sceneIdx] ?: continue
            val erases = sceneOps.filter { it.payload is OpPayload.Erase }

            val visibleOps = sceneOps.mapNotNull { op ->
                val rect = computeVisualRect(op, includeCaption = true) ?: return@mapNotNull null
                val eraseEndNs = erases
                    .filter { er ->
                        val payload = er.payload as OpPayload.Erase
                        er.startNs >= op.startNs && (payload.eraseAll || payload.targetOpId == op.opId)
                    }
                    .minOfOrNull { it.endNs }
                    ?: scene.endNs
                val visEnd = eraseEndNs.coerceAtMost(scene.endNs)
                if (visEnd <= op.startNs) return@mapNotNull null
                VisibleOpWindow(op, op.startNs, visEnd, rect)
            }

            for (i in visibleOps.indices) {
                val a = visibleOps[i]
                for (j in (i + 1) until visibleOps.size) {
                    val b = visibleOps[j]
                    if (a.op.line == b.op.line) continue
                    val overlapTimeNs = minOf(a.visibleEndNs, b.visibleEndNs) - maxOf(a.visibleStartNs, b.visibleStartNs)
                    if (overlapTimeNs <= 50_000_000L) continue

                    val interL = maxOf(a.rect.left, b.rect.left)
                    val interT = maxOf(a.rect.top, b.rect.top)
                    val interR = minOf(a.rect.right, b.rect.right)
                    val interB = minOf(a.rect.bottom, b.rect.bottom)
                    val interW = interR - interL
                    val interH = interB - interT
                    if (interW <= 8f || interH <= 8f) continue

                    val minArea = minOf(a.rect.area, b.rect.area).coerceAtLeast(1f)
                    val interArea = interW * interH
                    if (interArea / minArea >= 0.03f || minOf(interW, interH) >= 16f) {
                        conflictMap.getOrPut(a.op.line) { mutableListOf() }.add(b)
                        conflictMap.getOrPut(b.op.line) { mutableListOf() }.add(a)
                        windowByLine.putIfAbsent(a.op.line, a)
                        windowByLine.putIfAbsent(b.op.line, b)
                    }
                }
            }
        }

        return conflictMap.entries
            .sortedBy { it.key }
            .mapNotNull { (lineNum, peerWindows) ->
                val win = windowByLine[lineNum] ?: return@mapNotNull null
                val op = win.op
                val scene = sceneMap[op.sceneIndex] ?: return@mapNotNull null
                val rawLine = lines.getOrNull(lineNum - 1).orEmpty()
                val leadingIndent = rawLine.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
                val trimmed = rawLine.trim()
                val lineCode = trimmed.ifEmpty {
                    val span = op.sourceSpan
                    if (span.startOffset in 0..source.length && span.endOffset in span.startOffset..source.length) {
                        source.substring(span.startOffset, span.endOffset).trim()
                    } else op.opId
                }
                val distinctPeers = peerWindows.distinctBy { it.op.line }.sortedBy { it.op.line }
                val peerList = distinctPeers.map { it.op.line }
                val peerSummary = peerList.joinToString(", ") { "L$it" }
                val causeSpans = extractCauseSpans(
                    op = op,
                    myRect = win.rect,
                    rawLine = rawLine.ifEmpty { lineCode },
                    leadingIndent = if (rawLine.isNotEmpty()) leadingIndent else 0,
                    lineCode = lineCode,
                    peers = distinctPeers,
                    peerSummary = peerSummary
                )
                OverlapIssue(
                    line = lineNum,
                    sceneId = scene.id,
                    sceneIndex = scene.index,
                    opId = op.opId,
                    startNs = op.startNs,
                    sourceSpan = op.sourceSpan,
                    lineCode = lineCode,
                    overlappingWithLines = peerList,
                    summary = "Overlaps with $peerSummary",
                    causeSpans = causeSpans
                )
            }
    }

    private fun extractCauseSpans(
        op: TimelineOp,
        myRect: VisualRect,
        rawLine: String,
        leadingIndent: Int,
        lineCode: String,
        peers: List<VisibleOpWindow>,
        peerSummary: String
    ): List<OverlapCauseSpan> {
        val candidates = mutableListOf<OverlapCauseSpan>()

        fun addRawMatch(rawStart: Int, rawEnd: Int, reason: String) {
            if (rawStart < 0 || rawEnd <= rawStart || rawEnd > rawLine.length) return
            val trimStart = (rawStart - leadingIndent).coerceIn(0, lineCode.length)
            val trimEnd = (rawEnd - leadingIndent).coerceIn(trimStart, lineCode.length)
            if (trimEnd <= trimStart) return
            val snippet = lineCode.substring(trimStart, trimEnd)
            // Avoid duplicating exact same range
            if (candidates.any { it.startCol == trimStart && it.endCol == trimEnd }) return
            candidates.add(
                OverlapCauseSpan(
                    startCol = trimStart,
                    endCol = trimEnd,
                    lineOffsetStart = rawStart,
                    lineOffsetEnd = rawEnd,
                    snippet = snippet,
                    reason = reason
                )
            )
        }

        // 1. Spatial position: `at (x, y)` or `at slot N`
        val atPosRegex = Regex("""\bat\s*(?:\([^)]*\)|slot\s*\d+)""", RegexOption.IGNORE_CASE)
        val atMatch = atPosRegex.find(rawLine)
        if (atMatch != null) {
            addRawMatch(
                atMatch.range.first,
                atMatch.range.last + 1,
                "position overlaps $peerSummary"
            )
        } else {
            // Missing explicit `at (...)` (default center or row/col slot)
            val cmdRegex = Regex(
                """\b(?:draw\s+(?:icon:\S+|svg:"[^"]*"|img:"[^"]*"|shape:\S+|\S+)|chart\s+\S+|counter\b|text\s+"[^"]*")""",
                RegexOption.IGNORE_CASE
            )
            cmdRegex.find(rawLine)?.let { m ->
                addRawMatch(
                    m.range.first,
                    m.range.last + 1,
                    "implicit/layout placement overlaps $peerSummary"
                )
            }
        }

        // 2. Scale / size / width / font size causing bounds expansion
        val hasLargeScale = when (val pl = op.payload) {
            is OpPayload.DrawSvg -> pl.scale > 1.05f
            is OpPayload.DrawImage -> pl.scale > 1.05f
            is OpPayload.Text -> pl.fontSize >= 48f || pl.maxWidth >= 600f
            is OpPayload.Chart -> true
            else -> false
        }
        val sizePropRegex = Regex("""\b(?:scale|size|width):(?:\([^)]*\)|\S+)""", RegexOption.IGNORE_CASE)
        for (m in sizePropRegex.findAll(rawLine)) {
            val key = m.value.substringBefore(':').lowercase()
            if (key == "scale" && !hasLargeScale) continue
            addRawMatch(
                m.range.first,
                m.range.last + 1,
                "$key expands bounds into $peerSummary"
            )
        }

        // 3. Caption / label collision check for icons & images
        val bodyOnlyRect = computeVisualRect(op, includeCaption = false)
        if (bodyOnlyRect != null && (op.payload is OpPayload.DrawSvg || op.payload is OpPayload.DrawImage || op.payload is OpPayload.Counter)) {
            val captionSpecificallyCollides = peers.any { peer ->
                val interL = maxOf(bodyOnlyRect.left, peer.rect.left)
                val interT = maxOf(bodyOnlyRect.top, peer.rect.top)
                val interR = minOf(bodyOnlyRect.right, peer.rect.right)
                val interB = minOf(bodyOnlyRect.bottom, peer.rect.bottom)
                val bodyIntersects = (interR - interL) > 8f && (interB - interT) > 8f
                val fullInterTop = maxOf(myRect.top, peer.rect.top)
                !bodyIntersects || fullInterTop >= bodyOnlyRect.bottom - 8f
            }
            if (captionSpecificallyCollides) {
                // Find the quoted caption after icon/svg/counter target
                val captionRegex = Regex("""(?:icon:\S+|svg:"[^"]*"|img:"[^"]*"|shape:\S+|to\s+\S+)\s+("[^"]*")""", RegexOption.IGNORE_CASE)
                val capMatch = captionRegex.find(rawLine)
                val group = capMatch?.groups?.get(1)
                if (group != null) {
                    addRawMatch(
                        group.range.first,
                        group.range.last + 1,
                        "caption text collides with $peerSummary"
                    )
                }
            }
        }

        // Fallback if nothing matched cleanly
        if (candidates.isEmpty() && lineCode.isNotEmpty()) {
            addRawMatch(leadingIndent, (leadingIndent + lineCode.length).coerceAtMost(rawLine.length), "element overlaps $peerSummary")
        }

        return candidates.sortedBy { it.startCol }
    }

    private data class IconObstacle(
        val op: TimelineOp,
        val visibleStartNs: Long,
        val visibleEndNs: Long,
        val bodyRect: VisualRect,
        val protectedRect: VisualRect
    )

    private fun resolveSceneTextIconCollisions(
        ops: MutableList<TimelineOp>,
        sceneOpsStartIdx: Int,
        sceneEndNs: Long,
        logicalW: Int,
        logicalH: Int,
        anchors: MutableMap<String, AnchorBounds>,
        opsById: MutableMap<String, TimelineOp>,
        calloutTargets: Map<String, Pair<TargetRef, Boolean>>,
        connectTargets: Map<String, Pair<TargetRef, TargetRef>>
    ) {
        if (sceneOpsStartIdx >= ops.size) return
        val erases = (sceneOpsStartIdx until ops.size)
            .map { ops[it] }
            .filter { it.payload is OpPayload.Erase }

        fun visibilityWindow(op: TimelineOp): Pair<Long, Long>? {
            val eraseEndNs = erases
                .filter { er ->
                    val p = er.payload as OpPayload.Erase
                    er.startNs >= op.startNs && (p.eraseAll || p.targetOpId == op.opId)
                }
                .minOfOrNull { it.endNs }
                ?: sceneEndNs
            val visEnd = eraseEndNs.coerceAtMost(sceneEndNs)
            return if (visEnd <= op.startNs) null else (op.startNs to visEnd)
        }

        val iconObstacles = mutableListOf<IconObstacle>()
        for (idx in sceneOpsStartIdx until ops.size) {
            val op = ops[idx]
            val isIcon = when (val pl = op.payload) {
                is OpPayload.DrawSvg -> pl.asset !is AssetRef.Shape
                is OpPayload.DrawImage -> true
                else -> false
            }
            if (!isIcon) continue
            val (visStart, visEnd) = visibilityWindow(op) ?: continue
            val bodyRect = computeVisualRect(op, includeCaption = false) ?: continue
            val fullRect = computeVisualRect(op, includeCaption = true) ?: continue
            val drawSize = minOf(op.bounds.width, op.bounds.height)
            val dynPad = when (val pl = op.payload) {
                is OpPayload.DrawSvg -> {
                    val normToLogical = drawSize / 1000f
                    val scaleDampener = IconLayoutMetrics.scaleDampener(pl.scale)
                    val effectiveStroke = maxOf(pl.strokeWidth, 46f * scaleDampener * normToLogical, 1.6f)
                    IconLayoutMetrics.externalTextPadding(drawSize, effectiveStroke)
                }
                is OpPayload.DrawImage -> IconLayoutMetrics.imageCaptionGap(drawSize).coerceAtLeast(16f)
                else -> 20f
            }
            val hasCaption = when (val pl = op.payload) {
                is OpPayload.DrawSvg -> !pl.label.isNullOrBlank()
                is OpPayload.DrawImage -> !pl.label.isNullOrBlank()
                else -> false
            }
            val bottomPad = if (hasCaption) maxOf(dynPad * 0.55f, 20f) else dynPad
            val protectedRect = VisualRect(
                left = fullRect.left - dynPad,
                top = fullRect.top - dynPad,
                right = fullRect.right + dynPad,
                bottom = fullRect.bottom + bottomPad
            )
            iconObstacles.add(IconObstacle(op, visStart, visEnd, bodyRect, protectedRect))
        }
        if (iconObstacles.isEmpty()) return

        // Track mutable non-icon obstacle windows by list index in `ops` so relocated items
        // also avoid colliding with charts, counters, and sibling texts/callouts.
        val otherWindowByIdx = linkedMapOf<Int, VisibleOpWindow>()
        for (idx in sceneOpsStartIdx until ops.size) {
            val op = ops[idx]
            when (op.payload) {
                is OpPayload.Chart, is OpPayload.Counter, is OpPayload.Text, is OpPayload.Callout -> {
                    val (visStart, visEnd) = visibilityWindow(op) ?: continue
                    val rect = computeVisualRect(op, includeCaption = true) ?: continue
                    otherWindowByIdx[idx] = VisibleOpWindow(op, visStart, visEnd, rect)
                }
                else -> Unit
            }
        }

        val movedOpIds = mutableSetOf<String>()
        val dummyDiagnostics = mutableListOf<Diagnostic>()

        for (idx in sceneOpsStartIdx until ops.size) {
            val op = ops[idx]
            if (op.payload !is OpPayload.Text && op.payload !is OpPayload.Callout) continue
            val (visStart, visEnd) = visibilityWindow(op) ?: continue
            val origRect = computeVisualRect(op, includeCaption = true) ?: continue

            val activeIcons = iconObstacles.filter { icon ->
                minOf(visEnd, icon.visibleEndNs) - maxOf(visStart, icon.visibleStartNs) > 50_000_000L
            }
            if (activeIcons.isEmpty()) continue

            val collidingIcons = activeIcons.filter { rectIntersectionArea(origRect, it.protectedRect) > 1f }
            if (collidingIcons.isEmpty()) continue

            val activeOthers = otherWindowByIdx.entries
                .filter { (otherIdx, otherWin) ->
                    otherIdx != idx &&
                        minOf(visEnd, otherWin.visibleEndNs) - maxOf(visStart, otherWin.visibleStartNs) > 50_000_000L
                }
                .map { it.value.rect }

            val (bestCx, bestCy) = findNonOverlappingCenter(
                origRect = origRect,
                collidingIcons = collidingIcons,
                activeIcons = activeIcons,
                activeOthers = activeOthers,
                logicalW = logicalW,
                logicalH = logicalH
            )

            val deltaX = bestCx - origRect.centerX
            val deltaY = bestCy - origRect.centerY

            when (val pl = op.payload) {
                is OpPayload.Text -> {
                    val updatedBounds = op.bounds.copy(
                        cx = op.bounds.cx + deltaX,
                        cy = op.bounds.cy + deltaY
                    )
                    val updatedOp = op.copy(bounds = updatedBounds)
                    ops[idx] = updatedOp
                    anchors[op.opId] = updatedBounds
                    opsById[op.opId] = updatedOp
                    computeVisualRect(updatedOp, includeCaption = true)?.let { newRect ->
                        otherWindowByIdx[idx] = VisibleOpWindow(updatedOp, visStart, visEnd, newRect)
                    }
                    movedOpIds.add(op.opId)
                }
                is OpPayload.Callout -> {
                    val newFromX = bestCx
                    val newFromY = bestCy
                    val targetEntry = calloutTargets[op.opId]
                    val (toX, toY) = if (targetEntry != null) {
                        val (targetRef, targetResolved) = targetEntry
                        val targetBox = resolveTargetBox(
                            ref = targetRef,
                            anchors = anchors,
                            opsById = opsById,
                            diagnostics = dummyDiagnostics,
                            line = op.line,
                            includeBarValueClearance = true
                        )
                        val clipRect = if (targetResolved) {
                            targetBox.rect
                        } else {
                            // If fallback target landed inside an icon, stop arrowhead cleanly outside that icon
                            activeIcons.firstOrNull { icon ->
                                targetBox.aimX in icon.bodyRect.left..icon.bodyRect.right &&
                                    targetBox.aimY in icon.bodyRect.top..icon.bodyRect.bottom
                            }?.bodyRect ?: targetBox.rect
                        }
                        val dxToTarget = targetBox.aimX - newFromX
                        val dyToTarget = targetBox.aimY - newFromY
                        val distToTarget = kotlin.math.hypot(dxToTarget, dyToTarget)
                        val badgeHalfH = 28f
                        if (distToTarget > 1f) {
                            val ux = -dxToTarget / distToTarget
                            val uy = -dyToTarget / distToTarget
                            val exitTarget = rayRectExitDistance(
                                targetBox.aimX,
                                targetBox.aimY,
                                ux,
                                uy,
                                clipRect,
                                pad = 10f
                            ).coerceAtMost((distToTarget - (badgeHalfH + 26f)).coerceAtLeast(0f))
                            (targetBox.aimX + ux * exitTarget) to (targetBox.aimY + uy * exitTarget)
                        } else {
                            targetBox.aimX to targetBox.aimY
                        }
                    } else {
                        pl.toX to pl.toY
                    }
                    val updatedBounds = AnchorBounds(newFromX, newFromY, origRect.width, 58f)
                    val updatedPayload = pl.copy(
                        fromX = newFromX,
                        fromY = newFromY,
                        toX = toX,
                        toY = toY
                    )
                    val updatedOp = op.copy(bounds = updatedBounds, payload = updatedPayload)
                    ops[idx] = updatedOp
                    anchors[op.opId] = updatedBounds
                    opsById[op.opId] = updatedOp
                    computeVisualRect(updatedOp, includeCaption = true)?.let { newRect ->
                        otherWindowByIdx[idx] = VisibleOpWindow(updatedOp, visStart, visEnd, newRect)
                    }
                    movedOpIds.add(op.opId)
                }
            }
        }

        if (movedOpIds.isNotEmpty()) {
            for (idx in sceneOpsStartIdx until ops.size) {
                val op = ops[idx]
                val pl = op.payload as? OpPayload.Connect ?: continue
                val (fromRef, toRef) = connectTargets[op.opId] ?: continue
                if (fromRef.id !in movedOpIds && toRef.id !in movedOpIds) continue
                val boxA = resolveTargetBox(fromRef, anchors, opsById, dummyDiagnostics, op.line)
                val boxB = resolveTargetBox(toRef, anchors, opsById, dummyDiagnostics, op.line)
                val endpoints = clipConnectEndpoints(boxA, boxB, pad = 14f)
                val updatedBounds = AnchorBounds(
                    cx = (endpoints.fromX + endpoints.toX) * 0.5f,
                    cy = (endpoints.fromY + endpoints.toY) * 0.5f,
                    width = kotlin.math.abs(endpoints.toX - endpoints.fromX).coerceAtLeast(40f),
                    height = kotlin.math.abs(endpoints.toY - endpoints.fromY).coerceAtLeast(40f)
                )
                val updatedOp = op.copy(
                    bounds = updatedBounds,
                    payload = pl.copy(
                        fromX = endpoints.fromX,
                        fromY = endpoints.fromY,
                        toX = endpoints.toX,
                        toY = endpoints.toY
                    )
                )
                ops[idx] = updatedOp
                opsById[op.opId] = updatedOp
            }
        }
    }

    private fun rectIntersectionArea(a: VisualRect, b: VisualRect): Float {
        val iw = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val ih = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        return if (iw > 0f && ih > 0f) iw * ih else 0f
    }

    private fun findNonOverlappingCenter(
        origRect: VisualRect,
        collidingIcons: List<IconObstacle>,
        activeIcons: List<IconObstacle>,
        activeOthers: List<VisualRect>,
        logicalW: Int,
        logicalH: Int
    ): Pair<Float, Float> {
        val tw = origRect.width.coerceAtLeast(24f)
        val th = origRect.height.coerceAtLeast(20f)
        val safeMarginX = 24f
        val safeMarginY = 20f
        val minCx = (tw * 0.5f + safeMarginX).coerceAtMost(logicalW * 0.5f)
        val maxCx = (logicalW - tw * 0.5f - safeMarginX).coerceAtLeast(minCx)
        val minCy = (th * 0.5f + safeMarginY).coerceAtMost(logicalH * 0.5f)
        val maxCy = (logicalH - th * 0.5f - safeMarginY).coerceAtLeast(minCy)

        val clusterCenterY = collidingIcons.map { it.bodyRect.centerY }.average().toFloat()
        val candidates = LinkedHashSet<Pair<Float, Float>>()

        fun clampCenter(cx: Float, cy: Float): Pair<Float, Float> =
            cx.coerceIn(minCx, maxCx) to cy.coerceIn(minCy, maxCy)

        fun pushSweep(startX: Float, startY: Float, dx: Int, dy: Int) {
            var (cx, cy) = clampCenter(startX, startY)
            repeat(8) {
                val curRect = VisualRect(cx - tw * 0.5f, cy - th * 0.5f, cx + tw * 0.5f, cy + th * 0.5f)
                val hitIcon = activeIcons.firstOrNull { rectIntersectionArea(curRect, it.protectedRect) > 1f }
                if (hitIcon != null) {
                    val b = hitIcon.protectedRect
                    val (nx, ny) = when {
                        dy > 0 -> cx to (b.bottom + th * 0.5f + 2f)
                        dy < 0 -> cx to (b.top - th * 0.5f - 2f)
                        dx > 0 -> (b.right + tw * 0.5f + 2f) to cy
                        else -> (b.left - tw * 0.5f - 2f) to cy
                    }
                    val clamped = clampCenter(nx, ny)
                    candidates.add(clamped)
                    if (kotlin.math.abs(clamped.first - cx) < 0.5f && kotlin.math.abs(clamped.second - cy) < 0.5f) {
                        return
                    }
                    cx = clamped.first
                    cy = clamped.second
                } else {
                    val hitOther = activeOthers.firstOrNull { rectIntersectionArea(curRect, it) > 2f }
                    if (hitOther == null) {
                        candidates.add(cx to cy)
                        return
                    }
                    val (nx, ny) = when {
                        dy > 0 -> cx to (hitOther.bottom + th * 0.5f + 12f)
                        dy < 0 -> cx to (hitOther.top - th * 0.5f - 12f)
                        dx > 0 -> (hitOther.right + tw * 0.5f + 12f) to cy
                        else -> (hitOther.left - tw * 0.5f - 12f) to cy
                    }
                    val clamped = clampCenter(nx, ny)
                    candidates.add(clamped)
                    if (kotlin.math.abs(clamped.first - cx) < 0.5f && kotlin.math.abs(clamped.second - cy) < 0.5f) {
                        return
                    }
                    cx = clamped.first
                    cy = clamped.second
                }
            }
        }

        val dirs = listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)
        for ((dx, dy) in dirs) {
            pushSweep(origRect.centerX, origRect.centerY, dx, dy)
        }
        for (obs in collidingIcons) {
            val pr = obs.protectedRect
            candidates.add(clampCenter(pr.centerX, pr.bottom + th * 0.5f + 2f))
            candidates.add(clampCenter(pr.centerX, pr.top - th * 0.5f - 2f))
            candidates.add(clampCenter(pr.right + tw * 0.5f + 2f, pr.centerY))
            candidates.add(clampCenter(pr.left - tw * 0.5f - 2f, pr.centerY))
            for ((dx, dy) in dirs) {
                pushSweep(pr.centerX, pr.centerY, dx, dy)
            }
        }

        var bestCandidate = clampCenter(origRect.centerX, origRect.centerY)
        var bestBodyHit = true
        var bestPadHit = true
        var bestPadArea = Float.POSITIVE_INFINITY
        var bestOtherHit = true
        var bestOtherArea = Float.POSITIVE_INFINITY
        var bestDist = Float.POSITIVE_INFINITY

        for (cand in candidates) {
            val candRect = VisualRect(
                left = cand.first - tw * 0.5f,
                top = cand.second - th * 0.5f,
                right = cand.first + tw * 0.5f,
                bottom = cand.second + th * 0.5f
            )
            var bodyArea = 0f
            var padArea = 0f
            for (icon in activeIcons) {
                bodyArea += rectIntersectionArea(candRect, icon.bodyRect)
                padArea += rectIntersectionArea(candRect, icon.protectedRect)
            }
            var otherArea = 0f
            for (other in activeOthers) {
                otherArea += rectIntersectionArea(candRect, other)
            }

            val bodyHit = bodyArea > 0.5f
            val padHit = padArea > 0.5f
            val totalIconArea = bodyArea + padArea
            val otherHit = otherArea > 2f
            val sidePenalty = if (
                (origRect.centerY < clusterCenterY - 12f && cand.second > clusterCenterY) ||
                (origRect.centerY > clusterCenterY + 12f && cand.second < clusterCenterY)
            ) 180f else 0f
            val dist = kotlin.math.hypot(cand.first - origRect.centerX, cand.second - origRect.centerY) + sidePenalty

            val isBetter = when {
                bodyHit != bestBodyHit -> !bodyHit
                padHit != bestPadHit -> !padHit
                kotlin.math.abs(totalIconArea - bestPadArea) > 1f -> totalIconArea < bestPadArea
                otherHit != bestOtherHit -> !otherHit
                kotlin.math.abs(otherArea - bestOtherArea) > 2f -> otherArea < bestOtherArea
                else -> dist < bestDist
            }
            if (isBetter) {
                bestCandidate = cand
                bestBodyHit = bodyHit
                bestPadHit = padHit
                bestPadArea = totalIconArea
                bestOtherHit = otherHit
                bestOtherArea = otherArea
                bestDist = dist
            }
        }
        return bestCandidate
    }

    private fun computeVisualRect(op: TimelineOp, includeCaption: Boolean = true): VisualRect? {
        val b = op.bounds
        return when (val p = op.payload) {
            is OpPayload.DrawSvg -> {
                val drawSize = minOf(b.width, b.height)
                val half = drawSize * 0.5f
                val normToLogical = drawSize / 1000f
                val scaleDampener = IconLayoutMetrics.scaleDampener(p.scale)
                val effectiveStroke = maxOf(p.strokeWidth, 46f * scaleDampener * normToLogical, 1.6f)
                val strokePad = IconLayoutMetrics.svgStrokePad(effectiveStroke)
                var left = b.cx - half - strokePad
                var right = b.cx + half + strokePad
                val top = b.cy - half - strokePad
                var bottom = b.cy + half + strokePad
                if (includeCaption && !p.label.isNullOrBlank()) {
                    val textSize = IconLayoutMetrics.svgLabelTextSize(drawSize)
                    val iconVisualBottom = half + strokePad
                    val captionGap = IconLayoutMetrics.svgCaptionGap(drawSize, effectiveStroke)
                    bottom = b.cy + iconVisualBottom + captionGap + textSize * 1.25f
                    val halfCapW = (p.label.length * textSize * 0.56f) * 0.5f
                    left = minOf(left, b.cx - halfCapW)
                    right = maxOf(right, b.cx + halfCapW)
                }
                VisualRect(left, top, right, bottom)
            }
            is OpPayload.DrawImage -> {
                val halfW = b.width * 0.5f
                val halfH = b.height * 0.5f
                var left = b.cx - halfW
                var right = b.cx + halfW
                val top = b.cy - halfH
                var bottom = b.cy + halfH
                if (includeCaption && !p.label.isNullOrBlank()) {
                    val minDim = minOf(b.width, b.height)
                    val textSize = IconLayoutMetrics.imageLabelTextSize(minDim)
                    val captionGap = IconLayoutMetrics.imageCaptionGap(minDim)
                    bottom = b.cy + halfH + 3f + captionGap + textSize * 1.22f
                    val halfCapW = (p.label.length * textSize * 0.56f) * 0.5f
                    left = minOf(left, b.cx - halfCapW)
                    right = maxOf(right, b.cx + halfCapW)
                }
                VisualRect(left, top, right, bottom)
            }
            is OpPayload.Text -> estimateTextRect(b.cx, b.cy, p)
            is OpPayload.Counter -> {
                val maxSample = if (p.decimals == 0) {
                    "${p.prefix}${p.toValue.roundToInt()}${p.suffix}"
                } else {
                    "${p.prefix}%.${p.decimals}f${p.suffix}".format(java.util.Locale.US, p.toValue)
                }
                val numW = maxOf(maxSample.length * p.fontSize * 0.62f, p.fontSize * 1.4f)
                val labelTextSize = (p.fontSize * 0.34f).coerceIn(24f, 40f)
                val labelW = if (includeCaption && !p.label.isNullOrBlank()) p.label.length * labelTextSize * 0.55f else 0f
                val halfW = maxOf(numW, labelW) * 0.5f
                val top = b.cy - p.fontSize * 0.92f
                val bottom = if (includeCaption && !p.label.isNullOrBlank()) {
                    b.cy + p.fontSize * 0.52f + labelTextSize * 0.35f
                } else {
                    b.cy + p.fontSize * 0.25f
                }
                VisualRect(b.cx - halfW, top, b.cx + halfW, bottom)
            }
            is OpPayload.Chart -> {
                val halfW = b.width * 0.5f
                val halfH = b.height * 0.5f
                val topPad = if (!p.title.isNullOrBlank()) 28f else 0f
                if ((p.kind == ChartKind.DONUT || p.kind == ChartKind.PIE) && p.entries.isNotEmpty()) {
                    val cols = p.entries.size.coerceIn(1, 3)
                    val legendRows = kotlin.math.ceil(p.entries.size / cols.toFloat()).toInt().coerceAtLeast(1)
                    val legendSpace = legendRows * 34f + 22f
                    val effectiveH = b.height - topPad
                    val pieCenterY = (b.cy - halfH + topPad) + (effectiveH - legendSpace) * 0.5f
                    val radius = minOf(b.width, (effectiveH - legendSpace).coerceAtLeast(80f)) * 0.40f
                    val legendBottom = pieCenterY + radius + 34f + (legendRows - 1) * 34f + 28f
                    val left = minOf(b.cx - halfW, b.cx - radius - 16f)
                    val right = maxOf(b.cx + halfW, b.cx + radius + 16f)
                    val bottom = maxOf(b.cy + halfH + 24f, legendBottom)
                    VisualRect(left, b.cy - halfH - topPad, right, bottom)
                } else {
                    VisualRect(b.cx - halfW, b.cy - halfH - topPad, b.cx + halfW, b.cy + halfH + 24f)
                }
            }
            is OpPayload.Callout -> {
                val badgeW = (p.content.length * 18.5f + 48f).coerceAtLeast(100f)
                val badgeH = 58f
                VisualRect(
                    p.fromX - badgeW * 0.5f,
                    p.fromY - badgeH * 0.5f,
                    p.fromX + badgeW * 0.5f,
                    p.fromY + badgeH * 0.5f
                )
            }
            is OpPayload.Shape, is OpPayload.Formula -> VisualRect(
                b.cx - b.width * 0.5f,
                b.cy - b.height * 0.5f,
                b.cx + b.width * 0.5f,
                b.cy + b.height * 0.5f
            )
            is OpPayload.Card, is OpPayload.Connect, is OpPayload.Erase, is OpPayload.Camera, is OpPayload.Animate -> null
        }
    }

    private fun measureTextWidth(text: String, fontSize: Float): Float {
        if (text.isEmpty()) return 0f
        val measured = try {
            val paint = android.graphics.Paint().apply {
                textSize = fontSize
                typeface = android.graphics.Typeface.DEFAULT
            }
            paint.measureText(text)
        } catch (_: Throwable) {
            0f
        }
        return if (measured > 0f) measured else text.length * (fontSize * 0.56f).coerceAtLeast(6f)
    }

    private fun estimateTextRect(cx: Float, cy: Float, p: OpPayload.Text): VisualRect {
        val maxW = p.maxWidth.coerceAtLeast(100f)
        val spaceW = measureTextWidth(" ", p.fontSize).coerceAtLeast(p.fontSize * 0.28f)
        val wrappedLines = mutableListOf<Float>()

        for (rawLine in p.content.split('\n')) {
            val words = rawLine.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) {
                wrappedLines.add(spaceW)
                continue
            }
            var curW = 0f
            for (word in words) {
                val wordW = measureTextWidth(word, p.fontSize)
                val candidate = if (curW == 0f) wordW else curW + spaceW + wordW
                if (candidate > maxW && curW > 0f) {
                    wrappedLines.add(minOf(curW, maxW))
                    curW = wordW
                } else {
                    curW = candidate
                }
            }
            if (curW > 0f) wrappedLines.add(minOf(curW, maxW))
        }

        val lineCount = wrappedLines.size.coerceAtLeast(1)
        val actualW = (wrappedLines.maxOrNull() ?: p.fontSize).coerceIn(p.fontSize.coerceAtMost(maxW), maxW)
        val lineH = p.fontSize * 1.24f
        val totalH = lineCount * lineH
        val top = cy - totalH * 0.5f
        val bottom = cy + totalH * 0.5f
        return if (p.alignCenter) {
            VisualRect(cx - actualW * 0.5f, top, cx + actualW * 0.5f, bottom)
        } else {
            val layoutLeft = cx - maxW * 0.5f
            VisualRect(layoutLeft, top, layoutLeft + actualW, bottom)
        }
    }
}
