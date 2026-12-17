package com.jua.wbeditor.encoder

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.MediaStore
import android.view.Surface
import com.jua.wbeditor.audio.AudioMixBuilder
import com.jua.wbeditor.audio.AudioPrePassEngine
import com.jua.wbeditor.audio.TtsVoiceCache
import com.jua.wbeditor.dsl.CursorStyle
import com.jua.wbeditor.dsl.DslCompiler
import com.jua.wbeditor.dsl.OpPayload
import com.jua.wbeditor.render.BakedTimeline
import com.jua.wbeditor.render.DeterministicFrameRenderer
import com.jua.wbeditor.render.Viewport
import com.jua.wbeditor.svg.SvgAssetRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

data class ExportResult(
    val success: Boolean,
    val mediaUri: Uri? = null,
    val displayName: String? = null,
    val durationMs: Long = 0L,
    val totalFrames: Int = 0,
    val elapsedMs: Long = 0L,
    val errorMessage: String? = null
)

class EglVideoExporter(
    private val context: Context,
    private val svgRepo: SvgAssetRepository
) {
    private val renderer = DeterministicFrameRenderer(context)
    private val audioEngine = AudioPrePassEngine(context)

    suspend fun export(
        projectId: String,
        projectTitle: String,
        scriptSource: String,
        preset: ExportPresetConfig,
        cancelFlag: AtomicBoolean,
        defaultCursorOverride: CursorStyle? = null,
        defaultOverrideSource: String? = null,
        onProgress: (phase: String, currentFrame: Int, totalFrames: Int) -> Unit
    ): ExportResult = withContext(Dispatchers.Default) {
        val startTimeWall = System.currentTimeMillis()
        val imageMap = mutableMapOf<String, Bitmap>()

        try {
            // 1. Compile DSL & pre-bake referenced SVGs + raster photos off the hot loop
            onProgress("Preparing timeline & assets...", 0, 1)
            val compiled = DslCompiler.compile(
                source = scriptSource,
                defaultCursorOverride = defaultCursorOverride,
                defaultOverrideSource = defaultOverrideSource
            )

            val svgMap = mutableMapOf<String, com.jua.wbeditor.svg.BakedSvg>()
            val assetsDir = File(context.filesDir, "projects/$projectId/assets").canonicalFile
            val assetsPrefix = assetsDir.path + File.separator
            for (op in compiled.ops) {
                when (val p = op.payload) {
                    is OpPayload.DrawSvg -> {
                        val key = "${p.asset}:${p.naturalOrder}"
                        if (!svgMap.containsKey(key)) {
                            svgMap[key] = svgRepo.getOrBake(p.asset, p.naturalOrder, projectId)
                        }
                    }
                    is OpPayload.DrawImage -> {
                        if (!imageMap.containsKey(p.path)) {
                            val file = listOf(
                                File(assetsDir, p.path.substringAfterLast('/').substringAfterLast('\\')),
                                File(assetsDir, p.path)
                            ).firstOrNull { cand ->
                                val canon = try { cand.canonicalFile } catch (_: Exception) { null }
                                canon != null && canon.path.startsWith(assetsPrefix) && canon.exists() && canon.isFile
                            }
                            if (file != null) {
                                decodeSampledBitmap(file, 1920)?.let { bmp ->
                                    imageMap[p.path] = bmp
                                }
                            }
                        }
                    }
                    else -> Unit
                }
            }
            val bakedTimeline = BakedTimeline(compiled, svgMap, imageMap)

            // Resolve export range (full project or single scene)
            val targetScene = preset.sceneIndexOnly?.let { compiled.scenes.getOrNull(it) }
            val windowStartNs = targetScene?.startNs ?: 0L
            val windowEndNs = targetScene?.endNs ?: compiled.totalDurationNs
            val windowDurationNs = (windowEndNs - windowStartNs).coerceAtLeast(100_000_000L)

            // 2. Synthesize voiceovers (if needed) + mix procedural SFX, voice & ducked music into 48kHz Stereo AAC
            val tmpDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val aacTmp = File(tmpDir, "audio_${projectId}.m4a")
            aacTmp.delete()
            val voiceCache = if (preset.includeAudio && compiled.scenes.any { !it.voiceText.isNullOrBlank() || !it.voiceFile.isNullOrBlank() }) {
                onProgress("Preparing narration audio...", 0, 1)
                TtsVoiceCache(File(context.filesDir, "projects/$projectId/voice_cache")).also { cache ->
                    audioEngine.synthesizeSceneVoices(compiled, cache)
                }
            } else null
            val audioClips = AudioMixBuilder.buildClips(
                context = context,
                projectId = projectId,
                timeline = compiled,
                includeAudio = preset.includeAudio,
                sceneWindowStartNs = windowStartNs,
                sceneWindowEndNs = windowEndNs,
                voiceCache = voiceCache
            )
            val audioEncoded = if (audioClips.isNotEmpty()) {
                onProgress("Mixing SFX & audio track...", 0, 1)
                audioEngine.encodeMixedAacTrack(audioClips, windowDurationNs, aacTmp, cancelFlag)
            } else false

            if (cancelFlag.get() || !coroutineContext.isActive) {
                aacTmp.delete()
                return@withContext ExportResult(success = false, errorMessage = "Export cancelled")
            }

            // 3. Video Encode via Dedicated EGL Surface + eglPresentationTimeANDROID
            val videoTmp = File(tmpDir, "video_${projectId}.mp4")
            val finalTmp = File(tmpDir, "final_${projectId}.mp4")
            videoTmp.delete()
            finalTmp.delete()

            val fps = preset.fps.coerceIn(24, 60)
            val totalFrames = ((windowDurationNs * fps) / 1_000_000_000L)
                .toInt()
                .coerceAtLeast(1)

            val encodeErrorRef = arrayOfNulls<String>(1)
            val videoOk = encodeVideoTrackEgl(
                bakedTimeline = bakedTimeline,
                preset = preset,
                windowStartNs = windowStartNs,
                totalFrames = totalFrames,
                outFile = videoTmp,
                cancelFlag = cancelFlag,
                onFrame = { frame -> onProgress("Rendering ${preset.resolution.label}", frame, totalFrames) },
                onError = { err -> encodeErrorRef[0] = err }
            )

            if (!videoOk || cancelFlag.get() || !coroutineContext.isActive) {
                videoTmp.delete()
                aacTmp.delete()
                val detail = encodeErrorRef[0]?.let { ": $it" } ?: ""
                return@withContext ExportResult(
                    success = false,
                    errorMessage = if (cancelFlag.get()) "Export cancelled" else "Video encoder failed$detail"
                )
            }

            // 4. Interleave video + audio cleanly (or promote videoTmp directly if silent)
            onProgress("Finalizing MP4 container...", totalFrames, totalFrames)
            val muxTarget = if (audioEncoded && aacTmp.exists() && aacTmp.length() > 0L) {
                muxVideoAndAudio(videoTmp, aacTmp, finalTmp)
                finalTmp
            } else {
                videoTmp
            }

            // 5. Fast decode sanity check on Frame 0 (catches silent OEM black-frame bugs)
            val retriever = MediaMetadataRetriever()
            var sanityPassed = false
            try {
                retriever.setDataSource(muxTarget.absolutePath)
                val frame0 = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                sanityPassed = frame0 != null && frame0.width > 0 && frame0.height > 0
                frame0?.recycle()
            } catch (_: Exception) {
                sanityPassed = false
            } finally {
                try { retriever.release() } catch (_: Exception) {}
            }

            if (!sanityPassed) {
                return@withContext ExportResult(
                    success = false,
                    errorMessage = "Output verification failed on frame 0 decode"
                )
            }

            // 6. Atomic MediaStore Publish (IS_PENDING = 1 -> 0)
            val safeName = projectTitle.replace(Regex("[^A-Za-z0-9_\\- ]"), "").trim().ifEmpty { "ScribeForge" }
            val sceneTag = if (targetScene != null) "_${targetScene.id}" else ""
            val fileName = "${safeName}${sceneTag}_${System.currentTimeMillis()}.mp4"
            val publishedUri = publishToMediaStore(muxTarget, fileName)

            videoTmp.delete()
            aacTmp.delete()
            finalTmp.delete()

            ExportResult(
                success = publishedUri != null,
                mediaUri = publishedUri,
                displayName = fileName,
                durationMs = windowDurationNs / 1_000_000L,
                totalFrames = totalFrames,
                elapsedMs = System.currentTimeMillis() - startTimeWall,
                errorMessage = if (publishedUri == null) "Failed saving video to Gallery" else null
            )
        } catch (e: Exception) {
            ExportResult(success = false, errorMessage = "${e.javaClass.simpleName}: ${e.message ?: "Export error"}")
        } finally {
            imageMap.values.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun decodeSampledBitmap(file: File, maxDim: Int): Bitmap? {
        if (!file.exists() || !file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun encodeVideoTrackEgl(
        bakedTimeline: BakedTimeline,
        preset: ExportPresetConfig,
        windowStartNs: Long,
        totalFrames: Int,
        outFile: File,
        cancelFlag: AtomicBoolean,
        onFrame: (Int) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        val w = preset.targetWidth
        val h = preset.targetHeight
        val fps = preset.fps
        val attempts = buildList {
            if (!preset.codecName.isNullOrBlank()) {
                add(preset.codecName to true)
                add(preset.codecName to false)
            }
            add(null to true)
            add(null to false)
        }.distinct()

        var lastError = "No compatible hardware/software video encoder succeeded"
        for ((codecName, withColorSpec) in attempts) {
            if (cancelFlag.get()) return false
            outFile.delete()
            val errRef = arrayOfNulls<String>(1)
            val ok = attemptEncodeVideoTrackEgl(
                bakedTimeline = bakedTimeline,
                preset = preset,
                w = w,
                h = h,
                fps = fps,
                codecName = codecName,
                withColorSpec = withColorSpec,
                windowStartNs = windowStartNs,
                totalFrames = totalFrames,
                outFile = outFile,
                cancelFlag = cancelFlag,
                onFrame = onFrame,
                onError = { errRef[0] = it }
            )
            if (ok && outFile.exists() && outFile.length() > 0L) return true
            errRef[0]?.let { lastError = it }
        }
        onError(lastError)
        return false
    }

    private fun attemptEncodeVideoTrackEgl(
        bakedTimeline: BakedTimeline,
        preset: ExportPresetConfig,
        w: Int,
        h: Int,
        fps: Int,
        codecName: String?,
        withColorSpec: Boolean,
        windowStartNs: Long,
        totalFrames: Int,
        outFile: File,
        cancelFlag: AtomicBoolean,
        onFrame: (Int) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        val format = MediaFormat.createVideoFormat(preset.codec.mimeType, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, preset.bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            // BT.709 Limited Range prevents washed-out whiteboard whites on YouTube/iOS
            if (withColorSpec && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            }
        }

        val codec = try {
            if (!codecName.isNullOrBlank()) {
                MediaCodec.createByCodecName(codecName)
            } else {
                MediaCodec.createEncoderByType(preset.codec.mimeType)
            }
        } catch (e: Exception) {
            onError("Codec create failed (${codecName ?: preset.codec.mimeType}): ${e.message}")
            return false
        }

        var inputSurface: Surface? = null
        var eglHelper: EglSurfaceBlitter? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1
        val bufInfo = MediaCodec.BufferInfo()
        val powerMgr = context.getSystemService(Context.POWER_SERVICE) as? PowerManager

        // Single statically pooled ARGB_8888 Bitmap (zero per-frame allocations!)
        val frameBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val bitmapCanvas = Canvas(frameBitmap)
        val viewport = Viewport(w, h)

        return try {
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = codec.createInputSurface()
            eglHelper = EglSurfaceBlitter(inputSurface, w, h)
            codec.start()

            fun drainEncoder(endOfStream: Boolean): Boolean {
                if (endOfStream) codec.signalEndOfInputStream()
                var eosIdleSpins = 0
                while (!cancelFlag.get()) {
                    val idx = codec.dequeueOutputBuffer(bufInfo, if (endOfStream) 10_000L else 0L)
                    when {
                        idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) return true
                            eosIdleSpins++
                            if (eosIdleSpins >= 500) return false
                        }
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            eosIdleSpins = 0
                            if (!muxerStarted) {
                                trackIndex = muxer.addTrack(codec.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                        }
                        idx >= 0 -> {
                            eosIdleSpins = 0
                            val encoded = codec.getOutputBuffer(idx)!!
                            if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                bufInfo.size = 0
                            }
                            if (bufInfo.size > 0 && muxerStarted) {
                                encoded.position(bufInfo.offset)
                                encoded.limit(bufInfo.offset + bufInfo.size)
                                muxer.writeSampleData(trackIndex, encoded, bufInfo)
                            }
                            codec.releaseOutputBuffer(idx, false)
                            if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return true
                        }
                    }
                }
                return false
            }

            for (frameIdx in 0 until totalFrames) {
                if (cancelFlag.get()) break

                val ptsNs = (frameIdx.toLong() * 1_000_000_000L) / fps.toLong()
                val renderTimeNs = windowStartNs + ptsNs
                renderer.render(bitmapCanvas, bakedTimeline, renderTimeNs, viewport, selectedOpId = null)

                eglHelper.drawBitmapAndSwap(frameBitmap, ptsNs)
                if (!drainEncoder(endOfStream = false)) break

                if (frameIdx % 4 == 0 || frameIdx == totalFrames - 1) {
                    onFrame(frameIdx + 1)
                }

                // Thermal throttling courtesy yield while preserving bit-exact PTS
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerMgr != null) {
                    if (powerMgr.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
                        Thread.sleep(10L)
                    }
                }
            }

            val eosOk = !cancelFlag.get() && drainEncoder(endOfStream = true)
            if (!eosOk && !cancelFlag.get()) {
                onError("EOS drain incomplete (${w}x${h}, frames=$totalFrames, muxerStarted=$muxerStarted)")
            }
            eosOk && muxerStarted && !cancelFlag.get()
        } catch (e: Exception) {
            onError("${e.javaClass.simpleName} during ${w}x${h} encode: ${e.message}")
            false
        } finally {
            frameBitmap.recycle()
            eglHelper?.release()
            inputSurface?.release()
            try { codec.stop() } catch (_: Exception) {}
            try { codec.release() } catch (_: Exception) {}
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
    }

    private fun muxVideoAndAudio(videoFile: File, audioFile: File, outFile: File) {
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val vExt = MediaExtractor()
        val aExt = MediaExtractor()
        try {
            vExt.setDataSource(videoFile.absolutePath)
            aExt.setDataSource(audioFile.absolutePath)
            vExt.selectTrack(0)
            aExt.selectTrack(0)

            val vTrack = muxer.addTrack(vExt.getTrackFormat(0))
            val aTrack = muxer.addTrack(aExt.getTrackFormat(0))
            muxer.start()

            val buffer = ByteBuffer.allocateDirect(512 * 1024)
            val info = MediaCodec.BufferInfo()

            while (true) {
                val sampleSize = vExt.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = vExt.sampleTime
                info.flags = if ((vExt.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(vTrack, buffer, info)
                vExt.advance()
            }

            while (true) {
                val sampleSize = aExt.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = aExt.sampleTime
                info.flags = if ((aExt.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(aTrack, buffer, info)
                aExt.advance()
            }
        } finally {
            try { vExt.release() } catch (_: Exception) {}
            try { aExt.release() } catch (_: Exception) {}
            try { muxer.stop() } catch (_: Exception) {}
            try { muxer.release() } catch (_: Exception) {}
        }
    }

    private fun publishToMediaStore(sourceFile: File, displayName: String): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/ScribeForge")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val doneValues = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                resolver.update(uri, doneValues, null, null)
            }
            uri
        } catch (_: Exception) {
            resolver.delete(uri, null, null)
            null
        }
    }
}

/**
 * Dedicated EGL 1.4 + OpenGL ES 2.0 quad blitter with EGL_RECORDABLE_ANDROID
 * and EGLExt.eglPresentationTimeANDROID for deterministic CFR frame timestamps.
 */
private class EglSurfaceBlitter(
    surface: Surface,
    private val width: Int,
    private val height: Int
) {
    private val eglDisplay: EGLDisplay
    private val eglContext: EGLContext
    private val eglSurface: EGLSurface
    private val programId: Int
    private val textureId: Int
    private val posHandle: Int
    private val texHandle: Int
    private val samplerHandle: Int
    private var textureInitialized = false

    private val quadVertices: FloatBuffer = ByteBuffer.allocateDirect(16 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            // X, Y, U, V
            put(floatArrayOf(
                -1f, -1f, 0f, 1f,
                 1f, -1f, 1f, 1f,
                -1f,  1f, 0f, 0f,
                 1f,  1f, 1f, 0f
            ))
            position(0)
        }

    init {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

        val attribWithAlpha = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            0x3142, 1, // EGL_RECORDABLE_ANDROID
            EGL14.EGL_NONE
        )
        val attribNoAlpha = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 0,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            0x3142, 1, // EGL_RECORDABLE_ANDROID
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, attribWithAlpha, 0, configs, 0, 1, numConfigs, 0)
        if (configs[0] == null || numConfigs[0] <= 0) {
            EGL14.eglChooseConfig(eglDisplay, attribNoAlpha, 0, configs, 0, 1, numConfigs, 0)
        }
        val config = configs[0] ?: error("No EGLConfig with EGL_RECORDABLE_ANDROID found")

        eglContext = EGL14.eglCreateContext(
            eglDisplay, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
        )
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, """
            attribute vec2 aPos;
            attribute vec2 aTex;
            varying vec2 vTex;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                vTex = aTex;
            }
        """.trimIndent())
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, """
            precision mediump float;
            varying vec2 vTex;
            uniform sampler2D uTex;
            void main() {
                gl_FragColor = texture2D(uTex, vTex);
            }
        """.trimIndent())

        programId = GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vs)
            GLES20.glAttachShader(prog, fs)
            GLES20.glLinkProgram(prog)
        }
        posHandle = GLES20.glGetAttribLocation(programId, "aPos")
        texHandle = GLES20.glGetAttribLocation(programId, "aTex")
        samplerHandle = GLES20.glGetUniformLocation(programId, "uTex")

        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        textureId = texIds[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    fun drawBitmapAndSwap(bitmap: Bitmap, ptsNs: Long) {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        if (!textureInitialized) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            textureInitialized = true
        } else {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
        }

        GLES20.glUseProgram(programId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glUniform1i(samplerHandle, 0)

        quadVertices.position(0)
        GLES20.glEnableVertexAttribArray(posHandle)
        GLES20.glVertexAttribPointer(posHandle, 2, GLES20.GL_FLOAT, false, 16, quadVertices)

        quadVertices.position(2)
        GLES20.glEnableVertexAttribArray(texHandle)
        GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 16, quadVertices)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsNs)
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    fun release() {
        try {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
            GLES20.glDeleteProgram(programId)
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
            EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        } catch (_: Exception) {}
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        return shader
    }
}
