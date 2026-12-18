package com.jua.wbeditor.dsl

enum class CursorStyle(val dslName: String, val displayName: String) {
    MARKER("marker", "Marker Hand"),
    STYLUS("stylus", "Stylus Pen"),
    PENCIL("pencil", "Wooden Pencil"),
    PEN("pen", "Fountain Pen"),
    CHALK("chalk", "Chalk Stick"),
    BRUSH("brush", "Paint Brush"),
    FINGER("finger", "Pointing Hand"),
    NONE("none", "No Cursor");

    companion object {
        fun fromDslOrNull(value: String?): CursorStyle? = when (value?.lowercase()) {
            "marker", "hand" -> MARKER
            "stylus" -> STYLUS
            "pencil", "graphite" -> PENCIL
            "pen", "fountain_pen", "ink" -> PEN
            "chalk" -> CHALK
            "brush", "paintbrush" -> BRUSH
            "finger", "pointer" -> FINGER
            "none", "off" -> NONE
            else -> null
        }

        fun fromDsl(value: String?): CursorStyle = fromDslOrNull(value) ?: MARKER
    }
}

enum class EasingType(val dslName: String) {
    LINEAR("linear"),
    CUBIC_IN("cubic_in"),
    CUBIC_OUT("cubic_out"),
    CUBIC_IN_OUT("cubic_in_out"),
    EXPO_OUT("expo_out"),
    BACK_OUT("back_out"),
    SPRING("spring"),
    ELASTIC("elastic");

    fun apply(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return when (this) {
            LINEAR -> x
            CUBIC_IN -> x * x * x
            CUBIC_OUT -> {
                val inv = 1f - x
                1f - inv * inv * inv
            }
            CUBIC_IN_OUT -> {
                if (x < 0.5f) 4f * x * x * x
                else {
                    val f = -2f * x + 2f
                    1f - (f * f * f) / 2f
                }
            }
            EXPO_OUT -> if (x >= 1f) 1f else 1f - Math.pow(2.0, (-10.0 * x)).toFloat()
            BACK_OUT -> {
                val c1 = 1.70158f
                val c3 = c1 + 1f
                val p = x - 1f
                1f + c3 * p * p * p + c1 * p * p
            }
            SPRING -> {
                val p = 1f - x
                (1f - p * p * kotlin.math.cos(x * 10.5f).let { kotlin.math.abs(it) * 0.18f + (1f - 0.18f) * p })
                    .coerceIn(0f, 1.06f)
            }
            ELASTIC -> {
                if (x <= 0f) 0f
                else if (x >= 1f) 1f
                else {
                    val c4 = (2.0 * kotlin.math.PI / 3.0).toFloat()
                    (Math.pow(2.0, (-10.0 * x)).toFloat() * kotlin.math.sin((x * 10f - 0.75f) * c4) + 1f)
                        .coerceIn(-0.08f, 1.12f)
                }
            }
        }
    }

    companion object {
        fun fromDsl(value: String?): EasingType = when (value?.lowercase()) {
            "linear" -> LINEAR
            "cubic_in", "ease_in", "in" -> CUBIC_IN
            "cubic_out", "ease_out", "out" -> CUBIC_OUT
            "cubic_in_out", "in_out", "ease", "ease_in_out" -> CUBIC_IN_OUT
            "expo_out", "expo", "snap" -> EXPO_OUT
            "back_out", "pop" -> BACK_OUT
            "spring", "bounce" -> SPRING
            "elastic" -> ELASTIC
            else -> CUBIC_OUT
        }
    }
}

enum class ChartKind(val dslName: String) {
    BAR("bar"),
    HBAR("hbar"),
    DONUT("donut"),
    PIE("pie"),
    LINE("line"),
    AREA("area"),
    TABLE("table"),
    GAUGE("gauge"),
    FUNNEL("funnel"),
    TIMELINE("timeline"),
    KPI("kpi"),
    SCATTER("scatter"),
    HISTOGRAM("histogram"),
    BOX_PLOT("box_plot");

