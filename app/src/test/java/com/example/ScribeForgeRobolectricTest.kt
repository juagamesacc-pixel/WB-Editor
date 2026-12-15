package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.example.dsl.AssetRef
import com.example.dsl.DslCompiler
import com.example.dsl.LlmPromptSpec
import com.example.render.BakedTimeline
import com.example.render.DeterministicFrameRenderer
import com.example.render.Viewport
import com.example.svg.SvgAssetRepository
import com.example.svg.SvgPreScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScribeForgeRobolectricTest {

    @Test
    fun `app name matches ScribeForge`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("ScribeForge", context.getString(R.string.app_name))
    }

    @Test
    fun `svg security pre-scanner blocks XXE DOCTYPE and accepts valid svg`() {
        val malicious = """<!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><svg/>""".toByteArray()
        val blocked = SvgPreScanner.scan(malicious)
        assertFalse(blocked.safe)

        val valid = """<svg viewBox="0 0 100 100"><path d="M10 10 L90 90" stroke="#000"/></svg>""".toByteArray()
        val ok = SvgPreScanner.scan(valid)
        assertTrue(ok.safe)
        assertTrue(ok.tier1Eligible)
    }

    @Test
    fun `tier 2 AndroidSVG PathCaptureCanvas and renderer render template frames cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = SvgAssetRepository { File(context.filesDir, "test_projects") }

        val customSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 120 120">
              <defs><style>.cls{fill:#3B5BDB;}</style></defs>
              <g transform="translate(10,10)">
                <rect class="cls" x="10" y="10" width="80" height="80" rx="12"/>
                <circle cx="50" cy="50" r="20" fill="#FF5C5C"/>
              </g>
            </svg>
        """.trimIndent().toByteArray()

        val bakedCustom = repo.bakeSvgBytes("custom_test", customSvg)
        assertTrue(bakedCustom.key == "custom_test")

        val tpl = LlmPromptSpec.starterTemplates.first()
        val compiled = DslCompiler.compile(tpl.script)
        val bakedRocket = repo.getOrBake(AssetRef.Icon("rocket"), naturalOrder = true)
        val timeline = BakedTimeline(compiled, mapOf("${AssetRef.Icon("rocket")}:true" to bakedRocket))

        val renderer = DeterministicFrameRenderer()
        val bmp = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val vp = Viewport(640, 360)

        for (pct in listOf(0f, 0.25f, 0.5f, 0.75f, 1.0f)) {
            val tNs = (compiled.totalDurationNs * pct).toLong()
            renderer.render(canvas, timeline, tNs, vp)
        }
        bmp.recycle()
    }

    @Test
    fun `text write animation bakes glyph contours and renders stylus frames cleanly`() {
        val script = """
            @canvas 1280x720
            @hand stylus
            @scene s1 | bg:#FAFAFA
              text "Hello World!" at (640, 360) size:68 style:write hand:stylus in 1.2s
        """.trimIndent()
        val compiled = DslCompiler.compile(script)
        assertEquals(1, compiled.ops.size)
        val timeline = BakedTimeline(compiled, emptyMap())

        val renderer = DeterministicFrameRenderer()
        val bmp = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val vp = Viewport(640, 360)

        for (step in 0..10) {
            val tNs = (compiled.totalDurationNs * (step / 10f)).toLong()
            renderer.render(canvas, timeline, tNs, vp)
        }
        bmp.recycle()
    }
}
