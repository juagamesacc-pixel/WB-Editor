package com.jua.wbeditor.dsl

import com.jua.wbeditor.svg.BundledIconCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DslValidationRegressionTest {

    @Test
    fun `rejects unknown theme, font, hand, and transition with structured codes`() {
        val script = """
            @canvas 1920x1080
            @theme neon_space
            @font comic_sans
            @hand brush

            @scene intro
              text "Hello" at (960, 540)
              transition dissolve_magic in 0.5s
        """.trimIndent()

        val compiled = DslCompiler.compile(script)
        val codes = compiled.diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }.mapNotNull { it.code }.toSet()
        assertTrue("Expected UNKNOWN_THEME in $codes", "UNKNOWN_THEME" in codes)
        assertTrue("Expected UNKNOWN_FONT in $codes", "UNKNOWN_FONT" in codes)
        assertTrue("Expected UNKNOWN_HAND in $codes", "UNKNOWN_HAND" in codes)
        assertTrue("Expected UNKNOWN_TRANSITION in $codes", "UNKNOWN_TRANSITION" in codes)
    }

    @Test
    fun `flags duplicate scene IDs, duplicate element IDs, unknown icon, and invalid color`() {
        val script = """
            @canvas 1920x1080
            @scene intro | bg:#FAFAFA
              #id:item1 draw icon:nonexistent_icon_xyz at (400, 540) color:#ZZZZZZ
              #id:item1 text "Duplicate ID" at (960, 540)

            @scene intro
              text "Duplicate Scene" at (960, 540)
        """.trimIndent()

        val compiled = DslCompiler.compile(script)
        val codes = compiled.diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }.mapNotNull { it.code }.toSet()
        assertTrue("Expected UNKNOWN_ICON in $codes", "UNKNOWN_ICON" in codes)
        assertTrue("Expected INVALID_COLOR in $codes", "INVALID_COLOR" in codes)
        assertTrue("Expected DUPLICATE_ELEMENT_ID in $codes", "DUPLICATE_ELEMENT_ID" in codes)
        assertTrue("Expected DUPLICATE_SCENE_ID in $codes", "DUPLICATE_SCENE_ID" in codes)
    }

    @Test
    fun `flags invalid chart data and quality warnings`() {
        val script = """
            @canvas 1920x1080
            @scene s1 | bg:#FFFFFF
              chart donut [A:-10, B:abc] at (960, 540)
              text "" at (960, 200) size:10 color:#FAFAFA
        """.trimIndent()

        val compiled = DslCompiler.compile(script)
        val allCodes = compiled.diagnostics.mapNotNull { it.code }.toSet()
        assertTrue("Expected NEGATIVE_CHART_VALUE in $allCodes", "NEGATIVE_CHART_VALUE" in allCodes)
        assertTrue("Expected INVALID_CHART_DATA in $allCodes", "INVALID_CHART_DATA" in allCodes)
        assertTrue("Expected BLANK_TEXT in $allCodes", "BLANK_TEXT" in allCodes)
        assertTrue("Expected SMALL_FONT_SIZE in $allCodes", "SMALL_FONT_SIZE" in allCodes)
        assertTrue("Expected LOW_CONTRAST in $allCodes", "LOW_CONTRAST" in allCodes)
    }

    @Test
    fun `science icons are bundled and compilation is deterministic`() {
        listOf("dna", "atom", "flask", "microscope", "cell", "network", "globe", "lock", "key", "layers").forEach { name ->
            assertNotNull("Expected bundled icon '$name'", BundledIconCatalog.find(name))
        }

        val script = """
            @canvas 1920x1080
            @fps 30
            @theme whiteboard_modern

            @scene bio
              #id:dna draw icon:dna at (480, 540) scale:1.2 in 1.0s
              #id:atom draw icon:atom at (1440, 540) scale:1.2 in 1.0s
              connect dna -> atom in 0.6s
        """.trimIndent()

        val run1 = DslCompiler.compile(script)
        val run2 = DslCompiler.compile(script)
        assertEquals(run1.totalDurationNs, run2.totalDurationNs)
        assertEquals(run1.scenes.size, run2.scenes.size)
        assertEquals(run1.ops.size, run2.ops.size)
        assertEquals(run1.ops.map { it.bounds }, run2.ops.map { it.bounds })
        assertTrue(run1.diagnostics.none { it.severity == DiagnosticSeverity.ERROR })
    }
}
