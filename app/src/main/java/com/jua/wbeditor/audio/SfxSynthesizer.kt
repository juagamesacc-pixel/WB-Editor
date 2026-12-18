package com.jua.wbeditor.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.LruCache
import com.jua.wbeditor.dsl.CompiledTimeline
import com.jua.wbeditor.dsl.SfxKind
import com.jua.wbeditor.dsl.VoiceKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Deterministic 48 kHz stereo PCM procedural SFX synthesizer & background music decoder.
 * Zero external sound assets required — bit-identical across preview and MP4 export.
 */
object SfxSynthesizer {

    const val SAMPLE_RATE = 48_000

    private val cache = ConcurrentHashMap<SfxKind, ShortArray>()

    fun getPcm(kind: SfxKind, durationNs: Long = 0L): ShortArray {
        if (kind == SfxKind.NONE || kind == SfxKind.AUTO) return ShortArray(0)
        val clampedMs = (durationNs / 1_000_000L).coerceIn(0L, 4_000L)
        if (clampedMs > 0L && (kind == SfxKind.SCRIBBLE || kind == SfxKind.TICK || kind == SfxKind.ERASE)) {
            val bucketMs = ((clampedMs + 49L) / 50L) * 50L
            return when (kind) {
                SfxKind.SCRIBBLE -> synthScribble(durationSec = (bucketMs / 1000f).coerceIn(0.22f, 3.0f))
                SfxKind.TICK -> synthTickSequence(durationSec = (bucketMs / 1000f).coerceIn(0.08f, 3.0f))
                SfxKind.ERASE -> synthErase(durationSec = (bucketMs / 1000f).coerceIn(0.28f, 2.5f))
                else -> getPcm(kind, 0L)
            }
        }
        return cache.getOrPut(kind) { synthesize(kind) }
    }

    private fun synthesize(kind: SfxKind): ShortArray = when (kind) {
        SfxKind.WHOOSH -> synthWhoosh(durationSec = 0.36f)
        SfxKind.POP -> synthPop(durationSec = 0.13f)
        SfxKind.CHIME -> synthChime(durationSec = 0.48f)
        SfxKind.TICK -> synthTick(durationSec = 0.06f)
        SfxKind.SCRIBBLE -> synthScribble(durationSec = 0.42f)
        SfxKind.SWIPE -> synthSwipe(durationSec = 0.30f)
        SfxKind.ERASE -> synthErase(durationSec = 0.38f)
        SfxKind.PAPER_SLIDE -> synthPaperSlide(durationSec = 0.28f)
        SfxKind.INK_SWIPE -> synthInkSwipe(durationSec = 0.32f)
        SfxKind.SOFT_POP -> synthSoftPop(durationSec = 0.11f)
        SfxKind.SUCCESS -> synthSuccess(durationSec = 0.52f)
        SfxKind.ALERT -> synthAlert(durationSec = 0.32f)
        SfxKind.FLIP -> synthFlip(durationSec = 0.16f)
        SfxKind.THUD -> synthThud(durationSec = 0.22f)
        SfxKind.SPARKLE -> synthSparkle(durationSec = 0.58f)
        SfxKind.AUTO, SfxKind.NONE, SfxKind.CUSTOM -> ShortArray(0)
    }

