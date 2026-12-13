package com.motionvault.app

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

object MotionStorage {

    val SUBFOLDERS = listOf(
        "Cutout_Photos",
        "Cutout_Videos",
        "Stabilizer",
        "Motion_Blur",
        "Models",
        "Presets",
        "Temp"
    )

    private val queueLock = Any()

    fun getVaultRoot(): File {
        return File(Environment.getExternalStorageDirectory(), "MotionVault")
    }

    fun ensureFolders(): JSONObject {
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
    }

    fun cleanTempFolder(): Int {
        val tempDir = File(getVaultRoot(), "Temp")
        var deletedCount = 0
        if (tempDir.exists() && tempDir.isDirectory) {
            tempDir.listFiles()?.forEach { file ->
                if (file.deleteRecursively()) deletedCount++
            }
        }
        return deletedCount
    }

    fun getTempDir(context: Context): File {
        val extTemp = File(getVaultRoot(), "Temp")
        if (extTemp.exists() || extTemp.mkdirs()) {
            if (extTemp.canWrite()) return extTemp
        }
        val fallback = File(context.cacheDir, "motion_temp")
        if (!fallback.exists()) fallback.mkdirs()
        return fallback
    }

    fun getOutputFolderForTool(tool: String, isImage: Boolean): String {
        return when (tool) {
            "cutout" -> if (isImage) "Cutout_Photos" else "Cutout_Videos"
            "stabilizer" -> "Stabilizer"
            "motionblur" -> "Motion_Blur"
            else -> "Stabilizer"
        }
    }

