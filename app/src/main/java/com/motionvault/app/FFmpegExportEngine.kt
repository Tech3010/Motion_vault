package com.motionvault.app

import android.content.Context
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ExportResult(
    val success: Boolean,
    val cancelled: Boolean,
    val outputPath: String,
    val message: String
)

object FFmpegExportEngine {

    @Volatile
    private var activeSessionId: Long? = null

    fun cancelActive() {
        activeSessionId?.let { id ->
            try {
                FFmpegKit.cancel(id)
            } catch (_: Throwable) {
            }
        }
    }

    fun executeJob(
        context: Context,
        job: JSONObject,
        onProgress: (pct: Int, fps: Double, speed: Double, etaSec: Long, phase: String) -> Unit
    ): ExportResult {
        val tool = job.optString("tool", "stabilizer")
        val media = job.optJSONObject("media") ?: return ExportResult(false, false, "", "No media attached")
        val inputPath = media.optString("path", "")
        if (inputPath.isBlank() || !File(inputPath).exists()) {
            return ExportResult(false, false, "", "Source media file not found")
        }

        val isImage = media.optBoolean("isImage", false)
        val params = job.optJSONObject("params") ?: JSONObject()
        val exportCfg = job.optJSONObject("exportConfig") ?: JSONObject()

        val container = resolveContainer(exportCfg.optString("container", "mp4"), exportCfg.optString("encoder", "libx264"), isImage)
        val subfolder = MotionStorage.getOutputFolderForTool(tool, isImage)
        val srcBase = File(media.optString("fileName", "clip")).nameWithoutExtension
        val suffix = when (tool) {
            "cutout" -> "cutout"
            "stabilizer" -> "stab"
            "motionblur" -> "mblur"
            else -> "out"
        }
        val outFile = MotionStorage.resolveUniqueOutputFile(context, subfolder, "${srcBase}_${suffix}", container)

        val totalDurMs = max(1L, media.optLong("durationMs", 1000L))
        val trimInNorm = exportCfg.optDouble("trimIn", 0.0) / 1000.0
        val trimOutNorm = if (exportCfg.isNull("trimOut")) 1.0 else (exportCfg.optDouble("trimOut", 1000.0) / 1000.0)
        val startMs = if (isImage) 0L else (min(1.0, max(0.0, trimInNorm)) * totalDurMs).toLong()
        val endMs = if (isImage) 0L else (min(1.0, max(trimInNorm + 0.001, trimOutNorm)) * totalDurMs).toLong()
        val effectiveDurMs = if (isImage) 1000L else max(100L, endMs - startMs)

        // Photo export path
        if (isImage) {
            onProgress(15, 0.0, 0.0, 0L, "Processing photo")
            val args = mutableListOf("-y", "-i", inputPath, outFile.absolutePath)
            val res = runFfmpeg(args, effectiveDurMs, 0, 100, "Exporting photo", onProgress)
            if (res.success) MotionStorage.scanMediaFile(context, outFile)
            return res.copy(outputPath = if (res.success) outFile.absolutePath else "")
        }

        val vfChain = mutableListOf<String>()

        // Fast 2D Stabilizer (Real 2-pass FFmpeg vid.stab works end-to-end in M2!)
        var trfFile: File? = null
        if (tool == "stabilizer" && params.optString("model") == "fast_2d") {
            val tempDir = MotionStorage.getTempDir(context)
            trfFile = File(tempDir, "vidstab_${System.currentTimeMillis()}.trf")
            val detectArgs = mutableListOf("-y")
            appendTrimArgs(detectArgs, startMs, endMs, totalDurMs)
            detectArgs.addAll(listOf(
                "-i", inputPath,
                "-vf", "vidstabdetect=shakiness=8:accuracy=15:result=${escapeFilterPath(trfFile.absolutePath)}",
                "-f", "null", "-"
            ))
            val pass1 = runFfmpeg(detectArgs, effectiveDurMs, 0, 45, "Analyzing motion (Pass 1/2)", onProgress)
            if (!pass1.success) {
                trfFile.delete()
                return pass1
            }
            val smoothVal = max(5, min(60, (params.optDouble("smoothXY", 60.0) * 0.5).roundToInt()))
            val maxCrop = max(0, min(25, params.optInt("maxCropPct", 10)))
            val zoomOpt = if (params.optString("borderMode") == "dynamic_zoom") 1 else 0
            vfChain.add(
                "vidstabtransform=input=${escapeFilterPath(trfFile.absolutePath)}:smoothing=$smoothVal:optzoom=$zoomOpt:zoom=${if (zoomOpt == 0) maxCrop else 0}:interpol=bicubic"
            )
        }

        // Manual Horizon Tilt (-15..+15 deg) when requested in Stabilizer
        if (tool == "stabilizer") {
            val horizonDeg = params.optDouble("horizonDeg", 0.0)
            if (abs(horizonDeg) >= 0.05) {
                val rad = String.format(Locale.US, "%.5f", Math.toRadians(horizonDeg))
                vfChain.add("rotate=$rad:fillcolor=black")
            }
        }

        // Resolution scaling (4K -> 1080p Lanczos supersampling or 4K)
        when (exportCfg.optString("resolution", "source")) {
            "1080p_super" -> vfChain.add("scale=1920:-2:flags=lanczos")
            "2160p" -> vfChain.add("scale=3840:-2:flags=lanczos")
        }

        // Color Space: Preserve Source vs HDR -> SDR BT.709 tone-map
        val colorMode = exportCfg.optString("colorSpace", "preserve")
        if (colorMode == "sdr_709") {
            vfChain.add("zscale=t=linear:npl=100,format=gbrpf32le,tonemap=hable,zscale=t=bt709:m=bt709:r=tv,format=yuv420p")
        }

        val encArgs = mutableListOf("-y")
        appendTrimArgs(encArgs, startMs, endMs, totalDurMs)
        encArgs.addAll(listOf("-i", inputPath))

        if (vfChain.isNotEmpty()) {
            encArgs.addAll(listOf("-vf", vfChain.joinToString(",")))
        }

        // Video Encoder + CRF / Bitrate
        val encoder = exportCfg.optString("encoder", "libx264")
        val crf = max(10, min(28, exportCfg.optInt("crf", 16)))
        appendVideoEncoderArgs(encArgs, encoder, crf, container)

        // Preserve Source Color Metadata verbatim when colorMode == "preserve"
        if (colorMode == "preserve") {
            val prim = media.optString("colorPrimaries", "")
            val trc = media.optString("colorTrc", "")
            val space = media.optString("colorSpace", "")
            if (prim.isNotBlank() && prim != "unknown") encArgs.addAll(listOf("-color_primaries", prim))
            if (trc.isNotBlank() && trc != "unknown") encArgs.addAll(listOf("-color_trc", trc))
            if (space.isNotBlank() && space != "unknown") encArgs.addAll(listOf("-colorspace", space))
        } else {
            encArgs.addAll(listOf("-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709"))
        }

        // Audio policy (-c:a copy lossless default; WebM uses libopus)
        when (exportCfg.optString("audio", "copy")) {
            "mute" -> encArgs.add("-an")
            "aac" -> {
                if (container == "webm") {
                    encArgs.addAll(listOf("-c:a", "libopus", "-b:a", "192k"))
                } else {
                    encArgs.addAll(listOf("-c:a", "aac", "-b:a", "256k"))
                }
            }
            else -> {
                if (container == "webm") {
                    encArgs.addAll(listOf("-c:a", "libopus", "-b:a", "192k"))
                } else {
                    encArgs.addAll(listOf("-c:a", "copy"))
                }
            }
        }

        if (container == "mp4" || container == "mov") {
            encArgs.addAll(listOf("-movflags", "+faststart"))
        }

        encArgs.add(outFile.absolutePath)

        val startPct = if (trfFile != null) 45 else 0
        val phaseLabel = if (trfFile != null) "Stabilizing & Encoding (Pass 2/2)" else "Encoding"
        val result = runFfmpeg(encArgs, effectiveDurMs, startPct, 100, phaseLabel, onProgress)
        trfFile?.delete()

        if (result.success) {
            MotionStorage.scanMediaFile(context, outFile)
            return ExportResult(true, false, outFile.absolutePath, "Saved to ${outFile.name}")
        }
        if (outFile.exists()) outFile.delete()
        return result
    }