    companion object {
        fun fromDsl(value: String): ChartKind? = when (value.lowercase()) {
            "boxplot", "box" -> BOX_PLOT
            else -> entries.find { it.dslName.equals(value, ignoreCase = true) }
        }
    }
}

enum class TransitionKind(val dslName: String) {
    NONE("none"),
    FADE("fade"),
    WIPE_LEFT("wipe_left"),
    WIPE_RIGHT("wipe_right"),
    WIPE_UP("wipe_up"),
    WIPE_DOWN("wipe_down"),
    PUSH_LEFT("push_left"),
    PUSH_RIGHT("push_right"),
    PUSH_UP("push_up"),
    PUSH_DOWN("push_down"),
    ZOOM_OUT("zoom_out"),
    ZOOM_IN("zoom_in"),
    IRIS("iris");

    companion object {
        fun fromDslOrNull(value: String?): TransitionKind? =
            entries.find { it.dslName.equals(value, ignoreCase = true) }

        fun fromDsl(value: String?): TransitionKind = fromDslOrNull(value) ?: WIPE_LEFT
    }
}

enum class SfxKind(val dslName: String) {
    AUTO("auto"),
    NONE("none"),
    WHOOSH("whoosh"),
    POP("pop"),
    CHIME("chime"),
    TICK("tick"),
    SCRIBBLE("scribble"),
    SWIPE("swipe"),
    ERASE("erase"),
    PAPER_SLIDE("paper_slide"),
    INK_SWIPE("ink_swipe"),
    SOFT_POP("soft_pop"),
    SUCCESS("success"),
    ALERT("alert"),
    FLIP("flip"),
    THUD("thud"),
    SPARKLE("sparkle"),
    CUSTOM("custom");

    companion object {
        fun fromDsl(value: String?): SfxKind = when (value?.lowercase()) {
            "none", "off", "mute" -> NONE
            "whoosh", "slide" -> WHOOSH
            "pop", "blip" -> POP
            "chime", "ding", "bell" -> CHIME
            "tick", "click" -> TICK
            "scribble", "draw", "write", "pen" -> SCRIBBLE
            "swipe", "highlight" -> SWIPE
            "erase", "wipe" -> ERASE
            "paper_slide", "paper" -> PAPER_SLIDE
            "ink_swipe", "brush", "wash" -> INK_SWIPE
            "soft_pop", "card_pop", "tap" -> SOFT_POP
            "success", "fanfare", "win" -> SUCCESS
            "alert", "warn", "buzz" -> ALERT
            "flip", "page_flip" -> FLIP
            "thud", "impact", "land" -> THUD
            "sparkle", "magic", "shimmer" -> SPARKLE
            else -> AUTO
        }
    }
}

fun parseVolumeGain(raw: String?): Float? {
    val cleaned = raw?.trim()?.lowercase() ?: return null
    if (cleaned.isEmpty()) return null
    return when {
        cleaned.endsWith("%") -> cleaned.dropLast(1).trim().toFloatOrNull()?.div(100f)?.coerceIn(0f, 2.0f)
        cleaned.endsWith("x") -> cleaned.dropLast(1).trim().toFloatOrNull()?.coerceIn(0f, 2.0f)
        else -> cleaned.toFloatOrNull()?.coerceIn(0f, 2.0f)
    }
}

enum class SvgFillMode(val dslName: String) {
    AUTO("auto"),
    OUTLINE_KEEP("keep"),
    OUTLINE_FADE("fade"),
    WIPE("wipe");

    companion object {
        fun fromDsl(value: String?): SvgFillMode = when (value?.lowercase()) {
            "keep" -> OUTLINE_KEEP
            "fade" -> OUTLINE_FADE
            "wipe" -> WIPE
            else -> AUTO
        }
    }
}

enum class TextAnimStyle(val dslName: String) {
    WRITE("write"),
    TYPE("type"),
    POP("pop"),
    HIGHLIGHT("highlight"),
    FADE("fade");

