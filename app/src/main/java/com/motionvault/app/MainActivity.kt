package com.motionvault.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: FrameLayout
    private lateinit var mediaSurfaceContainer: FrameLayout
    private lateinit var glPreviewTexture: TextureView
    private lateinit var imagePreviewView: ImageView
    private lateinit var webView: WebView
    private lateinit var mediaEngine: MediaEngine
    private lateinit var bridge: MotionBridge

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var lastPickedTab: String = "cutout"

    private val openDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        handlePickedMediaUri(uri)
    }

    private val notificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        notifyPermissionStatus()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        MotionStorage.ensureFolders()
        MotionStorage.cleanTempFolder()

        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#070A10"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Container positioned dynamically behind #viewport-stage for zero-copy 60fps playback
        mediaSurfaceContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(1, 1)
        }

        glPreviewTexture = TextureView(this).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        imagePreviewView = ImageView(this).apply {
            visibility = View.GONE
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        mediaSurfaceContainer.addView(glPreviewTexture)
        mediaSurfaceContainer.addView(imagePreviewView)
        rootContainer.addView(mediaSurfaceContainer)

        webView = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootContainer.addView(webView)
        setContentView(rootContainer)

        // Prevent status bar & gesture navigation overlap
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(sysBars.left, sysBars.top, sysBars.right, sysBars.bottom)
            insets
        }

        mediaEngine = MediaEngine(glPreviewTexture) { currentMs, durationMs, isPlaying ->
            runOnUiThread {
                callJs("window.onPlaybackTick && window.onPlaybackTick($currentMs, $durationMs, $isPlaying)")
            }
        }

        bridge = MotionBridge(this, mediaEngine)
        applyRootThemeColor(bridge.getTheme())

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            allowFileAccess = false
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
        }

        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                return assetLoader.shouldInterceptRequest(request.url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                notifyPermissionStatus()
                val queueJson = MotionStorage.readQueue(this@MainActivity).toString()
                dispatchQueueToJs(queueJson)
            }
        }

        webView.addJavascriptInterface(bridge, "MotionBridge")
        webView.loadUrl("https://appassets.androidplatform.net/assets/ui/index.html")

        MotionRenderService.onQueueChangedListener = { queueJson ->
            runOnUiThread { dispatchQueueToJs(queueJson) }
        }
        MotionRenderService.onExitRequestedListener = {
            runOnUiThread { finishAffinity() }
        }

        requestNotificationPermissionIfNeeded()
        try {
            MotionRenderService.startSession(this)
        } catch (_: Throwable) {
        }
    }


    fun applyRootThemeColor(theme: String) {
        val colorHex = when (theme) {
            "oled" -> "#000000"
            "light" -> "#FFFFFF"
            else -> "#070A10"
        }
        runOnUiThread {
            rootContainer.setBackgroundColor(Color.parseColor(colorHex))
        }
    }

    override fun onResume() {
        super.onResume()
        MotionStorage.ensureFolders()
        notifyPermissionStatus()
    }

    fun launchMediaPicker(tab: String) {
        lastPickedTab = tab
        val mimeTypes = if (tab == "cutout") {
            arrayOf("video/*", "image/*")
        } else {
            arrayOf("video/*")
        }
        runOnUiThread {
            openDocumentLauncher.launch(mimeTypes)
        }
    }

    private fun handlePickedMediaUri(uri: Uri) {
        ioExecutor.execute {
            val staged = MotionStorage.stagePickedUri(this, uri) ?: return@execute
            val info = mediaEngine.probeMedia(staged)
            runOnUiThread {
                mediaEngine.loadMedia(info)
                if (info.isImage) {
                    glPreviewTexture.visibility = View.GONE
                    imagePreviewView.visibility = View.VISIBLE
                    try {
                        val bmp = BitmapFactory.decodeFile(info.path)
                        imagePreviewView.setImageBitmap(bmp)
                    } catch (_: Throwable) {
                    }
                } else {
                    imagePreviewView.visibility = View.GONE
                    glPreviewTexture.visibility = View.VISIBLE
                }
                val jsonQuoted = JSONObject.quote(info.toJson().toString())
                callJs("window.onMediaLoaded && window.onMediaLoaded(JSON.parse($jsonQuoted))")
            }
        }
    }

    fun updateNativeViewportRect(leftCss: Float, topCss: Float, widthCss: Float, heightCss: Float, visible: Boolean) {
        runOnUiThread {
            val hasMedia = mediaEngine.getCurrentMedia() != null
            if (!visible || !hasMedia || widthCss <= 2f || heightCss <= 2f) {
                mediaSurfaceContainer.visibility = View.GONE
                return@runOnUiThread
            }
            val density = resources.displayMetrics.density
            val lp = FrameLayout.LayoutParams(
                (widthCss * density).toInt().coerceAtLeast(1),
                (heightCss * density).toInt().coerceAtLeast(1)
            )
            lp.leftMargin = (leftCss * density).toInt()
            lp.topMargin = (topCss * density).toInt()
            mediaSurfaceContainer.layoutParams = lp
            mediaSurfaceContainer.visibility = View.VISIBLE
            mediaEngine.applyAspectFitTransform()
        }
    }

    fun requestAllFilesAccess() {
        runOnUiThread {
            if (!Environment.isExternalStorageManager()) {
                try {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } catch (_: Throwable) {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            } else {
                notifyPermissionStatus()
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun getPermissionStatusJson(): String {
        val allFiles = Environment.isExternalStorageManager()
        val notifs = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        return JSONObject()
            .put("allFiles", allFiles)
            .put("notifications", notifs)
            .toString()
    }

    private fun notifyPermissionStatus() {
        val quoted = JSONObject.quote(getPermissionStatusJson())
        callJs("window.onPermissionUpdated && window.onPermissionUpdated(JSON.parse($quoted))")
    }

    fun dispatchQueueToJs(queueJson: String) {
        val quoted = JSONObject.quote(queueJson)
        callJs("window.onQueueUpdated && window.onQueueUpdated(JSON.parse($quoted))")
    }

    private fun callJs(script: String) {
        try {
            webView.evaluateJavascript(script, null)
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        MotionRenderService.onQueueChangedListener = null
        MotionRenderService.onExitRequestedListener = null
        mediaEngine.release()
        ioExecutor.shutdownNow()
        webView.removeJavascriptInterface("MotionBridge")
        webView.destroy()
        super.onDestroy()
    }
}
