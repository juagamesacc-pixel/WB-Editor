package com.jua.wbeditor.dsl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class DslCompilerTest {

    @Test
    fun `canonical script compiles with exact nanosecond timing and sub-anchors`() {
        val script = """
            @canvas 1920x1080
            @fps 30
            @theme whiteboard_modern

            @scene q3_growth | bg:#FAFAFA | voice:"Retention quadrupled after our mobile rewrite."
              #id:hero draw icon:rocket at (380, 540) scale:1.4 in 1.4s hand:marker
              +0.3s #id:bars chart bar [Jul:20, Aug:45, Sep:82] at (1220, 540) size:(760, 480) in 1.5s
              callout "4.1x Jump!" to bars.item[2] color:#E63946 in 0.6s
              camera zoom:1.25 to bars.item[2] in 0.8s ease:cubic_out
              wait 0.6s
              transition wipe_left in 0.5s
        """.trimIndent()

        val timeline = DslCompiler.compile(script)
        assertEquals(1920, timeline.logicalWidth)
        assertEquals(1080, timeline.logicalHeight)
        assertEquals(30, timeline.fps)
        assertEquals(1, timeline.scenes.size)
        assertTrue(timeline.diagnostics.none { it.severity == DiagnosticSeverity.ERROR })

        val hero = timeline.ops.first { it.opId == "hero" }
        val bars = timeline.ops.first { it.opId == "bars" }
        assertEquals(0L, hero.startNs)
        assertEquals(1_400_000_000L, hero.endNs)
        // +0.3s overlaps previous op start (0s + 0.3s = 0.3s)
        assertEquals(300_000_000L, bars.startNs)
        assertEquals(1_800_000_000L, bars.endNs)
        assertEquals(3, bars.bounds.subAnchors.size)
    }

    @Test
    fun `layout block grid and row auto-computes non-overlapping slot positions`() {
        val script = """
            @canvas 1920x1080
            @scene s1
              row gap:40 margin:120
                #id:a draw icon:server "API" in 0.5s
                #id:b draw icon:database "DB" in 0.5s
                #id:c draw icon:shield "Auth" in 0.5s
        """.trimIndent()

        val timeline = DslCompiler.compile(script)
        val a = timeline.ops.first { it.opId == "a" }
        val b = timeline.ops.first { it.opId == "b" }
        val c = timeline.ops.first { it.opId == "c" }
        assertTrue(a.bounds.cx < b.bounds.cx)
        assertTrue(b.bounds.cx < c.bounds.cx)
    }

    @Test
    fun `error recovery keeps surrounding valid statements compiling`() {
        val script = """
            @canvas 1920x1080
            @scene s1
              draw icon:rocket at (400, 500) in 1.0s
              unknown_broken_cmd foo bar
              text "Still Works" at (960, 200) in 0.8s
        """.trimIndent()

        val timeline = DslCompiler.compile(script)
        assertTrue(timeline.diagnostics.any { it.severity == DiagnosticSeverity.ERROR && it.line == 4 })
        assertEquals(2, timeline.ops.size)
    }

    @Test
    fun `patchPositionInScript updates coordinates via AST SourceSpan`() {
        val script = """
            @canvas 1920x1080
            @scene s1
              #id:hero draw icon:rocket at (380, 540) in 1.2s
        """.trimIndent()

        val compiled = DslCompiler.compile(script)
        val hero = compiled.ops.first { it.opId == "hero" }
        val updated = DslCompiler.patchPositionInScript(script, hero, 812f, 430f)
        assertTrue(updated.contains("at (812, 430)"))
        val recompiled = DslCompiler.compile(updated)
        val newHero = recompiled.ops.first { it.opId == "hero" }
        assertEquals(812f, newHero.bounds.cx, 0.5f)
        assertEquals(430f, newHero.bounds.cy, 0.5f)
    }

    @Test
    fun `fuzz parser with 1000 mutated strings never throws uncaught exceptions`() {
        val rng = Random(42)
        val fragments = listOf("@canvas 1920x1080", "@scene a | bg:#FFF", "  draw icon:rocket", "  +0.2s", "  chart bar [A:10]", "  #id:x", "\"unterminated", "(50%, 50%)", "row", "  wait 0.5s", "\n", "??!!")
        repeat(1000) {
            val len = rng.nextInt(1, 12)
            val script = buildString {
                repeat(len) {
                    append(fragments[rng.nextInt(fragments.size)])
                    append(if (rng.nextBoolean()) "\n" else " ")
                }
            }
            val compiled = DslCompiler.compile(script)
            assertNotNull(compiled)
            assertTrue(compiled.totalDurationNs >= 1_000_000_000L)
        }
    }

    @Test
    fun `all starter templates compile with zero errors`() {
        for (tpl in LlmPromptSpec.starterTemplates) {
            val compiled = DslCompiler.compile(tpl.script)
            val errors = compiled.diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
            assertTrue("Template ${tpl.id} had errors: $errors", errors.isEmpty())
            assertTrue("Template ${tpl.id} should have ops", compiled.ops.isNotEmpty())
        }
    }

    @Test
    fun `font directive, sfx events, image asset, and push_right compile cleanly`() {
        val script = """
            @canvas 1920x1080
            @font hand
            @scene intro | bg:#FAFAFA
              #id:pic draw img:"photo.png" at (50%, 50%) scale:1.2 in 1.0s sfx:pop
              sfx whoosh
              transition push_right in 0.5s sfx:whoosh
        """.trimIndent()

        val timeline = DslCompiler.compile(script)
        assertEquals("hand", timeline.fontName)
        assertTrue(timeline.diagnostics.none { it.severity == DiagnosticSeverity.ERROR })
        val picOp = timeline.ops.first { it.opId == "pic" }
        assertTrue(picOp.payload is OpPayload.DrawImage)
        assertEquals(TransitionKind.PUSH_RIGHT, timeline.scenes.first().transitionKind)
        assertTrue(timeline.sfxEvents.any { it.kind == SfxKind.POP })
        assertTrue(timeline.sfxEvents.any { it.kind == SfxKind.WHOOSH })
    }

    @Test
    fun `inspector script patching helpers mutate property, duration, and delete line`() {
        val script = """
            @canvas 1920x1080
            @scene s1
              #id:hero draw icon:rocket at (400, 500) scale:1.0 in 1.0s
              text "Keep" at (960, 200) in 0.8s
        """.trimIndent()

        val compiled = DslCompiler.compile(script)
        val hero = compiled.ops.first { it.opId == "hero" }

        val scaled = DslCompiler.patchPropertyInScript(script, hero, "scale", "1.60")
        assertTrue(scaled.contains("scale:1.60"))

        val durUpdated = DslCompiler.patchDurationInScript(scaled, hero, 2.2f)
        assertTrue(durUpdated.contains("in 2.2s"))

        val deleted = DslCompiler.deleteStatementInScript(durUpdated, hero)
        assertTrue(!deleted.contains("#id:hero"))
        assertTrue(deleted.contains("text \"Keep\""))
    }

    @Test
    fun `chalkboard theme and 1080x1350 4_5 canvas compile cleanly`() {
        val script = """
            @canvas 1080x1350
            @fps 24
            @theme chalkboard
            @scene s1
              text "Dark Chalkboard" at (540, 300) in 1.0s
        """.trimIndent()

        val timeline = DslCompiler.compile(script)
        assertEquals(1080, timeline.logicalWidth)
        assertEquals(1350, timeline.logicalHeight)
        assertEquals(24, timeline.fps)
        assertEquals(0xFF1A2E22.toInt(), timeline.scenes.first().bgColorArgb)
        val textPayload = timeline.ops.first().payload as OpPayload.Text
        assertEquals(0xFFF8FAFC.toInt(), textPayload.colorArgb)
        assertTrue(timeline.diagnostics.none { it.severity == DiagnosticSeverity.ERROR })
    }

    @Test
    fun `smart overlap detector flags overlapping elements and ignores erased or cross-scene items`() {
        val script = """
            @canvas 1080x1920
            @scene s1
              text "AI" at (540, 260) size:64 in 0.8s
              #id:brain draw icon:brain "AI" at (540, 860) scale:1.5 in 1.0s
              draw icon:rocket at (540, 880) scale:1.2 in 1.0s
              #id:temp draw icon:star at (300, 1450) in 0.8s
              erase temp in 0.4s
              draw icon:shield at (300, 1450) in 0.8s
            @scene s2
              text "Clean Scene" at (540, 860) in 0.8s
        """.trimIndent()

        val timeline = DslCompiler.compile(script)
        val flaggedLines = timeline.overlaps.map { it.line }.toSet()
        // Line 4 (brain) and Line 5 (rocket) spatially overlap in scene s1
        assertTrue("Expected brain line 4 flagged, got $flaggedLines", 4 in flaggedLines)
        assertTrue("Expected rocket line 5 flagged, got $flaggedLines", 5 in flaggedLines)
        // Line 3 ("AI" heading at y=260) must NOT false-positive against brain at y=860
        assertTrue("Expected heading line 3 not flagged", 3 !in flaggedLines)
        // Line 6 (star) was erased on line 7 before line 8 (shield) appeared at same coords
        assertTrue("Expected erased star line 6 not flagged", 6 !in flaggedLines)
        assertTrue("Expected post-erase shield line 8 not flagged", 8 !in flaggedLines)
        // Line 10 in scene s2 must NOT conflict with scene s1
        assertTrue("Expected s2 line 10 not flagged", 10 !in flaggedLines)
        // One entry per highlighted line
        assertEquals(flaggedLines.size, timeline.overlaps.size)
        // Verify boosted scribble gain
        assertTrue(timeline.sfxEvents.any { it.kind == SfxKind.SCRIBBLE && it.gain >= 0.60f })
    }

    @Test
    fun `smart overlap detector catches icon caption colliding with nearby text`() {
        val script = """
            @canvas 1080x1920
            @scene s1
              draw icon:brain "Artificial Intelligence" at (540, 800) scale:2.0 in 1.0s
              text "Too Close" at (540, 1140) size:44 in 0.8s
        """.trimIndent()

        val timeline = DslCompiler.compile(script)
        assertEquals(setOf(3, 4), timeline.overlaps.map { it.line }.toSet())
    }

    @Test
    fun `overlap detector pinpoints exact culprit spans for position, scale, and caption collisions`() {
        val script = """
            @canvas 1920x1080
            @scene transformer
              #id:net draw icon:cpu "NEURAL NETWORK" at (1120, 540) scale:2.2 in 1.0s
              text "Multiple layers progressively transform information." at (1120, 740) size:36 in 0.8s
        """.trimIndent()

        val timeline = DslCompiler.compile(script)
        assertEquals(2, timeline.overlaps.size)

        val cpuIssue = timeline.overlaps.first { it.line == 3 }
        assertTrue(cpuIssue.causeSpans.isNotEmpty())
        for (span in cpuIssue.causeSpans) {
            assertEquals(span.snippet, cpuIssue.lineCode.substring(span.startCol, span.endCol))
            assertTrue(span.reason.isNotBlank())
        }
        val snippets = cpuIssue.causeSpans.map { it.snippet }
        assertTrue("Expected at (1120, 540) in $snippets", snippets.any { it == "at (1120, 540)" })
        assertTrue("Expected scale:2.2 in $snippets", snippets.any { it == "scale:2.2" })
    }

    @Test
    fun `duplicate canvas directive emits warning`() {
        val script = """
            @canvas 1080x1920
            @canvas 1920x1080
            @scene s1
              wait 1.0s
        """.trimIndent()
        val timeline = DslCompiler.compile(script)
        assertTrue(timeline.diagnostics.any { it.severity == DiagnosticSeverity.WARNING && it.message.contains("Duplicate @canvas") })
    }

    @Test
    fun `override command at bottom of script parses with zero diagnostics and applies universally`() {
        val script = """
            @canvas 1920x1080
            @fps 30
            @theme whiteboard_modern

            @scene s1
              draw icon:rocket at (400, 500) scale:2.8 in 3.0s
              text "Giant Heading" at (960, 200) size:96 in 2.5s

            override icon_scale:0.6..1.4 font_size:24..48 speed:1.5x duration:0.4s..1.2s theme:dark_slate color:#3B5BDB
        """.trimIndent()

        val timeline = DslCompiler.compile(script)
        // Zero errors or warnings for override at bottom
        assertTrue("Diagnostics should have no errors: ${timeline.diagnostics}", timeline.diagnostics.none { it.severity == DiagnosticSeverity.ERROR })

        // Check timeline override spec
        val spec = timeline.overrideSpec
        assertNotNull(spec.iconScale)
        assertNotNull(spec.fontSize)
        assertNotNull(spec.speed)
        assertNotNull(spec.durationSec)
        assertEquals("dark_slate", spec.themeName)
        assertEquals(0xFF3B5BDB.toInt(), spec.colorArgb)

        // Verify icon scale was clamped to max 1.4 (original 2.8)
        val iconOp = timeline.ops.first { it.payload is OpPayload.DrawSvg }
        val svgPayload = iconOp.payload as OpPayload.DrawSvg
        assertEquals(1.4f, svgPayload.scale, 0.01f)

        // Verify font size was clamped to max 48 (original 96)
        val textOp = timeline.ops.first { it.payload is OpPayload.Text }
        val textPayload = textOp.payload as OpPayload.Text
        assertEquals(48f, textPayload.fontSize, 0.01f)

        // Verify duration was clamped (original 3.0s -> max 1.2s scaled by 1.5x speed)
        val iconDurSec = (iconOp.endNs - iconOp.startNs) / 1_000_000_000f
        assertTrue("Expected icon duration <= 1.25s, was $iconDurSec", iconDurSec <= 1.25f)
    }

    @Test
    fun `script-level override overrides defaultOverrideSource settings`() {
        val defaultSettings = "override icon_scale:0.5..1.0 speed:1.0x font_size:20..40"
        val script = """
            @canvas 1920x1080
            @scene s1
              draw icon:rocket at (400, 500) scale:2.5 in 1.0s

            override icon_scale:0.8..1.8 speed:2.0x
        """.trimIndent()

        val timeline = DslCompiler.compile(
            source = script,
            defaultOverrideSource = defaultSettings
        )

        // Script-level icon_scale max is 1.8 (overrides default 1.0)
        val iconOp = timeline.ops.first { it.payload is OpPayload.DrawSvg }
        val svgPayload = iconOp.payload as OpPayload.DrawSvg
        assertEquals(1.8f, svgPayload.scale, 0.01f)

        // Inherited font_size from default settings
        val spec = timeline.overrideSpec
        assertNotNull(spec.fontSize)
        assertEquals(20f, spec.fontSize?.min)
        assertEquals(40f, spec.fontSize?.max)
    }

    @Test
    fun `appendDefaultOverrideIfMissing appends default block when missing and leaves intact when present`() {
        val rawScript = """
            @canvas 1920x1080
            @scene s1
              wait 1.0s
        """.trimIndent()

        val appended = OverrideScriptHelper.appendDefaultOverrideIfMissing(rawScript)
        assertTrue(appended.contains("override icon_scale:0.5..2.0"))

        val doubleAppended = OverrideScriptHelper.appendDefaultOverrideIfMissing(appended)
        assertEquals(appended, doubleAppended)
    }

    @Test
    fun `OverrideScriptHelper parseOverrideOnly extracts constraints and badges cleanly`() {
        val text = "override icon_scale:0.6..1.4 font_size:24..54 speed:0.8..2.2 duration:0.4s..1.8s move:0.5..1.5 zoom:0.8..1.3"
        val parsed = OverrideScriptHelper.parseOverrideOnly(text)
        assertTrue(parsed.diagnostics.none { it.severity == DiagnosticSeverity.ERROR })

        val badges = parsed.spec.summaryBadges()
        assertTrue(badges.contains("icon_scale:0.6..1.4"))
        assertTrue(badges.contains("font_size:24..54"))
        assertTrue(badges.contains("speed:0.8..2.2x"))
        assertTrue(badges.contains("duration:0.4..1.8s"))
        assertTrue(badges.contains("move:0.5..1.5"))
        assertTrue(badges.contains("zoom:0.8..1.3"))
    }

    @Test
    fun `area and line chart sub-anchors match endpoint dots and callout arrow stays outside items`() {
        val script = """
            @canvas 1920x1080
            @fps 30
            @theme dark_slate
            @scene infra | bg:#0F172A
              #id:trend chart area [W1:68, W2:42, W3:21, W4:11] at (600, 560) size:(780, 480) color:#38BDF8 in 1.5s
              callout "84% Faster" to trend.item[3] color:#FB7185 in 0.6s
        """.trimIndent()

        val timeline = DslCompiler.compile(script)
        val trend = timeline.ops.first { it.opId == "trend" }
        assertEquals(4, trend.bounds.subAnchors.size)

        // First dot is on the chart's left edge (600 - 390 = 210), fourth dot is on the right edge (600 + 390 = 990)
        assertEquals(210f, trend.bounds.subAnchors[0].cx, 0.5f)
        assertEquals(990f, trend.bounds.subAnchors[3].cx, 0.5f)

        val callout = timeline.ops.first { it.payload is OpPayload.Callout }.payload as OpPayload.Callout
        val w4 = trend.bounds.subAnchors[3]
        // Arrow points straight at W4's X coordinate (990f), not between W3 and W4
        assertEquals(w4.cx, callout.toX, 0.5f)
        // Arrow head stops cleanly above W4 dot without overlapping it
        assertTrue("Expected callout.toY (${callout.toY}) < w4 top (${w4.cy - w4.height * 0.5f})", callout.toY < w4.cy - w4.height * 0.5f)
        // Callout badge sits cleanly above the arrow tip
        assertTrue("Expected callout.fromY (${callout.fromY}) < callout.toY (${callout.toY})", callout.fromY + 28f < callout.toY)
    }

    @Test
    fun `connect arrow tail and head clip outside from and to item bounds without overlapping`() {
        val script = """
            @canvas 1920x1080
            @scene s1
              #id:hero draw icon:rocket "Launch" at (400, 560) scale:1.4 in 1.0s
              #id:bars chart bar [Jul:20, Aug:45, Sep:82] at (1240, 560) size:(780, 480) in 1.0s
              connect hero to bars color:#475569 in 0.5s
        """.trimIndent()

        val timeline = DslCompiler.compile(script)
        val hero = timeline.ops.first { it.opId == "hero" }
        val bars = timeline.ops.first { it.opId == "bars" }
        val conn = timeline.ops.first { it.payload is OpPayload.Connect }.payload as OpPayload.Connect

        val heroRight = hero.bounds.cx + hero.bounds.width * 0.5f
        val barsLeft = bars.bounds.cx - bars.bounds.width * 0.5f
        assertTrue("Expected tail (${conn.fromX}) strictly right of hero ($heroRight)", conn.fromX > heroRight)
        assertTrue("Expected head (${conn.toX}) strictly left of bars ($barsLeft)", conn.toX < barsLeft)
        assertTrue("Expected positive arrow shaft length", conn.toX > conn.fromX)
    }

    @Test
    fun `override supports in key with both dot-dot and hyphen min-max ranges`() {
        val script = """
            @canvas 1920x1080
            @scene s1
              draw icon:rocket at (400, 500) in 0.4s
              text "Long" at (960, 200) in 5.0s

            override icon_scale:0.5..2.0 move:0.5..1.5 zoom:0.7..2.2 in:1-3
        """.trimIndent()

        val timeline = DslCompiler.compile(script)
        assertTrue("Expected zero diagnostics, got ${timeline.diagnostics}", timeline.diagnostics.isEmpty())
        val durConstraint = timeline.overrideSpec.durationSec
        assertNotNull(durConstraint)
        assertEquals(1.0f, durConstraint?.min ?: 0f, 0.001f)
        assertEquals(3.0f, durConstraint?.max ?: 0f, 0.001f)

        val iconOp = timeline.ops.first { it.payload is OpPayload.DrawSvg }
        val textOp = timeline.ops.first { it.payload is OpPayload.Text }
        assertEquals(1_000_000_000L, iconOp.endNs - iconOp.startNs)
        assertEquals(3_000_000_000L, textOp.endNs - textOp.startNs)

        val parsedHyphen = OverrideScriptHelper.parseOverrideOnly("override in:0.5s-2.5s speed:0.8-2.0x")
        assertTrue("Expected zero diagnostics for hyphen range, got ${parsedHyphen.diagnostics}", parsedHyphen.diagnostics.isEmpty())
        assertEquals(0.5f, parsedHyphen.spec.durationSec?.min ?: 0f, 0.001f)
        assertEquals(2.5f, parsedHyphen.spec.durationSec?.max ?: 0f, 0.001f)
        assertEquals(0.8f, parsedHyphen.spec.speed?.min ?: 0f, 0.001f)
        assertEquals(2.0f, parsedHyphen.spec.speed?.max ?: 0f, 0.001f)

        val parsedMinMax = OverrideScriptHelper.parseOverrideOnly("override in_min:0.4s in_max:2.2s")
        assertTrue("Expected zero diagnostics for in_min/in_max, got ${parsedMinMax.diagnostics}", parsedMinMax.diagnostics.isEmpty())
        assertEquals(0.4f, parsedMinMax.spec.durationSec?.min ?: 0f, 0.001f)
        assertEquals(2.2f, parsedMinMax.spec.durationSec?.max ?: 0f, 0.001f)
    }

    @Test
    fun `dynamic icon-caption padding and external text clearance scale strictly with icon size`() {
        val smallGap = IconLayoutMetrics.svgCaptionGap(140f, 6f)
        val medGap = IconLayoutMetrics.svgCaptionGap(260f, 10f)
        val largeGap = IconLayoutMetrics.svgCaptionGap(420f, 14f)
        val hugeGap = IconLayoutMetrics.svgCaptionGap(600f, 18f)
        assertTrue("Expected monotonic SVG caption gap: $smallGap < $medGap < $largeGap < $hugeGap",
            smallGap < medGap && medGap < largeGap && largeGap < hugeGap)

        val smallExt = IconLayoutMetrics.externalTextPadding(140f, 6f)
        val largeExt = IconLayoutMetrics.externalTextPadding(420f, 14f)
        assertTrue("Expected larger external text padding for larger icon: $smallExt < $largeExt", largeExt > smallExt * 2f)

        val imgSmall = IconLayoutMetrics.imageCaptionGap(150f)
        val imgLarge = IconLayoutMetrics.imageCaptionGap(450f)
        assertTrue("Expected monotonic image caption gap: $imgSmall < $imgLarge", imgLarge > imgSmall * 2f)
    }

    @Test
    fun `colliding standalone texts and callouts are automatically separated from icons and captions while keeping shape cards intact`() {
        val script = """
            @canvas 1920x1080
            @fps 30
            @scene network | bg:#0F172A
              draw shape:card at (960, 540) size:(1720, 760) color:#FFFFFF in 0.4s
              text "Step 1: Connect to a Network" at (960, 230) size:44 color:#1E293B in 0.6s
              #id:phone draw icon:smartphone "Your Device" at (360, 480) scale:1.0 color:#3B5BDB in 0.8s
              #id:globe draw icon:globe "Internet" at (960, 480) scale:1.5 color:#15803D in 0.8s
              #id:srv draw icon:server "Web Server" at (1560, 480) scale:1.0 color:#7C3AED in 0.8s
              text "Wi-Fi or Mobile Data" at (360, 680) size:28 color:#1E293B in 0.6s
              text "Global Network" at (960, 680) size:28 color:#1E293B in 0.6s
              text "Stores Website Data" at (1560, 680) size:28 color:#1E293B in 0.6s
              callout "Your gateway to the internet" to hero color:#3B5BDB in 0.6s
        """.trimIndent()

        val timeline = DslCompiler.compile(script)
        val card = timeline.ops.first { (it.payload as? OpPayload.DrawSvg)?.asset is AssetRef.Shape }
        val title = timeline.ops.first { (it.payload as? OpPayload.Text)?.content == "Step 1: Connect to a Network" }
        val globe = timeline.ops.first { it.opId == "globe" }
        val phone = timeline.ops.first { it.opId == "phone" }
        val srv = timeline.ops.first { it.opId == "srv" }
        val subPhone = timeline.ops.first { (it.payload as? OpPayload.Text)?.content == "Wi-Fi or Mobile Data" }
        val subGlobe = timeline.ops.first { (it.payload as? OpPayload.Text)?.content == "Global Network" }
        val subSrv = timeline.ops.first { (it.payload as? OpPayload.Text)?.content == "Stores Website Data" }
        val calloutOp = timeline.ops.first { it.payload is OpPayload.Callout }
        val callout = calloutOp.payload as OpPayload.Callout

        // Title inside the backdrop shape:card must stay inside card horizontally and vertically
        assertTrue(title.bounds.cx in (card.bounds.cx - 400f)..(card.bounds.cx + 400f))
        assertTrue(title.bounds.cy < phone.bounds.cy - phone.bounds.height * 0.5f)

        // Each subtitle must sit strictly below its icon + caption (not overlapping icon or wedged above caption!)
        assertTrue(
            "Phone subtitle cy (${subPhone.bounds.cy}) should be pushed below phone+caption bottom",
            subPhone.bounds.cy > phone.bounds.cy + phone.bounds.height * 0.5f + 70f
        )
        assertTrue(
            "Globe subtitle cy (${subGlobe.bounds.cy}) should be pushed strictly below larger globe+caption",
            subGlobe.bounds.cy > subPhone.bounds.cy + 40f
        )
        assertTrue(
            "Server subtitle cy (${subSrv.bounds.cy}) should be pushed below server+caption bottom",
            subSrv.bounds.cy > srv.bounds.cy + srv.bounds.height * 0.5f + 70f
        )

        // Callout pill must NOT overlap the green globe body
        val globeTop = globe.bounds.cy - globe.bounds.height * 0.5f
        val globeBottom = globe.bounds.cy + globe.bounds.height * 0.5f
        val globeLeft = globe.bounds.cx - globe.bounds.width * 0.5f
        val globeRight = globe.bounds.cx + globe.bounds.width * 0.5f
        val pillOverlapsGlobe =
            (callout.fromX + 200f) > globeLeft &&
                (callout.fromX - 200f) < globeRight &&
                (callout.fromY + 29f) > globeTop &&
                (callout.fromY - 29f) < globeBottom
        assertTrue("Callout pill (${callout.fromX}, ${callout.fromY}) must not overlap globe", !pillOverlapsGlobe)
    }

    @Test
    fun `text clearance distance from icon scales measurably with icon scale`() {
        fun resolvedGapForScale(scale: Float): Float {
            val script = """
                @canvas 1920x1080
                @scene s1
                  draw icon:globe at (960, 480) scale:$scale in 0.8s
                  text "Note" at (960, 480) size:32 in 0.6s
            """.trimIndent()
            val tl = DslCompiler.compile(script)
            val icon = tl.ops.first { it.payload is OpPayload.DrawSvg }
            val text = tl.ops.first { it.payload is OpPayload.Text }
            val iconHalf = minOf(icon.bounds.width, icon.bounds.height) * 0.5f
            return kotlin.math.abs(text.bounds.cy - icon.bounds.cy) - iconHalf
        }

        val smallClearance = resolvedGapForScale(0.7f)
        val largeClearance = resolvedGapForScale(1.8f)
        assertTrue("Expected positive clearance at 0.7x ($smallClearance)", smallClearance > 35f)
        assertTrue("Expected larger clearance at 1.8x ($largeClearance) than 0.7x ($smallClearance)", largeClearance > smallClearance + 25f)
    }

    @Test
    fun `notebook theme card shape formula animate and 2_5d camera compile cleanly`() {
        val script = """
            @canvas 1920x1080
            @theme notebook_paper
            @scene s1 | pattern:dots_dense | grain:0.4 | vignette:0.15
              #id:orb shape orbital at (420, 520) size:(240, 240) fill:#60A5FA color:#2C5282 rings:3 shadow:stacked in 0.6s
              #id:c1 card at (1300, 520) size:(560, 340) fill:#FBF8F1 border:#2C5282 radius:20 title:"Bond Order" divider:true
                text "**Rule**: fill _{singly} first with \\sigma_{1s}" size:28 color:#1E242B
                formula "\\frac{1}{2}(10 - 6) = 2" size:48 sticker:true sticker_color:#FFFFFF
              connect orb to c1 route:elbow arrows:both head:open dashed:true in 0.5s
              animate #orb move:(100, -20) scale:1.15 rotate:12 in 0.6s
              camera tilt_x:10 tilt_y:-5 roll:2 zoom:1.1 in 0.8s
              sfx paper_slide
        """.trimIndent()

        val tl = DslCompiler.compile(script)
        assertTrue("Expected zero errors, got ${tl.diagnostics}", tl.diagnostics.none { it.severity == DiagnosticSeverity.ERROR })
        assertEquals(BoardPattern.DOTS_DENSE, tl.scenes.first().pattern)
        assertTrue(tl.ops.any { it.payload is OpPayload.Shape && (it.payload as OpPayload.Shape).kind == ShapeKind.ORBITAL })
        assertTrue(tl.ops.any { it.payload is OpPayload.Card && (it.payload as OpPayload.Card).title == "Bond Order" })
        assertTrue(tl.ops.any { it.payload is OpPayload.Formula && (it.payload as OpPayload.Formula).ast is FormulaNode.Row })
        assertTrue(tl.ops.any { it.payload is OpPayload.Animate && (it.payload as OpPayload.Animate).targetOpId == "orb" })
        val camOp = tl.ops.first { it.payload is OpPayload.Camera }.payload as OpPayload.Camera
        assertEquals(10f, camOp.targetTiltXDeg, 0.01f)
        assertEquals(-5f, camOp.targetTiltYDeg, 0.01f)
    }

    @Test
    fun `rich text and formula parsers handle nested scripts and symbols`() {
        val rich = RichTextParser.parse("**Bold** *ital* \\sigma_{1s} x^{2} [#2C5282|blue]")
        assertTrue(rich.hasMarkup)
        assertEquals("Bold ital σ1s x2 blue", rich.plainText)
        assertTrue(rich.runs.any { it.bold && it.text == "Bold" })
        assertTrue(rich.runs.any { it.subscript && it.text == "1s" })
        assertTrue(rich.runs.any { it.superscript && it.text == "2" })

        val formula = FormulaParser.parse("\\frac{1}{2}(10 - 6) = 2")
        assertTrue(formula is FormulaNode.Row)
        val children = (formula as FormulaNode.Row).children
        assertTrue(children.first() is FormulaNode.Fraction)
    }

    @Test
    fun `sfx none disables sfx per element, per scene, via @sfx, and via override`() {
        val perElement = """
            @scene s1
              #id:a draw icon:rocket at (400, 400) sfx:none in 0.8s
              text "Hello" at (400, 600) style:write sfx:none in 0.8s
              camera to #a sfx:none in 0.5s
              erase #a sfx:none in 0.4s
              transition fade sfx:none in 0.4s
        """.trimIndent()
        val tlElement = DslCompiler.compile(perElement)
        assertTrue("Expected no SFX events when sfx:none on every command, got ${tlElement.sfxEvents}", tlElement.sfxEvents.isEmpty())

        val perScene = """
            @scene s1 | sfx:none
              #id:a draw icon:rocket at (400, 400) in 0.8s
              text "Hello" at (400, 600) style:write in 0.8s
              camera to #a in 0.5s
              erase all in 0.4s
        """.trimIndent()
        val tlScene = DslCompiler.compile(perScene)
        assertTrue("Expected no SFX events when @scene has sfx:none, got ${tlScene.sfxEvents}", tlScene.sfxEvents.isEmpty())

        val headerSfx = """
            @sfx none
            @scene s1
              #id:a draw icon:rocket at (400, 400) in 0.8s
              text "Hello" at (400, 600) style:write in 0.8s
        """.trimIndent()
        val tlHeader = DslCompiler.compile(headerSfx)
        assertTrue("Expected no SFX events when @sfx none is set, got ${tlHeader.sfxEvents}", tlHeader.sfxEvents.isEmpty())

        val overrideSfx = """
            @scene s1
              #id:a draw icon:rocket at (400, 400) in 0.8s
              camera to #a in 0.5s
              erase all in 0.4s
            override sfx:none
        """.trimIndent()
        val tlOverride = DslCompiler.compile(overrideSfx)
        assertTrue("Expected no SFX events with override sfx:none, got ${tlOverride.sfxEvents}", tlOverride.sfxEvents.isEmpty())
    }

    @Test
    fun `granular sfx volume and category overrides control event gains and zero silences`() {
        val perCmd = """
            @scene s1
              #id:a draw icon:rocket at (400, 400) volume:0.25 in 0.8s
              text "Hello" at (400, 600) style:write gain:40% in 0.8s
              sfx chime volume:0.9 in 0.3s
              camera to #a sfx_volume:0.15 in 0.5s
              erase #a volume:0 in 0.4s
              transition wipe_left volume:0.35 in 0.4s
        """.trimIndent()
        val tl = DslCompiler.compile(perCmd)
        assertEquals(5, tl.sfxEvents.size)
        assertEquals(0.25f, tl.sfxEvents[0].gain, 0.01f)
        assertEquals(0.40f, tl.sfxEvents[1].gain, 0.01f)
        assertEquals(0.90f, tl.sfxEvents[2].gain, 0.01f)
        assertEquals(0.15f, tl.sfxEvents[3].gain, 0.01f)
        assertEquals(0.35f, tl.sfxEvents[4].gain, 0.01f)

        val categoryOverrides = """
            @scene s1
              #id:a draw icon:rocket at (400, 400) in 0.8s
              text "Pop" at (400, 600) style:pop in 0.5s
              camera to #a in 0.5s
              erase #a in 0.4s
              transition wipe_left in 0.4s
            override sfx_volume:0.8 write_volume:0.15 camera_volume:0.1 erase_volume:0.2 transition_volume:0.3
        """.trimIndent()
        val tlCat = DslCompiler.compile(categoryOverrides)
        assertEquals(5, tlCat.sfxEvents.size)
        assertEquals(0.15f, tlCat.sfxEvents[0].gain, 0.01f) // draw SCRIBBLE -> write_volume
        assertEquals(0.80f, tlCat.sfxEvents[1].gain, 0.01f) // text POP -> sfx_volume
        assertEquals(0.10f, tlCat.sfxEvents[2].gain, 0.01f) // camera -> camera_volume
        assertEquals(0.20f, tlCat.sfxEvents[3].gain, 0.01f) // erase -> erase_volume
        assertEquals(0.30f, tlCat.sfxEvents[4].gain, 0.01f) // transition -> transition_volume
    }

    @Test
    fun `expanded icon, shape, theme, and hand catalogs have no duplicates and compile cleanly`() {
        val names = com.jua.wbeditor.svg.BundledIconCatalog.iconNames
        assertEquals("Expected zero duplicate icon names", names.size, names.distinct().size)
        assertTrue(names.size >= 115)
        for (expected in listOf("tree", "car", "graduation_cap", "stethoscope", "music_note", "medal", "arrow_left", "doctor", "scissors", "molecule")) {
            assertTrue("Missing bundled icon '$expected'", expected in names)
        }

        val script = """
            @canvas 1920x1080
            @theme cyber_neon
            @hand chalk
            @scene catalog_check
              shape thought_bubble at (300, 300) size:(260, 160) in 0.5s
              shape banner at (700, 300) size:(320, 100) in 0.5s
              shape cylinder at (1100, 300) size:(180, 200) in 0.5s
              shape blob at (1500, 300) size:(220, 180) in 0.5s
              shape chevron at (400, 650) size:(240, 120) in 0.5s
              shape number_line at (1100, 650) size:(800, 80) points:9 in 0.6s
              draw icon:scissors "Cas9" at (300, 880) in 0.5s
        """.trimIndent()
        val tl = DslCompiler.compile(script)
        assertTrue("Expected zero errors, got ${tl.diagnostics}", tl.diagnostics.none { it.severity == DiagnosticSeverity.ERROR })
        assertEquals(7, tl.ops.size)
    }

    @Test
    fun `science pack icons, charts, shapes, and themes compile cleanly`() {
        val names = com.jua.wbeditor.svg.BundledIconCatalog.iconNames
        assertTrue(names.size >= 145)
        for (expected in listOf(
            "mitochondria", "nucleus", "chloroplast", "bacteria", "neuron", "heart_anatomical",
            "beaker", "bunsen_burner", "pipette", "petri_dish", "radiation",
            "protractor", "geometry_compass", "pi",
            "resistor", "capacitor", "diode", "prism", "lens", "spring", "pulley", "pendulum"
        )) {
            assertTrue("Missing science icon '$expected'", expected in names)
        }

        val script = """
            @canvas 1920x1080
            @theme clinical_lab
            @hand pen
            @scene science_check
              shape coordinate_plane at (360, 320) size:(320, 260) in 0.5s
              shape magnifier at (760, 320) size:(180, 180) in 0.4s
              shape resistor at (1100, 280) size:(220, 90) in 0.4s
              shape capacitor at (1460, 280) size:(180, 110) in 0.4s
              shape spring_coil at (1100, 460) size:(240, 100) cycles:4 in 0.4s
              shape lens_convex at (1460, 480) size:(100, 220) in 0.4s
              shape prism at (1720, 480) size:(180, 180) in 0.4s
              chart scatter [1:2.1, 2:3.9, 3:6.2, 4:8.1] at (360, 780) size:(420, 260) in 0.6s
              chart histogram ["0-10":4, "10-20":9, "20-30":6, "30-40":2] at (960, 780) size:(420, 260) in 0.6s
              chart box_plot [A:12, B:18, C:24, D:31, E:45] at (1560, 780) size:(420, 260) in 0.6s
              transition fade in 0.4s
            @scene bio_check | theme:nature_doc
              draw icon:mitochondria "Powerhouse" at (480, 540) in 0.5s
              draw icon:chloroplast "Plastid" at (960, 540) in 0.5s
        """.trimIndent()
        val tl = DslCompiler.compile(script)
        assertTrue("Expected zero errors, got ${tl.diagnostics}", tl.diagnostics.none { it.severity == DiagnosticSeverity.ERROR })
        assertEquals(12, tl.ops.size)
    }

    @Test
    fun `custom sfx file and scene music volume compile without warnings`() {
        val script = """
            @canvas 1920x1080
            @scene audio_test | music:"downloads/bgm.mp3" | music_volume:0.65 | voice_file:"narration.mp3" | voice_volume:0.9
              text "Sound Check" at (960, 540) in 0.5s
              sfx "explosion.mp3" volume:0.8
        """.trimIndent()
        val tl = DslCompiler.compile(script)
        assertTrue("Expected zero warnings/errors, got ${tl.diagnostics}", tl.diagnostics.isEmpty())
        assertEquals("downloads/bgm.mp3", tl.scenes.first().musicPath)
        assertEquals(0.65f, tl.scenes.first().musicVolume, 0.01f)
        assertEquals(0.9f, tl.scenes.first().voiceVolume, 0.01f)
        val customSfx = tl.sfxEvents.firstOrNull { it.kind == SfxKind.CUSTOM }
        assertNotNull(customSfx)
        assertEquals("explosion.mp3", customSfx?.customPath)
        assertEquals(0.8f, customSfx?.gain ?: 0f, 0.01f)
    }
}