    companion object {
        fun fromDsl(value: String?): TextAnimStyle = when (value?.lowercase()) {
            "type", "typewriter" -> TYPE
            "pop", "word_pop" -> POP
            "highlight", "marker" -> HIGHLIGHT
            "fade" -> FADE
            else -> WRITE
        }
    }
}

enum class DiagnosticSeverity { ERROR, WARNING, INFO }

data class SourceSpan(
    val line: Int,
    val startOffset: Int,
    val endOffset: Int
)

data class Diagnostic(
    val line: Int,
    val colStart: Int,
    val colEnd: Int,
    val message: String,
    val hint: String? = null,
    val severity: DiagnosticSeverity = DiagnosticSeverity.ERROR,
    val code: String? = null,
    val suggestedFix: String? = null
)

data class CoordExpr(val value: Float, val isPercent: Boolean = false)

data class PointExpr(
    val x: CoordExpr,
    val y: CoordExpr,
    val span: SourceSpan? = null
)

data class ChartEntry(val label: String, val value: Float)

sealed interface AssetRef {
    data class Icon(val name: String) : AssetRef
    data class SvgFile(val path: String) : AssetRef
    data class Shape(val name: String) : AssetRef
    data class Image(val path: String) : AssetRef
}

sealed interface TimingPrefix {
    data object Sequential : TimingPrefix
    data class ParallelOffset(val offsetNs: Long) : TimingPrefix
    data class Absolute(val timeNs: Long) : TimingPrefix
}

data class TargetRef(
    val id: String,
    val subField: String? = null,
    val index: Int? = null
)

data class ScriptAst(
    val version: Int = 1,
    val canvasWidth: Int = 1920,
    val canvasHeight: Int = 1080,
    val fps: Int = 30,
    val themeName: String = "whiteboard_modern",
    val defaultHand: CursorStyle? = null,
    val fontName: String = "sans",
    val scenes: List<SceneAst>,
    val overrides: List<OverrideAst> = emptyList(),
    val defaultSfx: SfxKind? = null
)

data class SceneAst(
    val id: String,
    val line: Int,
    val props: Map<String, String>,
    val statements: List<StatementAst>
)

data class StatementAst(
    val line: Int,
    val lineSpan: SourceSpan,
    val timing: TimingPrefix,
    val idTag: String?,
    val command: CommandAst
)

sealed interface CommandAst {
    data class Draw(
        val asset: AssetRef,
        val label: String?,
        val position: PointExpr?,
        val durationNs: Long,
        val props: Map<String, String>,
        val atKeywordSpan: SourceSpan? = null
    ) : CommandAst

    data class Chart(
        val kind: ChartKind,
        val entries: List<ChartEntry>,
        val position: PointExpr?,
        val durationNs: Long,
        val props: Map<String, String>,
        val atKeywordSpan: SourceSpan? = null
    ) : CommandAst

    data class Counter(
        val fromValue: Float,
        val toValue: Float,
        val label: String?,
        val position: PointExpr?,
        val durationNs: Long,
        val props: Map<String, String>,
        val atKeywordSpan: SourceSpan? = null
    ) : CommandAst

    data class Text(
        val content: String,
        val position: PointExpr?,
        val durationNs: Long,
        val props: Map<String, String>,
        val atKeywordSpan: SourceSpan? = null
    ) : CommandAst

    data class Callout(
        val content: String,
        val target: TargetRef,
        val durationNs: Long,
        val props: Map<String, String>
    ) : CommandAst

    data class Connect(
        val fromTarget: TargetRef,
        val toTarget: TargetRef,
        val durationNs: Long,
        val props: Map<String, String>
    ) : CommandAst

    data class Wait(val durationNs: Long) : CommandAst

    data class Erase(
        val target: TargetRef?,
        val eraseAll: Boolean,
        val durationNs: Long,
        val sfx: SfxKind = SfxKind.AUTO,
        val sfxVolume: Float? = null
    ) : CommandAst

