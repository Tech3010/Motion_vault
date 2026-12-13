package com.motionvault.app

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ConfigurationInfo
import android.media.MediaCodecList
import android.os.Build
import android.webkit.JavascriptInterface
import ai.onnxruntime.OrtEnvironment
import com.arthenica.ffmpegkit.FFmpegKitConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID

class MotionBridge(
    private val activity: MainActivity,
    private val mediaEngine: MediaEngine
) {

    private val context: Context = activity.applicationContext
    private val prefs = context.getSharedPreferences("motion_vault_prefs", Context.MODE_PRIVATE)

    @JavascriptInterface
    fun getTheme(): String {
        return prefs.getString("ui_theme", "dark") ?: "dark"
    }

    @JavascriptInterface
    fun setTheme(theme: String) {
        val safe = when (theme) {
            "light", "oled", "dark" -> theme
            else -> "dark"
        }
        prefs.edit().putString("ui_theme", safe).apply()
        activity.applyRootThemeColor(safe)
    }

    @JavascriptInterface
    fun getAppState(key: String): String {
        return prefs.getString("state_$key", "") ?: ""
    }

    @JavascriptInterface
    fun setAppState(key: String, value: String) {
        prefs.edit().putString("state_$key", value).apply()
    }

    @JavascriptInterface
    fun ensureStorageFolders(): String {
        return MotionStorage.ensureFolders().toString()
    }

    @JavascriptInterface
    fun cleanTempFolder(): String {
        val deleted = MotionStorage.cleanTempFolder()
        return JSONObject().put("deleted", deleted).toString()
    }

    @JavascriptInterface
    fun requestStorageAccess() {
        activity.requestAllFilesAccess()
    }

    @JavascriptInterface
    fun getPermissionStatus(): String {
        return activity.getPermissionStatusJson()
    }

    // ==================== MEDIA & UNIFIED 60FPS PLAYBACK ====================

    @JavascriptInterface
    fun pickMedia(tab: String) {
        activity.launchMediaPicker(tab)
    }

    @JavascriptInterface
    fun setPlayback(playing: Boolean) {
        activity.runOnUiThread {
            mediaEngine.setPlayback(playing)
        }
    }

    @JavascriptInterface
    fun seekNormalized(norm: Double) {
        activity.runOnUiThread {
            mediaEngine.seekNormalized(norm)
        }
    }

    @JavascriptInterface
    fun stepFrame(delta: Int) {
        activity.runOnUiThread {
            mediaEngine.stepFrame(delta)
        }
    }

    @JavascriptInterface
    fun setTrimPoints(inMs: Long, outMs: Long) {
        activity.runOnUiThread {
            mediaEngine.setTrimPoints(inMs, outMs)
        }
    }

    @JavascriptInterface
    fun updateViewportRect(left: Float, top: Float, width: Float, height: Float, visible: Boolean) {
        activity.updateNativeViewportRect(left, top, width, height, visible)
    }

    // ==================== PERSISTENT JOB QUEUE ====================

    @JavascriptInterface
    fun enqueueJob(payloadJson: String): String {
        val media = mediaEngine.getCurrentMedia()
            ?: return JSONObject().put("ok", false).put("error", "No media loaded").toString()
        val parsed = try {
            JSONObject(payloadJson)
        } catch (_: Throwable) {
            return JSONObject().put("ok", false).put("error", "Invalid job payload").toString()
        }

        val jobId = "job_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val job = JSONObject()
            .put("id", jobId)
            .put("tool", parsed.optString("tool", "stabilizer"))
            .put("params", parsed.optJSONObject("params") ?: JSONObject())
            .put("exportConfig", parsed.optJSONObject("exportConfig") ?: JSONObject())
            .put("media", media.toJson())
            .put("status", "queued")
            .put("progress", 0)
            .put("phase", "Queued")
            .put("fps", "0.0")
            .put("speed", "0.00x")
            .put("etaSec", 0)
            .put("outputPath", "")
            .put("message", "")
            .put("createdAt", System.currentTimeMillis())

        val updated = MotionStorage.addJob(context, job)
        activity.runOnUiThread {
            activity.dispatchQueueToJs(updated.toString())
        }
        MotionRenderService.triggerQueue(context)

        return JSONObject().put("ok", true).put("jobId", jobId).toString()
    }

    @JavascriptInterface
    fun getQueueJobs(): String {
        return MotionStorage.readQueue(context).toString()
    }

    @JavascriptInterface
    fun cancelJob(jobId: String): String {
        val queue = MotionStorage.readQueue(context)
        var wasRunning = false
        for (i in 0 until queue.length()) {
            val j = queue.getJSONObject(i)
            if (j.optString("id") == jobId) {
                if (j.optString("status") == "running") {
                    wasRunning = true
                } else if (j.optString("status") == "queued") {
                    j.put("status", "cancelled")
                    j.put("message", "Cancelled before start")
                }
                break
            }
        }
        MotionStorage.writeQueue(context, queue)
        if (wasRunning) {
            MotionRenderService.cancelActive(context)
        }
        activity.runOnUiThread {
            activity.dispatchQueueToJs(queue.toString())
        }
        return queue.toString()
    }

    @JavascriptInterface
    fun deleteJob(jobId: String): String {
        val updated = MotionStorage.deleteJob(context, jobId)
        activity.runOnUiThread {
            activity.dispatchQueueToJs(updated.toString())
        }
        return updated.toString()
    }

    @JavascriptInterface
    fun clearCompletedJobs(): String {
        val updated = MotionStorage.clearCompletedJobs(context)
        activity.runOnUiThread {
            activity.dispatchQueueToJs(updated.toString())
        }
        return updated.toString()
    }

    // ==================== JSON PRESETS ====================

    @JavascriptInterface
    fun savePreset(tool: String, name: String, payloadJson: String): String {
        return try {
            MotionStorage.savePreset(context, tool, name, payloadJson).toString()
        } catch (t: Throwable) {
            JSONObject().put("ok", false).put("error", t.message ?: "Failed to save preset").toString()
        }
    }

    @JavascriptInterface
    fun listPresets(tool: String): String {
        return MotionStorage.listPresets(context, tool).toString()
    }

    @JavascriptInterface
    fun loadPreset(fileName: String): String {
        return MotionStorage.loadPreset(context, fileName)
    }

    @JavascriptInterface
    fun deletePreset(fileName: String): String {
        val ok = MotionStorage.deletePreset(context, fileName)
        return JSONObject().put("ok", ok).toString()
    }

    // ==================== DIAGNOSTICS ====================

    @JavascriptInterface
    fun getSystemDiagnostics(): String {
        val out = JSONObject()

        if (NativeMotionCore.loaded) {
            try {
                out.put("native_core", JSONObject(NativeMotionCore.nativeProbeEngines()))
            } catch (t: Throwable) {
                out.put("native_core", JSONObject().put("error", t.message))
            }
        } else {
            out.put("native_core", JSONObject().put("error", NativeMotionCore.loadError ?: "Not loaded"))
        }

        val ffmpegObj = JSONObject()
        try {
            ffmpegObj.put("ready", true)
            ffmpegObj.put("version", FFmpegKitConfig.getFFmpegVersion() ?: "unknown")
        } catch (t: Throwable) {
            ffmpegObj.put("ready", false)
            ffmpegObj.put("error", t.message)
        }
        out.put("ffmpeg", ffmpegObj)

        val ortObj = JSONObject()
        try {
            val env = OrtEnvironment.getEnvironment()
            ortObj.put("ready", true)
            ortObj.put("version", env.version ?: "unknown")
        } catch (t: Throwable) {
            ortObj.put("ready", false)
            ortObj.put("error", t.message)
        }
        out.put("onnx_runtime", ortObj)

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val configInfo: ConfigurationInfo = am.deviceConfigurationInfo
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        val hasHwHevc = codecs.any { it.isEncoder && it.isHardwareAccelerated && it.supportedTypes.any { t -> t.equals("video/hevc", true) } }
        val hasHwAvc = codecs.any { it.isEncoder && it.isHardwareAccelerated && it.supportedTypes.any { t -> t.equals("video/avc", true) } }

        val hwObj = JSONObject()
            .put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("android_api", Build.VERSION.SDK_INT)
            .put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown")
            .put("cpu_cores", Runtime.getRuntime().availableProcessors())
            .put("ram_total_mb", memInfo.totalMem / (1024 * 1024))
            .put("ram_avail_mb", memInfo.availMem / (1024 * 1024))
            .put("gles_version", configInfo.glEsVersion)
            .put("hw_h264_encoder", hasHwAvc)
            .put("hw_hevc_encoder", hasHwHevc)
        out.put("hardware", hwObj)

        val modelsDir = File(MotionStorage.getVaultRoot(), "Models")
        val modelsArr = JSONArray()
        if (modelsDir.exists() && modelsDir.isDirectory) {
            modelsDir.listFiles { f -> f.extension.equals("onnx", true) }?.forEach { f ->
                modelsArr.put(
                    JSONObject()
                        .put("name", f.name)
                        .put("size_mb", String.format(Locale.US, "%.1f", f.length() / (1024.0 * 1024.0)))
                )
            }
        }
        out.put("external_models", modelsArr)

        return out.toString()
    }
}