    private fun synthSuccess(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toFloat() / frames
            val sec = i.toFloat() / SAMPLE_RATE
            val n1 = sin(2f * PI.toFloat() * 523.25f * sec) * exp(-sec * 7f)
            val n2 = if (sec > 0.11f) sin(2f * PI.toFloat() * 659.25f * (sec - 0.11f)) * exp(-(sec - 0.11f) * 6f) else 0f
            val n3 = if (sec > 0.22f) sin(2f * PI.toFloat() * 783.99f * (sec - 0.22f)) * exp(-(sec - 0.22f) * 5f) else 0f
            val s = ((n1 + n2 + n3) * 0.24f * (1f - t * 0.15f)).coerceIn(-0.95f, 0.95f)
            val pcm = (s * 32767f).roundToInt().toShort()
            out[i * 2] = pcm
            out[i * 2 + 1] = pcm
        }
        return out
    }

    private fun synthAlert(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val sec = i.toFloat() / SAMPLE_RATE
            val b1 = if (sec < 0.11f) sin(2f * PI.toFloat() * 440f * sec) * exp(-sec * 18f) else 0f
            val b2 = if (sec >= 0.14f) sin(2f * PI.toFloat() * 392f * (sec - 0.14f)) * exp(-(sec - 0.14f) * 16f) else 0f
            val s = ((b1 + b2) * 0.36f).coerceIn(-0.95f, 0.95f)
            val pcm = (s * 32767f).roundToInt().toShort()
            out[i * 2] = pcm
            out[i * 2 + 1] = pcm
        }
        return out
    }

    private fun synthFlip(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(frames * 2)
        val rng = Random(707)
        var lp = 0f
        for (i in 0 until frames) {
            val t = i.toFloat() / frames
            val env = sin(PI.toFloat() * t) * exp(-t * 5f)
            val noise = rng.nextFloat() * 2f - 1f
            lp = lp * 0.65f + noise * 0.35f
            val snap = sin(2f * PI.toFloat() * (600f + 400f * t) * (i.toFloat() / SAMPLE_RATE)) * exp(-t * 22f) * 0.22f
            val s = ((lp * 0.34f + snap) * env).coerceIn(-0.95f, 0.95f)
            val pcm = (s * 32767f).roundToInt().toShort()
            out[i * 2] = pcm
            out[i * 2 + 1] = pcm
        }
        return out
    }

    private fun synthThud(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toFloat() / frames
            val sec = i.toFloat() / SAMPLE_RATE
            val freq = 135f * exp(-t * 4.5f) + 42f
            val env = exp(-t * 14f)
            val s = (tanh(sin(2f * PI.toFloat() * freq * sec) * 1.4f) * env * 0.55f).coerceIn(-0.95f, 0.95f)
            val pcm = (s * 32767f).roundToInt().toShort()
            out[i * 2] = pcm
            out[i * 2 + 1] = pcm
        }
        return out
    }

    private fun synthSparkle(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(frames * 2)
        val notes = floatArrayOf(880f, 1174.66f, 1396.91f, 1760f)
        for (i in 0 until frames) {
            val sec = i.toFloat() / SAMPLE_RATE
            var acc = 0f
            for (n in notes.indices) {
                val onset = n * 0.065f
                if (sec >= onset) {
                    val dt = sec - onset
                    acc += sin(2f * PI.toFloat() * notes[n] * dt) * exp(-dt * 9.5f)
                }
            }
            val s = (acc * 0.18f).coerceIn(-0.95f, 0.95f)
            val pcm = (s * 32767f).roundToInt().toShort()
            out[i * 2] = pcm
            out[i * 2 + 1] = pcm
        }
        return out
    }

    private fun synthPaperSlide(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(frames * 2)
        val rng = Random(404)
        var lp = 0f
        for (i in 0 until frames) {
            val t = i.toFloat() / frames
            val env = sin(PI.toFloat() * t) * exp(-t * 2.2f)
            val noise = rng.nextFloat() * 2f - 1f
            lp = lp * 0.86f + noise * 0.14f
            val s = (lp * env * 0.42f).coerceIn(-0.95f, 0.95f)
            val pcm = (s * 32767f).roundToInt().toShort()
            out[i * 2] = pcm
            out[i * 2 + 1] = pcm
        }
        return out
    }

    private fun synthInkSwipe(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(frames * 2)
        val rng = Random(505)
        var lp = 0f
        for (i in 0 until frames) {
            val t = i.toFloat() / frames
            val env = sin(PI.toFloat() * t) * (1f - t * 0.35f)
            val noise = rng.nextFloat() * 2f - 1f
            lp = lp * 0.78f + noise * 0.22f
            val tone = sin(2f * PI.toFloat() * (240f + 180f * t) * (i.toFloat() / SAMPLE_RATE)) * 0.08f
            val s = ((lp * 0.32f + tone) * env).coerceIn(-0.95f, 0.95f)
            val pcm = (s * 32767f).roundToInt().toShort()
            out[i * 2] = pcm
            out[i * 2 + 1] = pcm
        }
        return out
    }

    private fun synthSoftPop(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toFloat() / frames
            val env = exp(-t * 16f) * sin((t * PI).toFloat().coerceAtMost(PI.toFloat()))
            val freq = 320f - 140f * t
            val s = (sin(2f * PI.toFloat() * freq * (i.toFloat() / SAMPLE_RATE)) * env * 0.48f).coerceIn(-0.95f, 0.95f)
            val pcm = (s * 32767f).roundToInt().toShort()
            out[i * 2] = pcm
            out[i * 2 + 1] = pcm
        }
        return out
    }

    private fun synthWhoosh(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(frames * 2)
        val rng = Random(101)
        var lpL = 0f
        var lpR = 0f
        var bpL = 0f
        var bpR = 0f

        for (i in 0 until frames) {
            val t = i.toFloat() / frames
            val env = sin(PI * t).toFloat() * exp(-1.4f * (t - 0.35f).coerceAtLeast(0f))
            val cutoff = (0.05f + 0.30f * sin(PI * t).toFloat()).coerceIn(0.03f, 0.44f)

            val nL = rng.nextFloat() * 2f - 1f
            val nR = rng.nextFloat() * 2f - 1f
            lpL += cutoff * (nL - lpL)
            lpR += cutoff * (nR - lpR)
            bpL += (cutoff * 0.48f) * (lpL - bpL)
            bpR += (cutoff * 0.48f) * (lpR - bpR)

            val tone = sin(2.0 * PI * (135.0 + 195.0 * t) * (i.toDouble() / SAMPLE_RATE)).toFloat() * 0.28f
            val l = (bpL * 1.15f + tone) * env * 22_000f
            val r = (bpR * 1.15f + tone) * env * 22_000f
            out[i * 2] = l.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            out[i * 2 + 1] = r.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    private fun synthPop(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(frames * 2)
        var phase = 0.0
        for (i in 0 until frames) {
            val t = i.toFloat() / frames
            val freq = 680.0 * exp(-3.4 * t) + 190.0
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val env = (t / 0.06f).coerceIn(0f, 1f) * exp(-5.8f * t)
            val s = (sin(phase).toFloat() * env * 23_000f).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            out[i * 2] = s
            out[i * 2 + 1] = s
        }
        return out
    }

    private fun synthChime(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(frames * 2)
        val f1 = 587.33 // D5
        val f2 = 880.00 // A5
        val f3 = 1174.66 // D6
        for (i in 0 until frames) {
            val sec = i.toDouble() / SAMPLE_RATE
            val t = i.toFloat() / frames
            val attack = (t / 0.025f).coerceIn(0f, 1f)
            val decay = exp(-4.6f * t)
            val w1 = sin(2.0 * PI * f1 * sec).toFloat() * 0.52f
            val w2 = sin(2.0 * PI * f2 * sec).toFloat() * 0.36f
            val w3 = sin(2.0 * PI * f3 * sec).toFloat() * 0.20f
            val panL = (w1 + w2 * 0.92f + w3 * 1.05f) * attack * decay * 19_500f
            val panR = (w1 + w2 * 1.05f + w3 * 0.92f) * attack * decay * 19_500f
            out[i * 2] = panL.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            out[i * 2 + 1] = panR.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    private fun synthTick(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt().coerceAtLeast(1)
        val out = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val sec = i.toDouble() / SAMPLE_RATE
            val t = i.toFloat() / frames
            val env = (t / 0.04f).coerceIn(0f, 1f) * exp(-11f * t)
            val click = (sin(2.0 * PI * 1450.0 * sec) + 0.55 * sin(2.0 * PI * 2900.0 * sec)).toFloat()
            val s = (click * env * 18_500f).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            out[i * 2] = s
            out[i * 2 + 1] = s
        }
        return out
    }

    private fun synthTickSequence(durationSec: Float): ShortArray {
        val totalFrames = (SAMPLE_RATE * durationSec).toInt().coerceAtLeast(1)
        val out = ShortArray(totalFrames * 2)
        val singleTick = synthTick(0.055f)
        val tickFrames = singleTick.size / 2
        val intervalFrames = (SAMPLE_RATE * 0.11f).toInt().coerceAtLeast(tickFrames)
        var pos = 0
        var tickIndex = 0
        while (pos < totalFrames) {
            val decay = (1f - 0.15f * (tickIndex % 3)).coerceAtLeast(0.65f)
            val copyCount = min(tickFrames, totalFrames - pos)
            for (j in 0 until copyCount) {
                val idx = (pos + j) * 2
                out[idx] = (singleTick[j * 2] * decay).roundToInt().toShort()
                out[idx + 1] = (singleTick[j * 2 + 1] * decay).roundToInt().toShort()
            }
            pos += intervalFrames
            tickIndex++
        }
        return out
    }

    private fun synthScribble(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt().coerceAtLeast(1)
        val out = ShortArray(frames * 2)
        val rng = Random(207)
        var bpL = 0f
        var bpR = 0f
        var lpL = 0f
        var lpR = 0f
        val strokesPerSec = 5.2
        for (i in 0 until frames) {
            val sec = i.toDouble() / SAMPLE_RATE
            val t = i.toFloat() / frames
            // Expressive marker-on-board rhythmic strokes + subtle felt resonance
            val strokeWave = kotlin.math.abs(sin(sec * strokesPerSec * PI)).toFloat()
            val strokeMod = 0.35f + 0.65f * strokeWave * strokeWave
            val attack = (sec.toFloat() / 0.035f).coerceIn(0f, 1f)
            val release = ((durationSec - sec.toFloat()) / 0.06f).coerceIn(0f, 1f)
            val env = attack * release * strokeMod

            val nL = rng.nextFloat() * 2f - 1f
            val nR = rng.nextFloat() * 2f - 1f
            // Warm band-passed marker friction (~450Hz - 2.4kHz) + light nib resonance
            lpL += 0.24f * (nL - lpL)
            lpR += 0.24f * (nR - lpR)
            bpL += 0.09f * (lpL - bpL)
            bpR += 0.09f * (lpR - bpR)
            val texL = lpL - bpL * 0.55f
            val texR = lpR - bpR * 0.55f
            val nibTone = sin(2.0 * PI * (460.0 + 180.0 * strokeWave) * sec).toFloat() * 0.14f

            val l = ((texL * 1.65f + nibTone) * env * 21_500f).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            val r = ((texR * 1.65f + nibTone) * env * 21_500f).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            out[i * 2] = l
            out[i * 2 + 1] = r
        }
        return out
    }

    private fun synthSwipe(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(frames * 2)
        val rng = Random(309)
        var bp = 0f
        var phase = 0.0
        for (i in 0 until frames) {
            val t = i.toFloat() / frames
            val env = sin(PI * t).toFloat()
            val freq = 340.0 + 520.0 * t
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val n = rng.nextFloat() * 2f - 1f
            bp += 0.18f * (n - bp)
            val s = ((bp * 0.85f + sin(phase).toFloat() * 0.30f) * env * 19_500f)
                .roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            out[i * 2] = s
            out[i * 2 + 1] = s
        }
        return out
    }

    private fun synthErase(durationSec: Float): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt().coerceAtLeast(1)
        val out = ShortArray(frames * 2)
        val rng = Random(419)
        var lpL = 0f
        var lpR = 0f
        for (i in 0 until frames) {
            val sec = i.toDouble() / SAMPLE_RATE
            val rub = 0.42f + 0.58f * kotlin.math.abs(sin(sec * 3.8 * PI)).toFloat()
            val attack = (sec.toFloat() / 0.04f).coerceIn(0f, 1f)
            val release = ((durationSec - sec.toFloat()) / 0.06f).coerceIn(0f, 1f)
            val env = attack * release * rub
            lpL += 0.15f * ((rng.nextFloat() * 2f - 1f) - lpL)
            lpR += 0.15f * ((rng.nextFloat() * 2f - 1f) - lpR)
            val l = (lpL * env * 21_000f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            val r = (lpR * env * 21_000f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            out[i * 2] = l
            out[i * 2 + 1] = r
        }
        return out
    }
}

object MusicDecoder {

    private data class CachedPcm(val lastModified: Long, val pcm: ShortArray)

    // Bounded ~48 MiB decoded PCM cache (size tracked in KiB)
    private val fileCache = object : LruCache<String, CachedPcm>(48 * 1024) {
        override fun sizeOf(key: String, value: CachedPcm): Int =
            ((value.pcm.size * 2L) / 1024L).toInt().coerceAtLeast(1)
    }

    fun clearCache() {
        fileCache.evictAll()
    }

    /**
     * Decodes a project music asset (WAV/MP3/M4A/AAC/OGG) into 48 kHz Stereo PCM.
     */
    fun decodeTo48kStereoPcm(file: File, maxSeconds: Int = 120): ShortArray {
        if (!file.exists() || !file.isFile || file.length() <= 44L) return ShortArray(0)
        val mod = file.lastModified()
        fileCache.get(file.absolutePath)?.let { cached ->
            if (cached.lastModified == mod) return cached.pcm
        }

        val pcm = if (file.extension.equals("wav", ignoreCase = true)) {
            WavReader.readAs48kStereoPcm(file)
        } else {
            decodeCompressedAudio(file, maxSeconds)
        }
        if (pcm.isNotEmpty() && pcm.size <= 20 * 1024 * 1024) {
            fileCache.put(file.absolutePath, CachedPcm(mod, pcm))
        }
        return pcm
    }

    private fun decodeCompressedAudio(file: File, maxSeconds: Int): ShortArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(file.absolutePath)
            var audioTrackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    format = f
                    break
                }
            }
            if (audioTrackIdx < 0 || format == null) return ShortArray(0)
            extractor.selectTrack(audioTrackIdx)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return ShortArray(0)
            var srcRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44_100
            var srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val maxSrcSamples = maxSeconds.toLong() * srcRate * srcChannels
            val rawSamples = ArrayList<Short>(minOf(maxSrcSamples.toInt(), 48_000 * 10 * 2))
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var idleLoops = 0

            while (!outputDone && rawSamples.size < maxSrcSamples && idleLoops < 600) {
                var madeProgress = false
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        madeProgress = true
                        val buf = codec.getInputBuffer(inIdx)!!
                        val readSize = extractor.readSampleData(buf, 0)
                        if (readSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, readSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 5000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        madeProgress = true
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8000, 96000)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                        }
                    }
                    outIdx >= 0 -> {
                        madeProgress = true
                        val outBuf = codec.getOutputBuffer(outIdx)!!
                        if (info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val sb = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            while (sb.hasRemaining() && rawSamples.size < maxSrcSamples) {
                                rawSamples.add(sb.get())
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
                if (madeProgress) idleLoops = 0 else idleLoops++
            }

            if (rawSamples.isEmpty()) return ShortArray(0)
            val srcFrames = rawSamples.size / srcChannels.coerceAtLeast(1)
            if (srcFrames <= 0) return ShortArray(0)

            val targetRate = SfxSynthesizer.SAMPLE_RATE
            val dstFrames = ((srcFrames.toLong() * targetRate) / srcRate.toLong()).toInt().coerceAtLeast(1)
            val out = ShortArray(dstFrames * 2)
            val ratio = srcRate.toDouble() / targetRate.toDouble()

            for (i in 0 until dstFrames) {
                val srcPos = i * ratio
                val f0 = srcPos.toInt().coerceIn(0, srcFrames - 1)
                val f1 = (f0 + 1).coerceAtMost(srcFrames - 1)
                val frac = (srcPos - f0).toFloat()
                val l0 = rawSamples[f0 * srcChannels].toFloat()
                val l1 = rawSamples[f1 * srcChannels].toFloat()
                val r0 = if (srcChannels >= 2) rawSamples[f0 * srcChannels + 1].toFloat() else l0
                val r1 = if (srcChannels >= 2) rawSamples[f1 * srcChannels + 1].toFloat() else l1
                out[i * 2] = (l0 + (l1 - l0) * frac).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                out[i * 2 + 1] = (r0 + (r1 - r0) * frac).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            out
        } catch (_: Exception) {
            ShortArray(0)
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }
}

object AudioMixBuilder {

    fun buildClips(
        context: Context,
        projectId: String,
        timeline: CompiledTimeline,
        includeAudio: Boolean,
        sceneWindowStartNs: Long = 0L,
        sceneWindowEndNs: Long = timeline.totalDurationNs,
        voiceCache: TtsVoiceCache? = null
    ): List<SceneAudioClip> {
        if (!includeAudio) return emptyList()
        val clips = mutableListOf<SceneAudioClip>()
        val voiceWindows = mutableListOf<LongRange>()
        val assetsDir = File(context.filesDir, "projects/$projectId/assets")

        // 0. Scene voiceover / narration clips (TTS or custom voiceFile)
        if (voiceCache != null) {
            for (scene in timeline.scenes) {
                val text = scene.voiceText?.takeIf { it.isNotBlank() }
                val vf = scene.voiceFile?.takeIf { it.isNotBlank() }
                if (text == null && vf == null) continue
                if (scene.endNs <= sceneWindowStartNs || scene.startNs >= sceneWindowEndNs) continue
                val cachedWav = voiceCache.wavFileFor(VoiceKey(scene.id, text ?: "", voiceFile = vf))
                val resolvedVoice = if (cachedWav.exists() && cachedWav.length() > 44L) {
                    cachedWav
                } else if (vf != null) {
                    resolveAudioAsset(context, assetsDir, vf, preferSfx = false)
                } else null
                if (resolvedVoice == null || !resolvedVoice.exists()) continue
                val pcm = decodeAudioFileTo48kStereoPcm(resolvedVoice)
                if (pcm.isEmpty()) continue
                val relStartNs = (scene.startNs - sceneWindowStartNs).coerceAtLeast(0L)
                val startSample = (relStartNs * SfxSynthesizer.SAMPLE_RATE.toLong()) / 1_000_000_000L
                val frameCount = (pcm.size / 2).toLong()
                clips.add(SceneAudioClip(startSample48k = startSample, pcm48kStereo = pcm, gain = scene.voiceVolume))
                voiceWindows.add(startSample until (startSample + frameCount))
            }
        }

        // 1. Procedural & Custom SFX events (from Library/SFX, project assets, or Downloads)
        for (ev in timeline.sfxEvents) {
            if (ev.timeNs < sceneWindowStartNs || ev.timeNs >= sceneWindowEndNs) continue
            val pcm = if (ev.kind == SfxKind.CUSTOM && !ev.customPath.isNullOrBlank()) {
                val sfxFile = resolveAudioAsset(context, assetsDir, ev.customPath, preferSfx = true)
                if (sfxFile != null) getCachedDecodedAudio(sfxFile) else ShortArray(0)
            } else {
                SfxSynthesizer.getPcm(ev.kind, ev.durationNs)
            }
            if (pcm.isEmpty()) continue
            val relStartNs = (ev.timeNs - sceneWindowStartNs).coerceAtLeast(0L)
            val startSample = (relStartNs * SfxSynthesizer.SAMPLE_RATE.toLong()) / 1_000_000_000L
            clips.add(SceneAudioClip(startSample48k = startSample, pcm48kStereo = pcm, gain = ev.gain))
        }

        // 2. Optional background music per scene (music:"filename.mp3" or "downloads/track.mp3") with smooth auto-ducking under voiceover
        val duckAttackSamples = (SfxSynthesizer.SAMPLE_RATE * 0.20f).toLong()
        val duckReleaseSamples = (SfxSynthesizer.SAMPLE_RATE * 0.30f).toLong()
        val duckMinGain = 0.32f

        for (scene in timeline.scenes) {
            val musicRel = scene.musicPath?.takeIf { it.isNotBlank() } ?: continue
            val overlapStart = maxOf(scene.startNs, sceneWindowStartNs)
            val overlapEnd = minOf(scene.endNs, sceneWindowEndNs)
            if (overlapEnd <= overlapStart) continue

            val musicFile = resolveAudioAsset(context, assetsDir, musicRel, preferSfx = false) ?: continue
            val musicPcm = getCachedDecodedAudio(musicFile)
            if (musicPcm.isEmpty()) continue

            val durNs = overlapEnd - overlapStart
            val targetFrames = ((durNs * SfxSynthesizer.SAMPLE_RATE.toLong()) / 1_000_000_000L).toInt().coerceAtLeast(1)
            val musicFrames = musicPcm.size / 2
            val trimmed = ShortArray(targetFrames * 2)
            val fadeFrames = (SfxSynthesizer.SAMPLE_RATE * 0.25f).toInt().coerceAtMost(targetFrames / 3)
            val startSample = ((overlapStart - sceneWindowStartNs) * SfxSynthesizer.SAMPLE_RATE.toLong()) / 1_000_000_000L

            for (i in 0 until targetFrames) {
                val srcIdx = (i % musicFrames) * 2
                val fadeIn = if (fadeFrames > 0 && i < fadeFrames) i.toFloat() / fadeFrames else 1f
                val fadeOut = if (fadeFrames > 0 && i > targetFrames - fadeFrames) {
                    (targetFrames - i).coerceAtLeast(0).toFloat() / fadeFrames
                } else 1f
                val duckEnv = if (voiceWindows.isEmpty()) {
                    1f
                } else {
                    computeVoiceDuckEnvelope(startSample + i, voiceWindows, duckAttackSamples, duckReleaseSamples, duckMinGain)
                }
                val env = fadeIn * fadeOut * duckEnv
                trimmed[i * 2] = (musicPcm[srcIdx] * env).roundToInt().toShort()
                trimmed[i * 2 + 1] = (musicPcm[srcIdx + 1] * env).roundToInt().toShort()
            }

            clips.add(SceneAudioClip(startSample48k = startSample, pcm48kStereo = trimmed, gain = scene.musicVolume))
        }

        return clips
    }

    private fun computeVoiceDuckEnvelope(
        sample: Long,
        voiceWindows: List<LongRange>,
        attackSamples: Long,
        releaseSamples: Long,
        minGain: Float
    ): Float {
        var gain = 1f
        for (win in voiceWindows) {
            val duck = when {
                sample in win -> minGain
                sample in (win.first - attackSamples) until win.first -> {
                    val t = (sample - (win.first - attackSamples)).toFloat() / attackSamples.coerceAtLeast(1L)
                    1f - (1f - minGain) * t.coerceIn(0f, 1f)
                }
                sample in (win.last + 1)..(win.last + releaseSamples) -> {
                    val t = (sample - win.last).toFloat() / releaseSamples.coerceAtLeast(1L)
                    minGain + (1f - minGain) * t.coerceIn(0f, 1f)
                }
                else -> 1f
            }
            if (duck < gain) gain = duck
        }
        return gain
    }

    private val decodedAudioCache = LruCache<String, ShortArray>(16)

    private fun decodeAudioFileTo48kStereoPcm(file: File): ShortArray {
        if (file.extension.equals("wav", ignoreCase = true)) {
            val wav = WavReader.readAs48kStereoPcm(file)
            if (wav.isNotEmpty()) return wav
        }
        return MusicDecoder.decodeTo48kStereoPcm(file)
    }

    private fun getCachedDecodedAudio(file: File): ShortArray {
        val key = "${file.absolutePath}|${file.lastModified()}|${file.length()}"
        decodedAudioCache.get(key)?.let { return it }
        val pcm = decodeAudioFileTo48kStereoPcm(file)
        if (pcm.isNotEmpty() && pcm.size <= 48_000 * 2 * 180) {
            decodedAudioCache.put(key, pcm)
        }
        return pcm
    }

    private fun resolveAudioAsset(
        context: Context,
        assetsDir: File,
        requestedPath: String,
        preferSfx: Boolean
    ): File? {
        val cleanReq = requestedPath
            .removePrefix("library:")
            .removePrefix("sfx:")
            .removePrefix("audio:")
            .trim()
        val leafName = cleanReq.substringAfterLast('/').substringAfterLast('\\')

        // 1. Project assets
        resolveContainedAsset(assetsDir, cleanReq)?.let { return it }

        // 2. Shared Library (SFX & Audio)
        val sharedSfx = File(context.filesDir, "projects/shared/sfx")
        val sharedAudio = File(context.filesDir, "projects/shared/audio")
        val libSfx = File(context.filesDir, "library/SFX")
        val libAudio = File(context.filesDir, "library/Audio")
        val searchDirs = if (preferSfx) {
            listOf(sharedSfx, libSfx, sharedAudio, libAudio)
        } else {
            listOf(sharedAudio, libAudio, sharedSfx, libSfx)
        }
        for (dir in searchDirs) {
            if (!dir.exists()) continue
            resolveContainedAsset(dir, leafName)?.let { return it }
        }

        // 3. Downloads directory (direct path, downloads/<name>, content://, or filename in Downloads)
        return DownloadsAudioScanner.resolveDownloadAudioFile(context, requestedPath)
    }

    private fun resolveContainedAsset(assetsDir: File, requestedPath: String): File? {
        val base = assetsDir.canonicalFile
        val basePrefix = base.path + File.separator
        val leafName = requestedPath.substringAfterLast('/').substringAfterLast('\\')
        val candidates = listOf(File(base, leafName), File(base, requestedPath))
        for (c in candidates) {
            val canon = try { c.canonicalFile } catch (_: Exception) { continue }
            if (canon.path.startsWith(basePrefix) && canon.exists() && canon.isFile) {
                return canon
            }
        }
        return null
    }

    fun mixChunk(
        dest: ShortArray,
        frames: Int,
        startSample: Long,
        clips: List<SceneAudioClip>
    ) {
        dest.fill(0)
        if (clips.isEmpty()) return
        for (i in 0 until frames) {
            val s = startSample + i
            var sumL = 0f
            var sumR = 0f
            for (clip in clips) {
                val relFrame = s - clip.startSample48k
                val totalClipFrames = clip.pcm48kStereo.size / 2
                if (relFrame in 0 until totalClipFrames) {
                    val idx = relFrame.toInt() * 2
                    sumL += clip.pcm48kStereo[idx] * clip.gain
                    sumR += clip.pcm48kStereo[idx + 1] * clip.gain
                }
            }
            // Soft saturation limiter prevents harsh clipping when multiple SFX + music overlap
            val outL = if (kotlin.math.abs(sumL) > 28_000f) (tanh(sumL / 32_767.0) * 32_000.0).roundToInt() else sumL.roundToInt()
            val outR = if (kotlin.math.abs(sumR) > 28_000f) (tanh(sumR / 32_767.0) * 32_000.0).roundToInt() else sumR.roundToInt()
            dest[i * 2] = outL.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            dest[i * 2 + 1] = outR.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}

/**
 * Low-latency real-time stereo AudioTrack engine for synchronized Studio playback of SFX & music.
 */
class LiveAudioPreviewPlayer {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val audioDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + audioDispatcher)
    @Volatile private var clips: List<SceneAudioClip> = emptyList()
    private val playing = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)
    private val sampleCursor = AtomicLong(0L)
    private val anchorSample = AtomicLong(0L)
    private val resetAnchorRequested = AtomicBoolean(false)
    @Volatile private var totalSamples = 0L
    @Volatile private var speed = 1.0f
    private var playbackJob: Job? = null

    fun setTimelineMix(newClips: List<SceneAudioClip>, totalDurationNs: Long) {
        clips = newClips
        totalSamples = ((totalDurationNs * SfxSynthesizer.SAMPLE_RATE.toLong()) / 1_000_000_000L).coerceAtLeast(1L)
    }

    fun setMuted(isMuted: Boolean) {
        muted.set(isMuted)
    }

    fun setSpeed(playbackSpeed: Float) {
        speed = playbackSpeed.coerceIn(0.25f, 3.0f)
    }

    fun syncPlayhead(timeNs: Long) {
        if (!playing.get()) return
        val targetSample = ((timeNs * SfxSynthesizer.SAMPLE_RATE.toLong()) / 1_000_000_000L)
            .coerceIn(0L, totalSamples.coerceAtLeast(1L))
        // Compare against estimated playback position rather than raw buffered write cursor
        val estimatedSpeakerSample = anchorSample.get()
        val drift = kotlin.math.abs(targetSample - estimatedSpeakerSample)
        if (drift > SfxSynthesizer.SAMPLE_RATE / 3) {
            sampleCursor.set(targetSample)
            anchorSample.set(targetSample)
            resetAnchorRequested.set(true)
        }
    }

    fun seekTo(timeNs: Long) {
        val targetSample = ((timeNs * SfxSynthesizer.SAMPLE_RATE.toLong()) / 1_000_000_000L)
            .coerceIn(0L, totalSamples.coerceAtLeast(1L))
        sampleCursor.set(targetSample)
        anchorSample.set(targetSample)
        resetAnchorRequested.set(true)
    }

    fun setPlaying(isPlaying: Boolean, startAtNs: Long) {
        if (isPlaying) {
            seekTo(startAtNs)
            if (playing.compareAndSet(false, true)) {
                startAudioLoop()
            } else if (playbackJob?.isActive != true) {
                startAudioLoop()
            }
        } else {
            playing.set(false)
        }
    }

    private fun startAudioLoop() {
        val prevJob = playbackJob
        playbackJob = scope.launch {
            prevJob?.cancel()
            prevJob?.join()
            if (!playing.get()) return@launch

            val sr = SfxSynthesizer.SAMPLE_RATE
            val chunkFrames = 1024
            val minBuf = AudioTrack.getMinBufferSize(
                sr,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val bufferBytes = maxOf(minBuf * 2, chunkFrames * 2 * 2 * 4)

            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sr)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (_: Exception) {
                playing.set(false)
                return@launch
            }

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                try { track.release() } catch (_: Exception) {}
                playing.set(false)
                return@launch
            }

            try {
                track.play()
                val mixShorts = ShortArray(chunkFrames * 2)
                val emptyShorts = ShortArray(chunkFrames * 2)
                var playedOriginSample = sampleCursor.get()
                var headBaseFrames = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL

                while (isActive && playing.get()) {
                    if (resetAnchorRequested.compareAndSet(true, false)) {
                        playedOriginSample = sampleCursor.get()
                        headBaseFrames = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                    }

                    val hwFrames = ((track.playbackHeadPosition.toLong() and 0xFFFFFFFFL) - headBaseFrames).coerceAtLeast(0L)
                    anchorSample.set((playedOriginSample + (hwFrames * speed).roundToInt()).coerceIn(0L, totalSamples.coerceAtLeast(1L)))

                    val activeClips = clips
                    if (muted.get() || activeClips.isEmpty()) {
                        track.write(emptyShorts, 0, emptyShorts.size)
                        val advance = (chunkFrames * speed).roundToInt().coerceAtLeast(1).toLong()
                        val cur = sampleCursor.get()
                        sampleCursor.compareAndSet(cur, (cur + advance).coerceAtMost(totalSamples))
                        delay(16L)
                        continue
                    }

                    val cur = sampleCursor.get()
                    val spd = speed
                    if (kotlin.math.abs(spd - 1.0f) < 0.02f) {
                        AudioMixBuilder.mixChunk(mixShorts, chunkFrames, cur, activeClips)
                        sampleCursor.compareAndSet(cur, (cur + chunkFrames).coerceAtMost(totalSamples))
                    } else {
                        val spanFrames = (chunkFrames * spd).roundToInt().coerceAtLeast(2)
                        val temp = ShortArray(spanFrames * 2)
                        AudioMixBuilder.mixChunk(temp, spanFrames, cur, activeClips)
                        val ratio = (spanFrames - 1).toDouble() / (chunkFrames - 1).coerceAtLeast(1).toDouble()
                        for (i in 0 until chunkFrames) {
                            val srcPos = i * ratio
                            val f0 = srcPos.toInt().coerceIn(0, spanFrames - 1)
                            val f1 = (f0 + 1).coerceAtMost(spanFrames - 1)
                            val frac = (srcPos - f0).toFloat()
                            val l = temp[f0 * 2] + (temp[f1 * 2] - temp[f0 * 2]) * frac
                            val r = temp[f0 * 2 + 1] + (temp[f1 * 2 + 1] - temp[f0 * 2 + 1]) * frac
                            mixShorts[i * 2] = l.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                            mixShorts[i * 2 + 1] = r.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        }
                        sampleCursor.compareAndSet(cur, (cur + spanFrames).coerceAtMost(totalSamples))
                    }
                    val written = track.write(mixShorts, 0, mixShorts.size)
                    if (written < 0) break
                }
            } catch (_: Exception) {
            } finally {
                playing.set(false)
                try { track.pause() } catch (_: Exception) {}
                try { track.flush() } catch (_: Exception) {}
                try { track.release() } catch (_: Exception) {}
            }
        }
    }

    fun release() {
        playing.set(false)
        playbackJob?.cancel()
        scope.cancel()
    }
}