    data class Camera(
        val zoom: Float?,
        val pan: PointExpr?,
        val target: TargetRef?,
        val durationNs: Long,
        val easing: EasingType,
        val tiltXDeg: Float? = null,
        val tiltYDeg: Float? = null,
        val rollDeg: Float? = null,
        val drift: Float? = null,
        val sfx: SfxKind = SfxKind.AUTO,
        val sfxVolume: Float? = null
    ) : CommandAst

    data class Transition(
        val kind: TransitionKind,
        val durationNs: Long,
        val sfx: SfxKind = SfxKind.AUTO,
        val volume: Float? = null
    ) : CommandAst

    data class Sfx(
        val kind: SfxKind,
        val volume: Float? = null,
        val customPath: String? = null
    ) : CommandAst

    data class LayoutBlock(
        val kind: LayoutKind,
        val rows: Int,
        val cols: Int,
        val props: Map<String, String>,
        val items: List<StatementAst>
    ) : CommandAst

    data class Card(
        val position: PointExpr?,
        val durationNs: Long,
        val props: Map<String, String>,
        val items: List<StatementAst>,
        val atKeywordSpan: SourceSpan? = null
    ) : CommandAst

    data class Formula(
        val expr: String,
        val position: PointExpr?,
        val durationNs: Long,
        val props: Map<String, String>,
        val atKeywordSpan: SourceSpan? = null
    ) : CommandAst

    data class Animate(
        val target: TargetRef,
        val durationNs: Long,
        val props: Map<String, String>
    ) : CommandAst
}

enum class ShapeKind(val dslName: String) {
    RECT("rect"),
    CIRCLE("circle"),
    ELLIPSE("ellipse"),
    PILL("pill"),
    DIVIDER("divider"),
    ORBITAL("orbital"),
    BRACE("brace"),
    DOT("dot"),
    TRIANGLE("triangle"),
    DIAMOND("diamond"),
    HEXAGON("hexagon"),
    STAR("star"),
    ARROW_BLOCK("arrow_block"),
    SPEECH_BUBBLE("speech_bubble"),
    THOUGHT_BUBBLE("thought_bubble"),
    CLOUD("cloud"),
    BANNER("banner"),
    CYLINDER("cylinder"),
    BLOB("blob"),
    CHEVRON("chevron"),
    NUMBER_LINE("number_line"),
    COORDINATE_PLANE("coordinate_plane"),
    MAGNIFIER("magnifier"),
    RESISTOR("resistor"),
    CAPACITOR("capacitor"),
    SPRING_COIL("spring_coil"),
    LENS_CONVEX("lens_convex"),
    PRISM("prism"),
    WAVE("wave"),
    AXIS("axis"),
    ARC("arc"),
    HIGHLIGHT_BAND("highlight_band");

    companion object {
        fun fromDslOrNull(value: String?): ShapeKind? = when (value?.lowercase()) {
            "rect", "rectangle", "rounded_rect" -> RECT
            "circle" -> CIRCLE
            "ellipse", "oval" -> ELLIPSE
            "pill", "badge", "capsule" -> PILL
            "divider", "line", "rule" -> DIVIDER
            "orbital", "shell", "rings" -> ORBITAL
            "brace", "bracket" -> BRACE
            "dot", "node" -> DOT
            "triangle", "tri", "delta" -> TRIANGLE
            "diamond", "rhombus", "decision" -> DIAMOND
            "hexagon", "hex", "benzene" -> HEXAGON
            "star", "spark", "burst" -> STAR
            "arrow_block", "block_arrow" -> ARROW_BLOCK
            "chevron", "process_chevron" -> CHEVRON
            "speech_bubble", "bubble", "speech" -> SPEECH_BUBBLE
            "thought_bubble", "thought" -> THOUGHT_BUBBLE
            "cloud" -> CLOUD
            "banner", "ribbon" -> BANNER
            "cylinder", "db", "drum" -> CYLINDER
            "blob", "organic" -> BLOB
            "number_line", "numberline" -> NUMBER_LINE
            "coordinate_plane", "coord_plane", "xy_plane", "graph_axes" -> COORDINATE_PLANE
            "magnifier", "zoom_lens", "inset" -> MAGNIFIER
            "resistor" -> RESISTOR
            "capacitor" -> CAPACITOR
            "spring_coil", "coil" -> SPRING_COIL
            "lens_convex", "convex_lens", "lens" -> LENS_CONVEX
            "prism" -> PRISM
            "wave", "sine", "sin" -> WAVE
            "axis", "axes" -> AXIS
            "arc", "ring", "progress_ring" -> ARC
            "highlight_band", "highlighter", "wash_band" -> HIGHLIGHT_BAND
            else -> null
        }
    }
}