    /**
     * Universal _1, _2 collision auto-suffixing in /storage/emulated/0/MotionVault/<subfolder>/
     */
    fun resolveUniqueOutputFile(context: Context, subfolder: String, baseName: String, ext: String): File {
        val safeBase = baseName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "motion_output" }
        val cleanExt = ext.trimStart('.').lowercase().ifBlank { "mp4" }
        var targetDir = File(getVaultRoot(), subfolder)
        if (!targetDir.exists()) targetDir.mkdirs()
        if (!targetDir.exists() || !targetDir.canWrite()) {
            targetDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "MotionVault/$subfolder")
            targetDir.mkdirs()
        }

        var candidate = File(targetDir, "$safeBase.$cleanExt")
        var idx = 1
        while (candidate.exists()) {
            candidate = File(targetDir, "${safeBase}_${idx}.$cleanExt")
            idx++
        }
        return candidate
    }

    fun scanMediaFile(context: Context, file: File) {
        try {
            MediaScannerConnection.scanFile(
                context.applicationContext,
                arrayOf(file.absolutePath),
                null,
                null
            )
        } catch (_: Throwable) {
        }
    }

    fun stagePickedUri(context: Context, uri: Uri): File? {
        return try {
            var displayName = "media_${System.currentTimeMillis()}"
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) {
                        val raw = cursor.getString(nameIdx)
                        if (!raw.isNullOrBlank()) displayName = raw
                    }
                }
            }
            val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val stageDir = File(context.cacheDir, "staged_media")
            if (!stageDir.exists()) stageDir.mkdirs()

            // Keep only the most recent 3 staged files to avoid cache bloat
            val existing = stageDir.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
            if (existing.size > 3) {
                existing.drop(3).forEach { it.delete() }
            }

            val dest = File(stageDir, "${System.currentTimeMillis()}_$safeName")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: return null
            dest
        } catch (_: Throwable) {
            null
        }
    }

    // ==================== PERSISTENT JSON JOB QUEUE ====================

    private fun queueFile(context: Context): File {
        return File(context.filesDir, "motion_queue.json")
    }

    fun readQueue(context: Context): JSONArray {
        synchronized(queueLock) {
            val f = queueFile(context)
            if (!f.exists()) return JSONArray()
            return try {
                JSONArray(f.readText(Charsets.UTF_8))
            } catch (_: Throwable) {
                JSONArray()
            }
        }
    }

    fun writeQueue(context: Context, arr: JSONArray) {
        synchronized(queueLock) {
            val f = queueFile(context)
            val tmp = File(context.filesDir, "motion_queue.json.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            tmp.renameTo(f)
        }
    }

    fun addJob(context: Context, job: JSONObject): JSONArray {
        synchronized(queueLock) {
            val arr = readQueue(context)
            val updated = JSONArray()
            updated.put(job)
            for (i in 0 until arr.length()) {
                updated.put(arr.getJSONObject(i))
            }
            writeQueue(context, updated)
            return updated
        }
    }

    fun updateJob(context: Context, jobId: String, updater: (JSONObject) -> Unit): JSONArray {
        synchronized(queueLock) {
            val arr = readQueue(context)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                if (obj.optString("id") == jobId) {
                    updater(obj)
                    break
                }
            }
            writeQueue(context, arr)
            return arr
        }
    }

    fun deleteJob(context: Context, jobId: String): JSONArray {
        synchronized(queueLock) {
            val arr = readQueue(context)
            val out = JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                if (obj.optString("id") != jobId) {
                    out.put(obj)
                }
            }
            writeQueue(context, out)
            return out
        }
    }

    fun clearCompletedJobs(context: Context): JSONArray {
        synchronized(queueLock) {
            val arr = readQueue(context)
            val out = JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val status = obj.optString("status")
                if (status == "queued" || status == "running") {
                    out.put(obj)
                }
            }
            writeQueue(context, out)
            return out
        }
    }

    // ==================== JSON PRESETS ====================

    private fun getPresetsDir(context: Context): File {
        val extDir = File(getVaultRoot(), "Presets")
        if (extDir.exists() || extDir.mkdirs()) {
            if (extDir.canWrite()) return extDir
        }
        val fallback = File(context.filesDir, "Presets")
        if (!fallback.exists()) fallback.mkdirs()
        return fallback
    }

    fun savePreset(context: Context, tool: String, name: String, payloadJson: String): JSONObject {
        val dir = getPresetsDir(context)
        val safeName = name.trim().replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Preset_${System.currentTimeMillis()}" }
        val fileName = "${tool}_${safeName.replace(' ', '_')}.json"
        val outFile = File(dir, fileName)
        val wrapped = JSONObject(payloadJson).apply {
            put("presetName", safeName)
            put("tool", tool)
            put("savedAt", System.currentTimeMillis())
        }
        outFile.writeText(wrapped.toString(2), Charsets.UTF_8)
        return JSONObject()
            .put("ok", true)
            .put("fileName", fileName)
            .put("presetName", safeName)
            .put("path", outFile.absolutePath)
    }

    fun listPresets(context: Context, tool: String): JSONArray {
        val dir = getPresetsDir(context)
        val arr = JSONArray()
        val files = dir.listFiles { f -> f.isFile && f.extension.equals("json", true) }
            ?.sortedByDescending { it.lastModified() } ?: return arr
        for (f in files) {
            try {
                val obj = JSONObject(f.readText(Charsets.UTF_8))
                if (tool.isBlank() || obj.optString("tool") == tool) {
                    arr.put(
                        JSONObject()
                            .put("fileName", f.name)
                            .put("presetName", obj.optString("presetName", f.nameWithoutExtension))
                            .put("tool", obj.optString("tool", ""))
                            .put("savedAt", obj.optLong("savedAt", f.lastModified()))
                    )
                }
            } catch (_: Throwable) {
            }
        }
        return arr
    }

    fun loadPreset(context: Context, fileName: String): String {
        val f = File(getPresetsDir(context), File(fileName).name)
        return if (f.exists()) f.readText(Charsets.UTF_8) else "{}"
    }

    fun deletePreset(context: Context, fileName: String): Boolean {
        val f = File(getPresetsDir(context), File(fileName).name)
        return f.exists() && f.delete()
    }
}
