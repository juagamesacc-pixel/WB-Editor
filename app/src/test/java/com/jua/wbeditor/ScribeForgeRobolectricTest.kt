package com.jua.wbeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.jua.wbeditor.data.ProjectRepository
import com.jua.wbeditor.dsl.AssetRef
import com.jua.wbeditor.dsl.DslCompiler
import com.jua.wbeditor.dsl.LlmPromptSpec
import com.jua.wbeditor.encoder.EncoderProfileSelector
import com.jua.wbeditor.encoder.ExportResolution
import com.jua.wbeditor.render.BakedTimeline
import com.jua.wbeditor.render.DeterministicFrameRenderer
import com.jua.wbeditor.render.Viewport
import com.jua.wbeditor.render.resolveSceneCameraState
import com.jua.wbeditor.svg.SvgAssetRepository
import com.jua.wbeditor.svg.SvgDrawKind
import com.jua.wbeditor.svg.SvgPreScanner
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

    @Test
    fun `cloudflare tunnel manager resolves libcloudflared from nativeLibraryDir and fallback names`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeLibRoot = File(context.cacheDir, "fake_lib_root").apply { mkdirs() }
        val arm64Dir = File(fakeLibRoot, "arm64").apply { mkdirs() }
        context.applicationInfo.nativeLibraryDir = arm64Dir.absolutePath

        val mgr = com.jua.wbeditor.mcp.CloudflareTunnelManager(context)
        assertFalse(mgr.isBinaryAvailable())

        val namedCloudflared = File(arm64Dir, "cloudflared").apply { writeBytes(ByteArray(32) { 1 }) }
        assertTrue(mgr.isBinaryAvailable())
        assertEquals(namedCloudflared.absolutePath, mgr.resolveBinaryFile().absolutePath)

        val canonicalLib = File(arm64Dir, "libcloudflared.so").apply { writeBytes(ByteArray(32) { 2 }) }
        assertTrue(mgr.isBinaryAvailable())
        assertEquals(canonicalLib.absolutePath, mgr.resolveBinaryFile().absolutePath)

        fakeLibRoot.deleteRecursively()
    }

    @Test
    fun `sfx synthesizer scales PCM duration and builds playable timeline clips`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shortScribble = com.jua.wbeditor.audio.SfxSynthesizer.getPcm(com.jua.wbeditor.dsl.SfxKind.SCRIBBLE, 300_000_000L)
        val longScribble = com.jua.wbeditor.audio.SfxSynthesizer.getPcm(com.jua.wbeditor.dsl.SfxKind.SCRIBBLE, 1_500_000_000L)
        assertTrue("Long scribble should contain more PCM samples", longScribble.size > shortScribble.size * 3)
        assertTrue("Scribble PCM should have audible amplitude", longScribble.maxOf { kotlin.math.abs(it.toInt()) } > 4_000)

        val script = """
            @canvas 1080x1920
            @scene s1
              draw icon:brain "AI" at (540, 800) scale:1.5 in 1.2s
              counter 0 to 100 at (540, 1400) in 1.0s
        """.trimIndent()
        val compiled = DslCompiler.compile(script)
        val clips = com.jua.wbeditor.audio.AudioMixBuilder.buildClips(context, "test_sfx_proj", compiled, includeAudio = true)
        assertTrue(clips.isNotEmpty())
        assertTrue(clips.all { it.gain > 0f && it.pcm48kStereo.isNotEmpty() })
    }

    @Test
    fun `large scaled icon with caption renders cleanly and portrait AVC preset remains supported`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = SvgAssetRepository { File(context.filesDir, "caption_test_projects") }
        val script = """
            @canvas 1080x1920
            @scene s1 | bg:#0F172A
              draw icon:brain "AI" at (540, 900) scale:2.2 in 1.0s
        """.trimIndent()
        val compiled = DslCompiler.compile(script)
        val bakedBrain = repo.getOrBake(AssetRef.Icon("brain"), naturalOrder = true)
        val timeline = BakedTimeline(compiled, mapOf("${AssetRef.Icon("brain")}:true" to bakedBrain))
        val renderer = DeterministicFrameRenderer(context)
        val bmp = Bitmap.createBitmap(540, 960, Bitmap.Config.ARGB_8888)
        renderer.render(Canvas(bmp), timeline, compiled.totalDurationNs, Viewport(540, 960))
        bmp.recycle()

        val portraitPreset = EncoderProfileSelector.probePreset(
            res = ExportResolution.FHD_1080,
            fps = 30,
            codec = com.jua.wbeditor.encoder.ExportCodec.AVC,
            logicalWidth = 1080,
            logicalHeight = 1920
        )
        assertTrue(portraitPreset.supported)
        assertEquals(0, portraitPreset.targetWidth % 2)
        assertEquals(0, portraitPreset.targetHeight % 2)
    }

    @Test
    fun `mcp foreground service promotes immediately with persistent specialUse notification and stops cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.jua.wbeditor.mcp.McpServerController.saveConfig(
            context,
            com.jua.wbeditor.mcp.McpTunnelConfig(
                port = 0,
                allowLanAccess = false,
                authMode = com.jua.wbeditor.mcp.TunnelAuthMode.TOKEN_AUTH,
                authToken = "sf_robolectric_test_token",
                enableCloudflareTunnel = false
            )
        )
        val startIntent = android.content.Intent(context, com.jua.wbeditor.mcp.McpTunnelForegroundService::class.java)
        val controller = org.robolectric.Robolectric.buildService(com.jua.wbeditor.mcp.McpTunnelForegroundService::class.java, startIntent)
        val service = controller.create().startCommand(0, 0).get()

        val shadowService = org.robolectric.Shadows.shadowOf(service)
        assertFalse(shadowService.isStoppedBySelf)
        assertTrue(com.jua.wbeditor.mcp.McpStateBus.state.value.serverRunning)
        assertTrue(com.jua.wbeditor.mcp.McpServerController.isServerDesired(context))
        assertEquals(
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            service.foregroundServiceType
        )
        assertTrue(shadowService.lastForegroundNotificationId != 0)

        val notif = shadowService.lastForegroundNotification
        assertTrue("Expected non-null persistent notification", notif != null)
        assertTrue(
            "Expected ongoing notification flag",
            (notif!!.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0
        )
        assertTrue(
            "Expected Stop action on notification",
            notif.actions?.any { it.title?.toString() == context.getString(R.string.mcp_action_stop) } == true
        )

        val stopIntent = android.content.Intent(context, com.jua.wbeditor.mcp.McpTunnelForegroundService::class.java).apply {
            action = com.jua.wbeditor.mcp.McpTunnelForegroundService.ACTION_STOP
        }
        service.onStartCommand(stopIntent, 0, 1)
        assertFalse(com.jua.wbeditor.mcp.McpStateBus.state.value.serverRunning)
        assertFalse(com.jua.wbeditor.mcp.McpServerController.isServerDesired(context))
        assertTrue(shadowService.isForegroundStopped)
        assertTrue(shadowService.isStoppedBySelf)
        controller.destroy()
    }

    @Test
    fun `rendered icon caption has zero pixel overlap and dynamic blank padding scales with icon size`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = SvgAssetRepository { File(context.filesDir, "pixel_gap_test_projects") }
        val bakedGlobe = repo.getOrBake(AssetRef.Icon("globe"), naturalOrder = true)
        val renderer = DeterministicFrameRenderer(context)

        fun measureBlankPixelGap(scale: Float): Int {
            val script = """
                @canvas 1080x1920
                @scene s1 | bg:#FFFFFF
                  draw icon:globe "Éxample Ârt" at (540, 700) scale:$scale color:#15803D in 1.0s
            """.trimIndent()
            val compiled = DslCompiler.compile(script)
            val timeline = BakedTimeline(compiled, mapOf("${AssetRef.Icon("globe")}:true" to bakedGlobe))
            val bmp = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
            renderer.render(Canvas(bmp), timeline, compiled.totalDurationNs, Viewport(1080, 1920))

            // Scan horizontal rows across the center strip for green icon/caption ink (#15803D),
            // ignoring subtle background paper dot texture.
            val rowHasInk = BooleanArray(1920)
            for (y in 200 until 1700) {
                for (x in 140 until 940) {
                    val px = bmp.getPixel(x, y)
                    val g = android.graphics.Color.green(px)
                    val r = android.graphics.Color.red(px)
                    val b = android.graphics.Color.blue(px)
                    if (g - r > 20 && g - b > 10) {
                        rowHasInk[y] = true
                        break
                    }
                }
            }
            bmp.recycle()

            // Find the icon ink block (ends below y=700) followed by a contiguous blank whitespace
            // band (zero ink rows), followed by the caption ink block.
            var y = 200
            while (y < 1700 && !rowHasInk[y]) y++
            while (y < 1700 && rowHasInk[y]) y++
            val iconInkEndRow = y
            var gapRows = 0
            while (y < 1700 && !rowHasInk[y]) {
                gapRows++
                y++
            }
            assertTrue("Expected caption ink below gap at scale:$scale (y=$y)", y < 1700 && rowHasInk[y])
            assertTrue("Expected icon ink to end below center at scale:$scale (end=$iconInkEndRow)", iconInkEndRow > 700)
            return gapRows
        }

        val gapSmall = measureBlankPixelGap(0.7f)
        val gapMedium = measureBlankPixelGap(1.4f)
        val gapLarge = measureBlankPixelGap(2.2f)

        assertTrue("Expected strictly positive blank gap at 0.7x, was $gapSmall", gapSmall >= 18)
        assertTrue("Expected dynamic gap to scale from 0.7x ($gapSmall) to 1.4x ($gapMedium)", gapMedium > gapSmall + 10)
        assertTrue("Expected dynamic gap to scale from 1.4x ($gapMedium) to 2.2x ($gapLarge)", gapLarge > gapMedium + 12)
    }

    @Test
    fun `notebook explainer scene with card formula animate and 2_5d tilt renders cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val script = com.jua.wbeditor.dsl.LlmPromptSpec.starterTemplates
            .first { it.id == "tpl_notebook_explainer" }
            .script
        val compiled = DslCompiler.compile(script)
        assertTrue(compiled.diagnostics.none { it.severity == com.jua.wbeditor.dsl.DiagnosticSeverity.ERROR })

        val timeline = BakedTimeline(compiled, emptyMap())
        val renderer = DeterministicFrameRenderer(context)
        val bmp = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        renderer.render(canvas, timeline, compiled.totalDurationNs / 2L, Viewport(960, 540))
        renderer.render(canvas, timeline, compiled.totalDurationNs, Viewport(960, 540))
        val centerPixel = bmp.getPixel(480, 270)
        assertTrue("Rendered frame should not be transparent", android.graphics.Color.alpha(centerPixel) == 255)
        bmp.recycle()

        val paperSfx = com.jua.wbeditor.audio.SfxSynthesizer.getPcm(com.jua.wbeditor.dsl.SfxKind.PAPER_SLIDE)
        val inkSfx = com.jua.wbeditor.audio.SfxSynthesizer.getPcm(com.jua.wbeditor.dsl.SfxKind.INK_SWIPE)
        val softPopSfx = com.jua.wbeditor.audio.SfxSynthesizer.getPcm(com.jua.wbeditor.dsl.SfxKind.SOFT_POP)
        assertTrue(paperSfx.isNotEmpty() && inkSfx.isNotEmpty() && softPopSfx.isNotEmpty())
    }
}