enum class LayoutKind { GRID, ROW, COL }

// --- Voice Duration Injection (Zero Android dependency) ---

data class VoiceKey(
    val sceneId: String,
    val text: String,
    val localeTag: String = "en-US",
    val rate: Float = 1.0f,
    val voiceFile: String? = null
)

data class VoiceTimingResult(
    val durationNs: Long,
    val estimated: Boolean
)

interface VoiceDurationProvider {
    fun durationFor(key: VoiceKey): VoiceTimingResult
}

object DeterministicVoiceEstimator : VoiceDurationProvider {
    override fun durationFor(key: VoiceKey): VoiceTimingResult {
        val trimmed = key.text.trim()
        if (trimmed.isEmpty()) return VoiceTimingResult(0L, estimated = false)
        val words = trimmed.split(Regex("\\s+")).count { it.isNotEmpty() }
        // ~150 words/min = 2.5 words/sec -> 400ms/word + 350ms breath padding
        val msByWords = (words * 400L) + 350L
        val msByChars = (trimmed.length * 62L) + 250L
        val finalMs = (maxOf(msByWords, msByChars) / key.rate.coerceIn(0.5f, 2.0f)).toLong()
        return VoiceTimingResult(finalMs * 1_000_000L, estimated = true)
    }
}

// --- Flat Interval IR (CompiledTimeline) ---

data class AnchorBounds(
    val cx: Float,
    val cy: Float,
    val width: Float,
    val height: Float,
    val subAnchors: List<AnchorBounds> = emptyList()
)

enum class MaterialKind(val dslName: String) {
    FLAT("flat"),
    PAPER("paper"),
    WATERCOLOR("watercolor"),
    GLASS("glass"),
    CHALK("chalk"),
    TORN_PAPER("torn_paper");

    companion object {
        fun fromDsl(value: String?): MaterialKind = when (value?.lowercase()) {
            "paper", "cardstock", "cutout" -> PAPER
            "watercolor", "wash", "felt", "felt_tip" -> WATERCOLOR
            "glass", "frosted", "acrylic" -> GLASS
            "chalk", "pastel" -> CHALK
            "torn_paper", "torn", "deckled" -> TORN_PAPER
            else -> FLAT
        }
    }
}

enum class ShadowStyle(val dslName: String) {
    NONE("none"),
    SOFT("soft"),
    CARD("card"),
    STACKED("stacked"),
    HARD("hard"),
    FLOAT("float"),
    GLOW("glow");

    companion object {
        fun fromDsl(value: String?): ShadowStyle = when (value?.lowercase()) {
            "soft", "drop" -> SOFT
            "card", "elevated" -> CARD
            "stacked", "stack", "layered" -> STACKED
            "hard", "crisp", "risograph" -> HARD
            "float", "hero", "deep" -> FLOAT
            "glow", "neon", "halo" -> GLOW
            else -> NONE
        }
    }
}

enum class BoardPattern(val dslName: String) {
    DOTS_SUBTLE("dots_subtle"),
    DOTS_DENSE("dots_dense"),
    GRID("grid"),
    RULED("ruled"),
    ISOMETRIC("isometric"),
    CROSSHAIR("crosshair"),
    NONE("none");

