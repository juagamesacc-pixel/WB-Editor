package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.example.data.ProjectRepository
import com.example.dsl.AssetRef
import com.example.dsl.DslCompiler
import com.example.dsl.LlmPromptSpec
import com.example.encoder.EncoderProfileSelector
import com.example.encoder.ExportResolution
import com.example.render.BakedTimeline
import com.example.render.DeterministicFrameRenderer
import com.example.render.Viewport
import com.example.render.resolveSceneCameraState
import com.example.svg.SvgAssetRepository
import com.example.svg.SvgDrawKind
import com.example.svg.SvgPreScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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

        val renderer = DeterministicFrameRenderer(context)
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
        val context = ApplicationProvider.getApplicationContext<Context>()
        val script = """
            @canvas 1280x720
            @hand stylus
            @scene s1 | bg:#FAFAFA
              text "Hello World!" at (640, 360) size:68 style:write hand:stylus in 1.2s
        """.trimIndent()
        val compiled = DslCompiler.compile(script)
        assertEquals(1, compiled.ops.size)
        val timeline = BakedTimeline(compiled, emptyMap())

        val renderer = DeterministicFrameRenderer(context)
        val bmp = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val vp = Viewport(640, 360)

        for (step in 0..10) {
            val tNs = (compiled.totalDurationNs * (step / 10f)).toLong()
            renderer.render(canvas, timeline, tNs, vp)
        }
        bmp.recycle()
    }

    @Test
    fun `encoder dimensions preserve arbitrary aspect ratios like 4_5 and stay even`() {
        assertEquals(1920 to 1080, EncoderProfileSelector.resolveDimensions(ExportResolution.FHD_1080, 1920, 1080))
        assertEquals(1080 to 1920, EncoderProfileSelector.resolveDimensions(ExportResolution.FHD_1080, 1080, 1920))
        assertEquals(1080 to 1080, EncoderProfileSelector.resolveDimensions(ExportResolution.FHD_1080, 1080, 1080))

        val (w45, h45) = EncoderProfileSelector.resolveDimensions(ExportResolution.FHD_1080, 1080, 1350)
        assertEquals(0, w45 % 2)
        assertEquals(0, h45 % 2)
        assertTrue(h45 > w45)
        assertEquals(4f / 5f, w45.toFloat() / h45.toFloat(), 0.01f)

        assertEquals("4:5", ProjectRepository.computeAspectRatioLabel(1080, 1350))
        assertEquals("16:9", ProjectRepository.computeAspectRatioLabel(1920, 1080))
        assertEquals("9:16", ProjectRepository.computeAspectRatioLabel(1080, 1920))
        assertEquals("1:1", ProjectRepository.computeAspectRatioLabel(1080, 1080))
    }

    @Test
    fun `resolveSceneCameraState interpolates zoom and pan deterministically`() {
        val script = """
            @canvas 1920x1080
            @scene s1
              camera zoom:2.0 pan:(1400, 300) in 1.0s ease:linear
        """.trimIndent()
        val compiled = DslCompiler.compile(script)
        val startCam = resolveSceneCameraState(compiled, 0, 0L)
        assertEquals(1.0f, startCam.zoom, 0.01f)
        assertEquals(960f, startCam.panX, 0.5f)
        assertEquals(540f, startCam.panY, 0.5f)

        val midCam = resolveSceneCameraState(compiled, 0, 500_000_000L)
        assertEquals(1.5f, midCam.zoom, 0.02f)
        assertEquals(1180f, midCam.panX, 1f)
        assertEquals(420f, midCam.panY, 1f)

        val endCam = resolveSceneCameraState(compiled, 0, 1_000_000_000L)
        assertEquals(2.0f, endCam.zoom, 0.01f)
        assertEquals(1400f, endCam.panX, 0.5f)
        assertEquals(300f, endCam.panY, 0.5f)
    }

    @Test
    fun `svg repository blocks external path traversal and preserves tier1 fill and stroke`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rootDir = File(context.filesDir, "sec_svg_projects").apply { mkdirs() }
        val secretFile = File(context.filesDir, "secret_outside.svg")
        secretFile.writeText("""<svg viewBox="0 0 100 100"><circle cx="50" cy="50" r="40" fill="#15803D"/></svg>""")

        val repo = SvgAssetRepository { rootDir }
        val traversal = repo.getOrBake(AssetRef.SvgFile("../../secret_outside.svg"), naturalOrder = true, projectId = "proj1")
        assertTrue(traversal.contours.isNotEmpty())
        assertTrue(traversal.warning?.contains("not found") == true)
        assertFalse(traversal.contours.any { it.hasFill && it.fillColor == 0xFF15803D.toInt() })

        val tier1Svg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">
              <rect x="10" y="10" width="80" height="40" rx="8" fill="#3B5BDB" stroke="#0F172A" stroke-width="4"/>
              <circle cx="50" cy="75" r="15" fill="#15803D"/>
            </svg>
        """.trimIndent().toByteArray()
        val baked = repo.bakeSvgBytes("tier1_shapes", tier1Svg)
        assertTrue(baked.contours.any { it.hasFill && it.fillColor == 0xFF3B5BDB.toInt() })
        assertTrue(baked.contours.any { it.hasStroke && it.strokeColor == 0xFF0F172A.toInt() })
        assertTrue(baked.contours.any { it.hasFill && it.fillColor == 0xFF15803D.toInt() })
    }
}

