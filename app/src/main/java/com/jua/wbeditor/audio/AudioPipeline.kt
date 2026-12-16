package com.jua.wbeditor.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.jua.wbeditor.dsl.CompiledTimeline
import com.jua.wbeditor.dsl.DeterministicVoiceEstimator
import com.jua.wbeditor.dsl.VoiceDurationProvider
import com.jua.wbeditor.dsl.VoiceKey
import com.jua.wbeditor.dsl.VoiceTimingResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

class TtsVoiceCache(private val cacheRoot: File) : VoiceDurationProvider {
    private val memoryDurationsNs = ConcurrentHashMap<String, Long>()

    fun cacheKey(key: VoiceKey): String {
        val raw = "${key.sceneId}|${key.localeTag}|${key.rate}|${key.voiceFile ?: ""}|${key.text.trim()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    fun wavFileFor(key: VoiceKey): File {
        cacheRoot.mkdirs()
        key.voiceFile?.takeIf { it.isNotBlank() }?.let { vf ->
            val cleanName = vf.substringAfterLast('/').substringAfterLast('\\')
            val assetCand = cacheRoot.parentFile?.let { File(it, "assets/$cleanName") }
            if (assetCand != null && assetCand.exists() && assetCand.isFile) return assetCand
            val localCand = File(cacheRoot, cleanName)
            if (localCand.exists() && localCand.isFile) return localCand
        }
        return File(cacheRoot, "${cacheKey(key)}.wav")
    }

    fun recordExactDuration(key: VoiceKey, durationNs: Long) {
        if (durationNs > 0L) {
            memoryDurationsNs[cacheKey(key)] = durationNs
        }
    }

    override fun durationFor(key: VoiceKey): VoiceTimingResult {
        val exact = memoryDurationsNs[cacheKey(key)]
        if (exact != null && exact > 0L) {
            return VoiceTimingResult(exact, estimated = false)
        }
        val wav = wavFileFor(key)
        if (wav.exists() && wav.length() > 44L) {
            val parsed = WavReader.readDurationNs(wav)
            if (parsed > 0L) {
                memoryDurationsNs[cacheKey(key)] = parsed
                return VoiceTimingResult(parsed, estimated = false)
            }
        }
        return DeterministicVoiceEstimator.durationFor(key)
    }
}

data class WavInfo(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val dataOffset: Int,
    val dataSize: Int
)

