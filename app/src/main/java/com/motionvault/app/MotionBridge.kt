package com.motionvault.app

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ConfigurationInfo
import android.media.MediaCodecList
import android.os.Build
import android.os.Environment
import android.webkit.JavascriptInterface
import ai.onnxruntime.OrtEnvironment
import com.arthenica.ffmpegkit.FFmpegKitConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class MotionBridge(private val context: Context) {

    private val prefs = context.getSharedPreferences("motion_vault_prefs", Context.MODE_PRIVATE)

    companion object {
        val SUBFOLDERS = listOf(
            "Cutout_Photos",
            "Cutout_Videos",
            "Stabilizer",
            "Motion_Blur",
            "Models",
            "Presets",
            "Temp"
        )
    }

    fun getVaultRoot(): File {
        return File(Environment.getExternalStorageDirectory(), "MotionVault")
    }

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
        val root = getVaultRoot()
        val created = JSONArray()
        var ok = true
        try {
            if (!root.exists()) root.mkdirs()
            for (sub in SUBFOLDERS) {
                val f = File(root, sub)
                if (!f.exists()) f.mkdirs()
                if (f.exists()) created.put(sub)
            }
        } catch (_: Throwable) {
            ok = false
        }
        return JSONObject()
            .put("ok", ok)
            .put("root", root.absolutePath)
            .put("folders", created)
            .toString()
    }

    @JavascriptInterface
    fun cleanTempFolder(): String {
        val tempDir = File(getVaultRoot(), "Temp")
        var deletedCount = 0
        if (tempDir.exists() && tempDir.isDirectory) {
            tempDir.listFiles()?.forEach { file ->
                if (file.deleteRecursively()) deletedCount++
            }
        }
        return JSONObject().put("deleted", deletedCount).toString()
    }

    @JavascriptInterface
    fun getSystemDiagnostics(): String {
        val out = JSONObject()

        // 1. C++ Native Core (OpenCV videostab + ximgproc + Eigen 3)
        if (NativeMotionCore.loaded) {
            try {
                out.put("native_core", JSONObject(NativeMotionCore.nativeProbeEngines()))
            } catch (t: Throwable) {
                out.put("native_core", JSONObject().put("error", t.message))
            }
        } else {
            out.put("native_core", JSONObject().put("error", NativeMotionCore.loadError ?: "Not loaded"))
        }

        // 2. FFmpegKit 16KB GPL
        val ffmpegObj = JSONObject()
        try {
            ffmpegObj.put("ready", true)
            ffmpegObj.put("version", FFmpegKitConfig.getFFmpegVersion() ?: "unknown")
        } catch (t: Throwable) {
            ffmpegObj.put("ready", false)
            ffmpegObj.put("error", t.message)
        }
        out.put("ffmpeg", ffmpegObj)

        // 3. ONNX Runtime Android 16KB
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

        // 4. OpenGL ES & Dynamic Hardware Profiler (device-agnostic)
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

        // 5. External /MotionVault/Models/ scan
        val modelsDir = File(getVaultRoot(), "Models")
        val modelsArr = JSONArray()
        if (modelsDir.exists() && modelsDir.isDirectory) {
            modelsDir.listFiles { f -> f.extension.equals("onnx", true) }?.forEach { f ->
                modelsArr.put(JSONObject().put("name", f.name).put("size_mb", String.format("%.1f", f.length() / (1024.0 * 1024.0))))
            }
        }
        out.put("external_models", modelsArr)

        return out.toString()
    }
}
