package com.motionvault.app

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import com.arthenica.ffmpegkit.FFprobeKit
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class MediaInfo(
    val path: String,
    val fileName: String,
    val isImage: Boolean,
    val width: Int,
    val height: Int,
    val fps: Double,
    val durationMs: Long,
    val frameCount: Long,
    val videoCodec: String,
    val audioCodec: String,
    val colorPrimaries: String,
    val colorTrc: String,
    val colorSpace: String,
    val fileSizeMb: Double
) {
    fun toJson(): JSONObject {
        return JSONObject()
            .put("path", path)
            .put("fileName", fileName)
            .put("isImage", isImage)
            .put("width", width)
            .put("height", height)
            .put("fps", fps)
            .put("durationMs", durationMs)
            .put("frameCount", frameCount)
            .put("videoCodec", videoCodec)
            .put("audioCodec", audioCodec)
            .put("colorPrimaries", colorPrimaries)
            .put("colorTrc", colorTrc)
            .put("colorSpace", colorSpace)
            .put("fileSizeMb", String.format(Locale.US, "%.2f", fileSizeMb))
    }
}

class MediaEngine(
    private val textureView: TextureView,
    private val onTick: (currentMs: Long, durationMs: Long, isPlaying: Boolean) -> Unit
) : TextureView.SurfaceTextureListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var surface: Surface? = null
    private var mediaPlayer: MediaPlayer? = null
    private var currentMedia: MediaInfo? = null
    private var pendingPath: String? = null
    private var trimInMs: Long = 0L
    private var trimOutMs: Long = 0L
    private var videoWidth: Int = 0
    private var videoHeight: Int = 0

    private val tickRunnable = object : Runnable {
        override fun run() {
            val mp = mediaPlayer ?: return
            try {
                if (mp.isPlaying) {
                    val pos = mp.currentPosition.toLong()
                    val dur = max(1L, currentMedia?.durationMs ?: mp.duration.toLong())
                    val outLimit = if (trimOutMs > trimInMs) trimOutMs else dur
                    if (pos >= outLimit) {
                        mp.seekTo(trimInMs, MediaPlayer.SEEK_CLOSEST)
                        onTick(trimInMs, dur, true)
                    } else {
                        onTick(pos, dur, true)
                    }
                    mainHandler.postDelayed(this, 33L)
                }
            } catch (_: Throwable) {
            }
        }
    }

    init {
        textureView.surfaceTextureListener = this
    }

    fun getCurrentMedia(): MediaInfo? = currentMedia

    fun probeMedia(file: File): MediaInfo {
        val ext = file.extension.lowercase(Locale.US)
        val isImage = ext in setOf("jpg", "jpeg", "png", "webp", "heic", "bmp")
        var width = 0
        var height = 0
        var fps = 30.0
        var durationMs = 0L
        var videoCodec = ""
        var audioCodec = ""
        var colorPrimaries = ""
        var colorTrc = ""
        var colorSpace = ""

        try {
            val session = FFprobeKit.getMediaInformation(file.absolutePath)
            val props = session?.mediaInformation?.allProperties
            if (props != null) {
                val formatObj = props.optJSONObject("format")
                val durSec = formatObj?.optString("duration")?.toDoubleOrNull() ?: 0.0
                if (durSec > 0.0) {
                    durationMs = (durSec * 1000.0).roundToLong()
                }
                val streams = props.optJSONArray("streams")
                if (streams != null) {
                    for (i in 0 until streams.length()) {
                        val s = streams.optJSONObject(i) ?: continue
                        val codecType = s.optString("codec_type")
                        if (codecType == "video" && videoCodec.isEmpty()) {
                            videoCodec = s.optString("codec_name", "")
                            width = s.optInt("width", 0)
                            height = s.optInt("height", 0)
                            colorPrimaries = s.optString("color_primaries", "")
                            colorTrc = s.optString("color_transfer", "")
                            colorSpace = s.optString("color_space", "")
                            val rFrame = s.optString("avg_frame_rate", s.optString("r_frame_rate", "30/1"))
                            fps = parseRational(rFrame, 30.0)
                            if (durationMs <= 0L) {
                                val sDur = s.optString("duration").toDoubleOrNull() ?: 0.0
                                if (sDur > 0.0) durationMs = (sDur * 1000.0).roundToLong()
                            }
                        } else if (codecType == "audio" && audioCodec.isEmpty()) {
                            audioCodec = s.optString("codec_name", "")
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }

        val safeFps = if (fps in 1.0..240.0) fps else 30.0
        val frameCount = if (isImage) 1L else max(1L, ((durationMs / 1000.0) * safeFps).roundToLong())
        val sizeMb = file.length() / (1024.0 * 1024.0)

        return MediaInfo(
            path = file.absolutePath,
            fileName = file.name,
            isImage = isImage,
            width = width,
            height = height,
            fps = safeFps,
            durationMs = durationMs,
            frameCount = frameCount,
            videoCodec = videoCodec,
            audioCodec = audioCodec,
            colorPrimaries = colorPrimaries,
            colorTrc = colorTrc,
            colorSpace = colorSpace,
            fileSizeMb = sizeMb
        )
    }

    private fun parseRational(raw: String, fallback: Double): Double {
        return try {
            if (raw.contains('/')) {
                val parts = raw.split('/')
                val num = parts[0].toDouble()
                val den = parts[1].toDouble()
                if (den > 0.0 && num > 0.0) num / den else fallback
            } else {
                raw.toDoubleOrNull() ?: fallback
            }
        } catch (_: Throwable) {
            fallback
        }
    }

    fun loadMedia(info: MediaInfo) {
        currentMedia = info
        trimInMs = 0L
        trimOutMs = info.durationMs
        if (info.isImage) {
            releasePlayerOnly()
            return
        }
        pendingPath = info.path
        if (textureView.isAvailable && surface != null) {
            preparePlayer(info.path)
        }
    }

    private fun preparePlayer(path: String) {
        releasePlayerOnly()
        val s = surface ?: return
        try {
            val mp = MediaPlayer()
            mp.setDataSource(path)
            mp.setSurface(s)
            mp.isLooping = true
            mp.setOnVideoSizeChangedListener { _, w, h ->
                videoWidth = w
                videoHeight = h
                applyAspectFitTransform()
            }
            mp.setOnPreparedListener { player ->
                val dur = max(1L, currentMedia?.durationMs ?: player.duration.toLong())
                if (trimOutMs <= 0L) trimOutMs = dur
                videoWidth = player.videoWidth
                videoHeight = player.videoHeight
                applyAspectFitTransform()
                player.seekTo(0L, MediaPlayer.SEEK_CLOSEST)
                onTick(0L, dur, false)
            }
            mp.prepareAsync()
            mediaPlayer = mp
        } catch (_: Throwable) {
        }
    }

    fun applyAspectFitTransform() {
        val viewW = textureView.width.toFloat()
        val viewH = textureView.height.toFloat()
        if (viewW <= 0f || viewH <= 0f || videoWidth <= 0 || videoHeight <= 0) return

        val videoRatio = videoWidth.toFloat() / videoHeight.toFloat()
        val viewRatio = viewW / viewH
        var scaleX = 1f
        var scaleY = 1f
        if (videoRatio > viewRatio) {
            scaleY = viewRatio / videoRatio
        } else {
            scaleX = videoRatio / viewRatio
        }
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
        textureView.setTransform(matrix)
    }

    fun setPlayback(playing: Boolean) {
        val mp = mediaPlayer ?: return
        try {
            if (playing) {
                val pos = mp.currentPosition.toLong()
                if (pos < trimInMs || (trimOutMs > trimInMs && pos >= trimOutMs)) {
                    mp.seekTo(trimInMs, MediaPlayer.SEEK_CLOSEST)
                }
                mp.start()
                mainHandler.removeCallbacks(tickRunnable)
                mainHandler.post(tickRunnable)
            } else {
                if (mp.isPlaying) mp.pause()
                mainHandler.removeCallbacks(tickRunnable)
                val dur = max(1L, currentMedia?.durationMs ?: mp.duration.toLong())
                onTick(mp.currentPosition.toLong(), dur, false)
            }
        } catch (_: Throwable) {
        }
    }

    fun seekNormalized(norm: Double) {
        val mp = mediaPlayer ?: return
        val dur = max(1L, currentMedia?.durationMs ?: mp.duration.toLong())
        val targetMs = (min(1.0, max(0.0, norm)) * dur).roundToLong()
        try {
            mp.seekTo(targetMs, MediaPlayer.SEEK_CLOSEST)
            onTick(targetMs, dur, mp.isPlaying)
        } catch (_: Throwable) {
        }
    }

    fun stepFrame(delta: Int) {
        val mp = mediaPlayer ?: return
        val info = currentMedia ?: return
        try {
            if (mp.isPlaying) {
                mp.pause()
                mainHandler.removeCallbacks(tickRunnable)
            }
            val frameMs = (1000.0 / max(1.0, info.fps)).roundToInt().toLong()
            val dur = max(1L, info.durationMs)
            val targetMs = min(dur, max(0L, mp.currentPosition.toLong() + (delta * frameMs)))
            mp.seekTo(targetMs, MediaPlayer.SEEK_CLOSEST)
            onTick(targetMs, dur, false)
        } catch (_: Throwable) {
        }
    }

    fun setTrimPoints(inMs: Long, outMs: Long) {
        val dur = currentMedia?.durationMs ?: 0L
        trimInMs = max(0L, inMs)
        trimOutMs = if (outMs > trimInMs) min(dur, outMs) else dur
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(st)
        pendingPath?.let { preparePlayer(it) }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        applyAspectFitTransform()
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        releasePlayerOnly()
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    private fun releasePlayerOnly() {
        mainHandler.removeCallbacks(tickRunnable)
        try {
            mediaPlayer?.stop()
        } catch (_: Throwable) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Throwable) {
        }
        mediaPlayer = null
    }

    fun release() {
        releasePlayerOnly()
        surface?.release()
        surface = null
    }
}