object WavReader {
    fun parseHeader(file: File): WavInfo? {
        if (!file.exists() || file.length() < 44L) return null
        return try {
            FileInputStream(file).use { fis ->
                val header = ByteArray(128)
                val read = fis.read(header)
                if (read < 44) return null
                val bb = ByteBuffer.wrap(header, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                if (bb.getInt(0) != 0x46464952) return null // "RIFF"
                if (bb.getInt(8) != 0x45564157) return null // "WAVE"

                var offset = 12
                var sampleRate = 22050
                var channels = 1
                var bitsPerSample = 16
                var dataOffset = 44
                var dataSize = (file.length() - 44L).toInt().coerceAtLeast(0)

                while (offset + 8 <= read) {
                    val chunkId = bb.getInt(offset)
                    val chunkSize = bb.getInt(offset + 4)
                    if (chunkId == 0x20746d66) { // "fmt "
                        channels = bb.getShort(offset + 10).toInt().coerceIn(1, 2)
                        sampleRate = bb.getInt(offset + 12).coerceIn(8000, 96000)
                        bitsPerSample = bb.getShort(offset + 22).toInt().coerceIn(8, 32)
                    } else if (chunkId == 0x61746164) { // "data"
                        dataOffset = offset + 8
                        dataSize = chunkSize.coerceAtLeast(0)
                        break
                    }
                    offset += 8 + chunkSize + (chunkSize and 1)
                }
                WavInfo(sampleRate, channels, bitsPerSample, dataOffset, dataSize)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun readDurationNs(file: File): Long {
        val info = parseHeader(file) ?: return 0L
        val bytesPerSec = info.sampleRate.toLong() * info.channels * (info.bitsPerSample / 8)
        if (bytesPerSec <= 0L) return 0L
        val actualData = minOf(info.dataSize.toLong(), (file.length() - info.dataOffset).coerceAtLeast(0L))
        return (actualData * 1_000_000_000L) / bytesPerSec
    }

    /** Reads full PCM short samples resampled cleanly to 48 kHz Stereo for deterministic mixing. */
    fun readAs48kStereoPcm(file: File): ShortArray {
        val info = parseHeader(file) ?: return ShortArray(0)
        val rawBytes = file.readBytes()
        if (rawBytes.size <= info.dataOffset) return ShortArray(0)
        val dataLen = minOf(info.dataSize, rawBytes.size - info.dataOffset)
        val bb = ByteBuffer.wrap(rawBytes, info.dataOffset, dataLen).order(ByteOrder.LITTLE_ENDIAN)

        val srcFrames = dataLen / (info.channels * (info.bitsPerSample / 8)).coerceAtLeast(1)
        if (srcFrames <= 0) return ShortArray(0)

        val monoOrLeft = FloatArray(srcFrames)
        val right = FloatArray(srcFrames)
        for (i in 0 until srcFrames) {
            val l = if (info.bitsPerSample == 16) bb.short.toFloat() else (bb.get().toInt() shl 8).toFloat()
            val r = if (info.channels == 2) {
                if (info.bitsPerSample == 16) bb.short.toFloat() else (bb.get().toInt() shl 8).toFloat()
            } else l
            monoOrLeft[i] = l
            right[i] = r
        }

        val targetRate = 48_000
        val dstFrames = ((srcFrames.toLong() * targetRate) / info.sampleRate.toLong()).toInt().coerceAtLeast(1)
        val out = ShortArray(dstFrames * 2)
        val ratio = info.sampleRate.toDouble() / targetRate.toDouble()

        for (i in 0 until dstFrames) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, srcFrames - 1)
            val idx1 = (idx0 + 1).coerceAtMost(srcFrames - 1)
            val frac = (srcPos - idx0).toFloat()
            val lSample = monoOrLeft[idx0] + (monoOrLeft[idx1] - monoOrLeft[idx0]) * frac
            val rSample = right[idx0] + (right[idx1] - right[idx0]) * frac
            out[i * 2] = lSample.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            out[i * 2 + 1] = rSample.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }
}

data class SceneAudioClip(
    val startSample48k: Long,
    val pcm48kStereo: ShortArray,
    val gain: Float = 1.0f
)

class AudioPrePassEngine(private val context: Context) {

    /**
     * Synthesizes missing @scene voice:"..." tracks via Android TextToSpeech into project cache,
     * records exact WAV durations in TtsVoiceCache, and returns true if any clip was synthesized.
     */
    suspend fun synthesizeSceneVoices(
        timeline: CompiledTimeline,
        voiceCache: TtsVoiceCache
    ): Boolean = withContext(Dispatchers.Main) {
        val voiceScenes = timeline.scenes.filter { !it.voiceText.isNullOrBlank() }
        if (voiceScenes.isEmpty()) return@withContext false

        val needSynth = voiceScenes.any { scene ->
            val key = VoiceKey(scene.id, scene.voiceText!!)
            val wav = voiceCache.wavFileFor(key)
            !wav.exists() || wav.length() <= 44L
        }
        if (!needSynth) {
            voiceScenes.forEach { scene ->
                val key = VoiceKey(scene.id, scene.voiceText!!)
                val dur = WavReader.readDurationNs(voiceCache.wavFileFor(key))
                if (dur > 0L) voiceCache.recordExactDuration(key, dur)
            }
            return@withContext false
        }

        val ready = CompletableDeferred<Boolean>()
        var tts: TextToSpeech? = null
        tts = TextToSpeech(context.applicationContext) { status ->
            ready.complete(status == TextToSpeech.SUCCESS)
        }

        val ok = withTimeoutOrNull(4500L) { ready.await() } ?: false
        if (!ok) {
            tts.shutdown()
            return@withContext false
        }

        try {
            tts.language = Locale.US
            for (scene in voiceScenes) {
                val text = scene.voiceText ?: continue
                val key = VoiceKey(scene.id, text)
                val outFile = voiceCache.wavFileFor(key)
                if (!outFile.exists() || outFile.length() <= 44L) {
                    val utteranceDone = CompletableDeferred<Boolean>()
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) { utteranceDone.complete(true) }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) { utteranceDone.complete(false) }
                        override fun onError(utteranceId: String?, errorCode: Int) { utteranceDone.complete(false) }
                    })
                    val params = Bundle()
                    val uttId = "sf_${key.sceneId}_${System.nanoTime()}"
                    tts.synthesizeToFile(text, params, outFile, uttId)
                    withTimeoutOrNull(12_000L) { utteranceDone.await() }
                }
                val dur = WavReader.readDurationNs(outFile)
                if (dur > 0L) voiceCache.recordExactDuration(key, dur)
            }
        } finally {
            tts.stop()
            tts.shutdown()
        }
        true
    }

    /**
     * Streams mixed 48 kHz stereo PCM chunk-wise into hardware AAC-LC encoder, outputting
     * a temporary .m4a file whose sample count matches totalFrames / fps exactly.
     */
    suspend fun encodeMixedAacTrack(
        timeline: CompiledTimeline,
        voiceCache: TtsVoiceCache,
        outAacFile: File
    ): Boolean = encodeMixedAacTrack(
        clips = timeline.scenes.mapNotNull { scene ->
            val text = scene.voiceText?.takeIf { it.isNotBlank() }
            val vf = scene.voiceFile?.takeIf { it.isNotBlank() }
            if (text == null && vf == null) return@mapNotNull null
            val wav = voiceCache.wavFileFor(VoiceKey(scene.id, text ?: "", voiceFile = vf))
            if (!wav.exists() || wav.length() <= 44L) return@mapNotNull null
            val pcm = WavReader.readAs48kStereoPcm(wav)
            if (pcm.isEmpty()) return@mapNotNull null
            val startSample = (scene.startNs * 48_000L) / 1_000_000_000L
            SceneAudioClip(startSample, pcm, 1.0f)
        },
        totalDurationNs = timeline.totalDurationNs,
        outAacFile = outAacFile
    )

    suspend fun encodeMixedAacTrack(
        clips: List<SceneAudioClip>,
        totalDurationNs: Long,
        outAacFile: File,
        cancelFlag: AtomicBoolean? = null
    ): Boolean = withContext(Dispatchers.Default) {
        if (clips.isEmpty()) return@withContext false

        val totalSamples = ((totalDurationNs * 48_000L) / 1_000_000_000L).coerceAtLeast(4800L)
        val sampleRate = 48_000
        val channels = 2

        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val muxer = android.media.MediaMuxer(outAacFile.absolutePath, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        var muxerStarted = false

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val chunkFrames = 1024
            val mixShorts = ShortArray(chunkFrames * channels)
            val byteBuf = ByteArray(chunkFrames * channels * 2)
            var currentSample = 0L
            var inputDone = false
            var outputDone = false
            var idleLoops = 0
            val bufInfo = MediaCodec.BufferInfo()

            while (!outputDone && idleLoops < 600 && cancelFlag?.get() != true) {
                var madeProgress = false
                if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        madeProgress = true
                        val inBuffer = codec.getInputBuffer(inIdx)!!
                        inBuffer.clear()
                        if (currentSample >= totalSamples) {
                            codec.queueInputBuffer(
                                inIdx, 0, 0,
                                (currentSample * 1_000_000L) / sampleRate,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            val framesToWrite = min(chunkFrames.toLong(), totalSamples - currentSample).toInt()
                            AudioMixBuilder.mixChunk(mixShorts, framesToWrite, currentSample, clips)
                            val bb = ByteBuffer.wrap(byteBuf).order(ByteOrder.LITTLE_ENDIAN)
                            bb.clear()
                            for (i in 0 until framesToWrite * channels) {
                                bb.putShort(mixShorts[i])
                            }
                            inBuffer.put(byteBuf, 0, framesToWrite * channels * 2)
                            val ptsUs = (currentSample * 1_000_000L) / sampleRate
                            codec.queueInputBuffer(inIdx, 0, framesToWrite * channels * 2, ptsUs, 0)
                            currentSample += framesToWrite
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufInfo, 5000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        madeProgress = true
                        if (!muxerStarted) {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        madeProgress = true
                        val encoded = codec.getOutputBuffer(outIdx)!!
                        if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufInfo.size > 0 && muxerStarted) {
                            encoded.position(bufInfo.offset)
                            encoded.limit(bufInfo.offset + bufInfo.size)
                            muxer.writeSampleData(trackIndex, encoded, bufInfo)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
                if (madeProgress) idleLoops = 0 else idleLoops++
            }
            outputDone && muxerStarted && cancelFlag?.get() != true
        } catch (_: Exception) {
            false
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            try { codec.release() } catch (_: Exception) {}
            try { if (muxerStarted) muxer.stop() } catch (_: Exception) {}
            try { muxer.release() } catch (_: Exception) {}
        }
    }
}