    companion object {
        fun fromDslOrNull(value: String?): BoardPattern? = when (value?.lowercase()) {
            "dots_subtle", "subtle", "dots" -> DOTS_SUBTLE
            "dots_dense", "dense", "notebook" -> DOTS_DENSE
            "grid", "square" -> GRID
            "ruled", "lined", "notebook_lines" -> RULED
            "isometric", "iso" -> ISOMETRIC
            "crosshair", "blueprint" -> CROSSHAIR
            "none", "plain", "solid" -> NONE
            else -> null
        }
    }
}

data class VisualStyle(
    val material: MaterialKind = MaterialKind.FLAT,
    val shadow: ShadowStyle = ShadowStyle.NONE,
    val sticker: Boolean = false,
    val stickerColorArgb: Int = 0xFFFFFFFF.toInt(),
    val stickerOuterColorArgb: Int? = null,
    val opacity: Float = 1.0f,
    val rotationDeg: Float = 0f
)

data class SceneIR(
    val index: Int,
    val id: String,
    val startNs: Long,
    val endNs: Long,
    val bgColorArgb: Int,
    val defaultHand: CursorStyle,
    val voiceText: String?,
    val voiceEstimated: Boolean,
    val voiceDurationNs: Long,
    val musicPath: String?,
    val transitionKind: TransitionKind,
    val transitionDurationNs: Long,
    val pattern: BoardPattern = BoardPattern.DOTS_SUBTLE,
    val grain: Float = 0f,
    val vignette: Float = 0f,
    val voiceFile: String? = null,
    val musicVolume: Float = 0.34f,
    val voiceVolume: Float = 1.0f
)

data class TimelineOp(
    val opId: String,
    val sceneIndex: Int,
    val startNs: Long,
    val endNs: Long,
    val zIndex: Int,
    val easing: EasingType,
    val bounds: AnchorBounds,
    val line: Int,
    val sourceSpan: SourceSpan,
    val positionSpan: SourceSpan?,
    val hasExplicitPosition: Boolean,
    val payload: OpPayload,
    val visualStyle: VisualStyle = VisualStyle(),
    val parentId: String? = null
)

sealed interface OpPayload {
    data class DrawSvg(
        val asset: AssetRef,
        val label: String?,
        val colorArgb: Int,
        val strokeWidth: Float,
        val scale: Float,
        val hand: CursorStyle,
        val naturalOrder: Boolean,
        val fillMode: SvgFillMode
    ) : OpPayload

    data class Chart(
        val kind: ChartKind,
        val entries: List<ChartEntry>,
        val colorArgb: Int,
        val accentArgb: Int,
        val textColorArgb: Int,
        val title: String?,
        val hand: CursorStyle
    ) : OpPayload

    data class Counter(
        val fromValue: Float,
        val toValue: Float,
        val label: String?,
        val prefix: String,
        val suffix: String,
        val decimals: Int,
        val colorArgb: Int,
        val fontSize: Float
    ) : OpPayload

    data class Text(
        val content: String,
        val colorArgb: Int,
        val highlightArgb: Int,
        val fontSize: Float,
        val style: TextAnimStyle,
        val alignCenter: Boolean,
        val maxWidth: Float,
        val hand: CursorStyle = CursorStyle.MARKER
    ) : OpPayload

    data class Callout(
        val content: String,
        val fromX: Float,
        val fromY: Float,
        val toX: Float,
        val toY: Float,
        val colorArgb: Int,
        val hand: CursorStyle
    ) : OpPayload

    data class Connect(
        val fromX: Float,
        val fromY: Float,
        val toX: Float,
        val toY: Float,
        val colorArgb: Int,
        val curved: Boolean,
        val dashed: Boolean,
        val hand: CursorStyle,
        val arrowMode: String = "end",
        val routeMode: String = if (curved) "curved" else "straight",
        val headStyle: String = "triangle",
        val label: String? = null,
        val flow: Boolean = false
    ) : OpPayload