    private fun resolveContainer(requested: String, encoder: String, isImage: Boolean): String {
        if (isImage) return "png"
        if (encoder == "libvpx-vp9") return "webm"
        if (encoder == "prores_ks") return "mov"
        return when (requested) {
            "mp4", "mov", "mkv", "webm" -> requested
            else -> "mp4"
        }
    }

    private fun appendTrimArgs(args: MutableList<String>, startMs: Long, endMs: Long, totalDurMs: Long) {
        if (startMs > 50L) {
            args.addAll(listOf("-ss", String.format(Locale.US, "%.3f", startMs / 1000.0)))
        }
        if (endMs in (startMs + 100L) until (totalDurMs - 50L)) {
            args.addAll(listOf("-to", String.format(Locale.US, "%.3f", endMs / 1000.0)))
        }
    }

    private fun appendVideoEncoderArgs(args: MutableList<String>, encoder: String, crf: Int, container: String) {
        when (encoder) {
            "libx265" -> {
                args.addAll(listOf("-c:v", "libx265", "-crf", crf.toString(), "-preset", "medium", "-pix_fmt", "yuv420p"))
                if (container == "mp4" || container == "mov") {
                    args.addAll(listOf("-tag:v", "hvc1"))
                }
            }
            "h264_mediacodec" -> {
                args.addAll(listOf("-c:v", "h264_mediacodec", "-b:v", "${max(8, 36 - crf)}M"))
            }
            "hevc_mediacodec" -> {
                args.addAll(listOf("-c:v", "hevc_mediacodec", "-b:v", "${max(8, 32 - crf)}M"))
                if (container == "mp4" || container == "mov") {
                    args.addAll(listOf("-tag:v", "hvc1"))
                }
            }
            "libvpx-vp9" -> {
                args.addAll(listOf("-c:v", "libvpx-vp9", "-crf", crf.toString(), "-b:v", "0", "-pix_fmt", "yuva420p"))
            }
            "prores_ks" -> {
                args.addAll(listOf("-c:v", "prores_ks", "-profile:v", "4", "-pix_fmt", "yuva444p10le"))
            }
            else -> {
                args.addAll(listOf("-c:v", "libx264", "-crf", crf.toString(), "-preset", "medium", "-pix_fmt", "yuv420p"))
            }
        }
    }

