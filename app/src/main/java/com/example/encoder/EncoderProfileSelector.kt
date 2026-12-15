package com.example.encoder

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat

enum class ExportResolution(val label: String, val width16x9: Int, val height16x9: Int) {
    HD_720("720p HD", 1280, 720),
    FHD_1080("1080p Full HD", 1920, 1080),
    UHD_4K("4K Ultra HD", 3840, 2160)
}

enum class ExportCodec(val mimeType: String, val label: String) {
    AVC(MediaFormat.MIMETYPE_VIDEO_AVC, "H.264 / AVC (Universal)"),
    HEVC(MediaFormat.MIMETYPE_VIDEO_HEVC, "H.265 / HEVC (Compact 4K)")
}

data class ExportPresetConfig(
    val resolution: ExportResolution,
    val fps: Int,
    val codec: ExportCodec,
    val includeAudio: Boolean = true,
    val sceneIndexOnly: Int? = null,
    val targetWidth: Int,
    val targetHeight: Int,
    val codecName: String?,
    val bitrateBps: Int,
    val alignedAdjusted: Boolean,
    val supported: Boolean,
    val supportNote: String? = null
)

object EncoderProfileSelector {

    fun resolveDimensions(
        res: ExportResolution,
        logicalWidth: Int,
        logicalHeight: Int
    ): Pair<Int, Int> {
        val safeW = logicalWidth.coerceAtLeast(1)
        val safeH = logicalHeight.coerceAtLeast(1)
        val shortTarget = when (res) {
            ExportResolution.HD_720 -> 720
            ExportResolution.FHD_1080 -> 1080
            ExportResolution.UHD_4K -> 2160
        }
        val maxTarget = res.width16x9
        val scaleByShort = shortTarget.toDouble() / minOf(safeW, safeH).toDouble()
        val rawW = safeW * scaleByShort
        val rawH = safeH * scaleByShort
        val capScale = if (maxOf(rawW, rawH) > maxTarget.toDouble()) {
            maxTarget.toDouble() / maxOf(rawW, rawH)
        } else {
            1.0
        }
        val finalW = (((rawW * capScale).toInt().coerceAtLeast(256) + 1) / 2) * 2
        val finalH = (((rawH * capScale).toInt().coerceAtLeast(256) + 1) / 2) * 2
        return finalW to finalH
    }

    fun probePreset(
        res: ExportResolution,
        fps: Int,
        codec: ExportCodec,
        logicalWidth: Int,
        logicalHeight: Int,
        includeAudio: Boolean = true,
        customBitrateMbps: Int? = null,
        sceneIndexOnly: Int? = null
    ): ExportPresetConfig {
        val (reqW, reqH) = resolveDimensions(res, logicalWidth, logicalHeight)
        val defaultBitrate = when (res) {
            ExportResolution.HD_720 -> if (fps >= 60) 9_000_000 else 6_000_000
            ExportResolution.FHD_1080 -> if (fps >= 60) 18_000_000 else 12_000_000
            ExportResolution.UHD_4K -> if (codec == ExportCodec.HEVC) 34_000_000 else 46_000_000
        }
        val bitrate = customBitrateMbps?.let { (it * 1_000_000).coerceIn(2_000_000, 60_000_000) } ?: defaultBitrate

        val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(codec.mimeType, ignoreCase = true) }
        }

        // First look for hardware encoders supporting exact requested dimensions
        val hardwareFirst = encoders.sortedBy { isSoftwareCodec(it.name) }
        for (info in hardwareFirst) {
            val caps = info.getCapabilitiesForType(codec.mimeType).videoCapabilities ?: continue
            if (caps.areSizeAndRateSupported(reqW, reqH, fps.toDouble())) {
                return ExportPresetConfig(
                    resolution = res,
                    fps = fps,
                    codec = codec,
                    includeAudio = includeAudio,
                    sceneIndexOnly = sceneIndexOnly,
                    targetWidth = reqW,
                    targetHeight = reqH,
                    codecName = info.name,
                    bitrateBps = bitrate,
                    alignedAdjusted = false,
                    supported = true
                )
            }
        }

        // 16-pixel alignment guard: try nearest 16px-aligned size (e.g., 1080 -> 1072) on hardware encoders
        for (info in hardwareFirst) {
            val caps = info.getCapabilitiesForType(codec.mimeType).videoCapabilities ?: continue
            val alignW = caps.widthAlignment.coerceAtLeast(2)
            val alignH = caps.heightAlignment.coerceAtLeast(2)
            val adjW = (reqW / alignW) * alignW
            val adjH = (reqH / alignH) * alignH
            if (adjW >= 256 && adjH >= 256 && caps.areSizeAndRateSupported(adjW, adjH, fps.toDouble())) {
                return ExportPresetConfig(
                    resolution = res,
                    fps = fps,
                    codec = codec,
                    includeAudio = includeAudio,
                    sceneIndexOnly = sceneIndexOnly,
                    targetWidth = adjW,
                    targetHeight = adjH,
                    codecName = info.name,
                    bitrateBps = bitrate,
                    alignedAdjusted = (adjW != reqW || adjH != reqH),
                    supported = true,
                    supportNote = "16px encoder alignment applied (${adjW}x${adjH})"
                )
            }
        }

        return ExportPresetConfig(
            resolution = res,
            fps = fps,
            codec = codec,
            includeAudio = includeAudio,
            sceneIndexOnly = sceneIndexOnly,
            targetWidth = reqW,
            targetHeight = reqH,
            codecName = null,
            bitrateBps = bitrate,
            alignedAdjusted = false,
            supported = false,
            supportNote = "${res.label} @ ${fps}fps not supported by device ${codec.label} encoder"
        )
    }

    private fun isSoftwareCodec(name: String): Boolean {
        val lower = name.lowercase()
        return lower.startsWith("omx.google.") || lower.startsWith("c2.android.") || lower.contains("sw")
    }
}