    data class Card(
        val title: String?,
        val fillArgb: Int,
        val borderArgb: Int,
        val titleColorArgb: Int,
        val cornerRadius: Float,
        val borderWidth: Float,
        val headerDivider: Boolean,
        val hand: CursorStyle
    ) : OpPayload

    data class Shape(
        val kind: ShapeKind,
        val fillArgb: Int?,
        val strokeArgb: Int,
        val strokeWidth: Float,
        val cornerRadius: Float,
        val dashed: Boolean,
        val rings: Int,
        val showNucleus: Boolean,
        val hand: CursorStyle,
        val direction: String = "right",
        val points: Int = 5,
        val cycles: Float = 2f,
        val startAngleDeg: Float = -90f,
        val sweepDeg: Float = 270f,
        val sketch: Boolean = false
    ) : OpPayload

    data class Erase(
        val targetOpId: String?,
        val eraseAll: Boolean
    ) : OpPayload

    data class DrawImage(
        val path: String,
        val label: String?,
        val scale: Float,
        val cornerRadius: Float,
        val hand: CursorStyle
    ) : OpPayload

    data class Camera(
        val targetZoom: Float,
        val targetPanX: Float,
        val targetPanY: Float,
        val targetTiltXDeg: Float = 0f,
        val targetTiltYDeg: Float = 0f,
        val targetRollDeg: Float = 0f,
        val targetDrift: Float = 0f
    ) : OpPayload

    data class Formula(
        val expr: String,
        val ast: FormulaNode,
        val colorArgb: Int,
        val accentArgb: Int,
        val fontSize: Float,
        val style: TextAnimStyle,
        val hand: CursorStyle = CursorStyle.MARKER
    ) : OpPayload

    data class Animate(
        val targetOpId: String,
        val dx: Float,
        val dy: Float,
        val targetX: Float? = null,
        val targetY: Float? = null,
        val scale: Float = 1f,
        val rotateDeg: Float = 0f,
        val opacity: Float = 1f,
        val pulse: Boolean = false,
        val bob: Boolean = false,
        val spin: Boolean = false,
        val shake: Boolean = false
    ) : OpPayload
}

data class SfxEvent(
    val timeNs: Long,
    val kind: SfxKind,
    val durationNs: Long,
    val gain: Float = 0.75f,
    val customPath: String? = null
)

data class OverlapCauseSpan(
    val startCol: Int,
    val endCol: Int,
    val lineOffsetStart: Int,
    val lineOffsetEnd: Int,
    val snippet: String,
    val reason: String
)

data class OverlapIssue(
    val line: Int,
    val sceneId: String,
    val sceneIndex: Int,
    val opId: String,
    val startNs: Long,
    val sourceSpan: SourceSpan,
    val lineCode: String,
    val overlappingWithLines: List<Int>,
    val summary: String,
    val causeSpans: List<OverlapCauseSpan> = emptyList()
)

data class CompiledTimeline(
    val logicalWidth: Int,
    val logicalHeight: Int,
    val fps: Int,
    val themeName: String,
    val fontName: String = "sans",
    val totalDurationNs: Long,
    val scenes: List<SceneIR>,
    val ops: List<TimelineOp>,
    val diagnostics: List<Diagnostic>,
    val hasEstimatedVoice: Boolean,
    val sfxEvents: List<SfxEvent> = emptyList(),
    val overlaps: List<OverlapIssue> = emptyList(),
    val overrideSpec: OverrideSpec = OverrideSpec()
) {
    fun opsForScene(sceneIndex: Int): List<TimelineOp> =
        ops.filter { it.sceneIndex == sceneIndex }

    fun sceneAt(timeNs: Long): SceneIR? {
        if (scenes.isEmpty()) return null
        val t = timeNs.coerceIn(0L, (totalDurationNs - 1L).coerceAtLeast(0L))
        return scenes.firstOrNull { t in it.startNs until it.endNs } ?: scenes.last()
    }
}