    private fun escapeFilterPath(path: String): String {
        return path.replace("\\", "\\\\").replace(":", "\\:").replace("'", "\\'")
    }

    private fun runFfmpeg(
        args: List<String>,
        effectiveDurMs: Long,
        pctMin: Int,
        pctMax: Int,
        phase: String,
        onProgress: (pct: Int, fps: Double, speed: Double, etaSec: Long, phase: String) -> Unit
    ): ExportResult {
        var lastError = ""
        val session = FFmpegKit.executeWithArgumentsAsync(
            args.toTypedArray(),
            { _ -> },
            { log ->
                val msg = log.message ?: ""
                if (msg.contains("Error", true) || msg.contains("Invalid", true) || msg.contains("failed", true)) {
                    lastError = msg.trim()
                }
            },
            { stats ->
                val timeMs = stats.time.toDouble()
                val frac = min(1.0, max(0.0, timeMs / max(1.0, effectiveDurMs.toDouble())))
                val pct = pctMin + ((pctMax - pctMin) * frac).roundToInt()
                val spd = max(0.0, stats.speed.toDouble())
                val remMs = max(0.0, effectiveDurMs - timeMs)
                val etaSec = if (spd > 0.01) ((remMs / 1000.0) / spd).toLong() else 0L
                onProgress(pct, stats.videoFps.toDouble(), spd, etaSec, phase)
            }
        )
        activeSessionId = session.sessionId

        // Block sequentially on worker coroutine until FFmpeg session finishes
        while (session.state.name != "COMPLETED" && session.state.name != "FAILED") {
            try {
                Thread.sleep(150L)
            } catch (_: InterruptedException) {
                FFmpegKit.cancel(session.sessionId)
                break
            }
        }
        activeSessionId = null

        val rc = session.returnCode
        return when {
            ReturnCode.isSuccess(rc) -> {
                onProgress(pctMax, 0.0, 0.0, 0L, phase)
                ExportResult(true, false, "", "Done")
            }
            ReturnCode.isCancel(rc) -> {
                ExportResult(false, true, "", "Cancelled by user")
            }
            else -> {
                val errMsg = lastError.ifBlank { session.failStackTrace ?: "FFmpeg exited with code ${rc?.value}" }
                ExportResult(false, false, "", errMsg.take(240))
            }
        }
    }
}
