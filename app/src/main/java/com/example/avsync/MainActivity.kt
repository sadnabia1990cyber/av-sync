package com.example.avsync

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.ffmpeg.FFmpeg
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        private const val MIN = -20000
        private const val MAX = 5000
        private const val PREFS = "avsync"
        private const val KEY_VALUE = "value"
        private const val KEY_PANEL = "panel_visible"
        private const val SPLASH_MS = 5000L
    }

    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var urlInput: EditText
    private lateinit var seek: SeekBar
    private lateinit var valueText: TextView
    private lateinit var modeText: TextView
    private lateinit var panel: View
    private lateinit var toggleButton: Button
    private lateinit var splash: View
    private lateinit var prefs: SharedPreferences
    private lateinit var jsSource: String
    private lateinit var qualitySpinner: Spinner
    private lateinit var downloadStatus: TextView
    private lateinit var downloadButton: Button
    private lateinit var playButton: Button
    @Volatile private var engineReady = false
    @Volatile private var downloadRunning = false

    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null

    // موجب = تأخير الصوت | سالب = تأخير الصورة
    private var value = 0

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        value = prefs.getInt(KEY_VALUE, 0).coerceIn(MIN, MAX)
        jsSource = assets.open("avsync.js").bufferedReader().use { it.readText() }

        root = findViewById(R.id.root)
        webView = findViewById(R.id.webView)
        urlInput = findViewById(R.id.urlInput)
        seek = findViewById(R.id.seek)
        valueText = findViewById(R.id.valueText)
        modeText = findViewById(R.id.modeText)
        panel = findViewById(R.id.panel)
        toggleButton = findViewById(R.id.toggleButton)
        splash = findViewById(R.id.splash)
        qualitySpinner = findViewById(R.id.qualitySpinner)
        downloadStatus = findViewById(R.id.downloadStatus)
        downloadButton = findViewById(R.id.downloadButton)
        playButton = findViewById(R.id.playButton)
        showSplash(savedInstanceState == null)
        initializeDownloadEngine()

        setupWebView()
        setupControls()
        renderValue()
        setPanelVisible(prefs.getBoolean(KEY_PANEL, true))
        toggleButton.setOnClickListener {
            setPanelVisible(panel.visibility != View.VISIBLE)
        }

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        } else {
            handleIntent(intent)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> hideCustomView()
                    webView.canGoBack() -> webView.goBack()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    /* ---------------- الروابط ---------------- */

    private fun handleIntent(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return
        val url = Regex("https?://\\S+").find(text)?.value ?: return
        urlInput.setText(url)
        webView.loadUrl(url)
    }

    // يلصق الرابط من الحافظة ويشغله على طول
    private fun pasteAndGo() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        val url = Regex("https?://\\S+").find(text)?.value
        if (url == null) {
            Toast.makeText(this, R.string.no_link, Toast.LENGTH_SHORT).show()
            return
        }
        urlInput.setText(url)
        webView.loadUrl(url)
    }

    private fun loadFromInput() {
        var url = urlInput.text.toString().trim()
        if (url.isEmpty()) return
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
        webView.loadUrl(url)
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(urlInput.windowToken, 0)
    }

    /* ---------------- WebView ---------------- */

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView, request: WebResourceRequest
            ): Boolean {
                val scheme = request.url.scheme ?: return true
                // نمنع فتح تطبيقات تانية (fb://, intent://...)
                return scheme != "http" && scheme != "https"
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                injectScript()
            }

            override fun onPageFinished(view: WebView, url: String?) {
                injectScript()
                if (!urlInput.hasFocus() && url != null) urlInput.setText(url)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            // زر ملء الشاشة للفيديو
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                customView = view
                customCallback = callback
                root.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }

            override fun onHideCustomView() {
                hideCustomView()
            }
        }
    }

    private fun hideCustomView() {
        customView?.let { root.removeView(it) }
        customView = null
        customCallback?.onCustomViewHidden()
        customCallback = null
    }

    private fun injectScript() {
        webView.evaluateJavascript(jsSource, null)
        applyValueToPage()
    }

    private fun applyValueToPage() {
        webView.evaluateJavascript(
            "window.__avSetValue && window.__avSetValue($value);", null
        )
    }

    /* ---------------- التحكم ---------------- */

    private fun setupControls() {
        findViewById<Button>(R.id.goButton).setOnClickListener { loadFromInput() }
        findViewById<Button>(R.id.pasteButton).setOnClickListener { pasteAndGo() }
        downloadButton.setOnClickListener { startLocalDownload(playAfterDownload = false) }
        playButton.setOnClickListener { startStreamPlayback() }
        urlInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                loadFromInput()
                true
            } else false
        }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) setValue(progress + MIN)
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })

        findViewById<Button>(R.id.m500).setOnClickListener { setValue(value - 500) }
        findViewById<Button>(R.id.m100).setOnClickListener { setValue(value - 100) }
        findViewById<Button>(R.id.p100).setOnClickListener { setValue(value + 100) }
        findViewById<Button>(R.id.p500).setOnClickListener { setValue(value + 500) }
        findViewById<Button>(R.id.m5000).setOnClickListener { setValue(value - 5000) }
        findViewById<Button>(R.id.m1000).setOnClickListener { setValue(value - 1000) }
        findViewById<Button>(R.id.p1000).setOnClickListener { setValue(value + 1000) }
        findViewById<Button>(R.id.p5000).setOnClickListener { setValue(value + 5000) }
        findViewById<Button>(R.id.resetButton).setOnClickListener { setValue(0) }
    }

    /* ---------------- التنزيل المحلي بدون سيرفر ---------------- */

    private fun initializeDownloadEngine() {
        downloadStatus.setText(R.string.engine_starting)
        Thread {
            try {
                YoutubeDL.getInstance().init(applicationContext)
                FFmpeg.getInstance().init(applicationContext)
                engineReady = true
                runOnUiThread { downloadStatus.setText(R.string.engine_ready) }
            } catch (e: Exception) {
                engineReady = false
                runOnUiThread {
                    downloadStatus.text = getString(R.string.download_error, e.localizedMessage ?: "تهيئة المحرك")
                }
            }
        }.start()
    }

    /* ---------------- تشغيل مباشر داخل التطبيق بدون تنزيل ---------------- */

    private fun startStreamPlayback() {
        val sourceUrl = urlInput.text.toString().trim()
        if (!sourceUrl.startsWith("https://") && !sourceUrl.startsWith("http://")) {
            Toast.makeText(this, R.string.no_link, Toast.LENGTH_SHORT).show()
            return
        }
        if (!engineReady) {
            Toast.makeText(this, R.string.engine_starting, Toast.LENGTH_SHORT).show()
            return
        }
        if (downloadRunning) return

        val maxHeight = when (qualitySpinner.selectedItemPosition) {
            0 -> 360
            1 -> 480
            2 -> 720
            3 -> 1080
            else -> 0
        }
        downloadRunning = true
        playButton.isEnabled = false
        downloadButton.isEnabled = false
        downloadStatus.setText(R.string.stream_extracting)

        Thread {
            try {
                val request = YoutubeDLRequest(sourceUrl)
                val format = if (maxHeight > 0) {
                    "best[ext=mp4][height<=${maxHeight}]/best[height<=${maxHeight}]/best[ext=mp4]/best"
                } else {
                    "best[ext=mp4]/best"
                }
                request.addOption("--no-playlist")
                request.addOption("--no-warnings")
                request.addOption("--get-url")
                request.addOption("-f", format)

                val response = YoutubeDL.getInstance().execute(request) { _, _, _ -> }
                val streamUrls = response.out.lineSequence()
                    .map { it.trim() }
                    .filter { it.startsWith("https://") || it.startsWith("http://") }
                    .toList()
                val streamUrl = streamUrls.firstOrNull()
                    ?: throw IllegalStateException("لم يتم العثور على رابط بث مباشر لهذا الفيديو")
                if (streamUrls.size > 1) {
                    throw IllegalStateException("المصدر يعيد مساري صوت وصورة منفصلين؛ جرّب جودة أخرى أو رابطًا آخر")
                }

                runOnUiThread {
                    // إظهار رابط البث المستخرج للمستخدم، دون حفظ ملف على الجهاز.
                    urlInput.setText(streamUrl)
                    downloadStatus.setText(R.string.stream_ready)
                    playDirectStreamInWebView(streamUrl)
                }
            } catch (e: Exception) {
                val message = e.localizedMessage ?: "الرابط غير مدعوم أو يتطلب تسجيل دخول"
                runOnUiThread {
                    downloadStatus.text = getString(R.string.download_error, message)
                }
            } finally {
                downloadRunning = false
                runOnUiThread {
                    playButton.isEnabled = true
                    downloadButton.isEnabled = true
                }
            }
        }.start()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun playDirectStreamInWebView(streamUrl: String) {
        val safeUrl = streamUrl
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
        val html = """
            <!doctype html>
            <html lang="ar">
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1">
              <meta charset="utf-8">
              <style>
                html,body{margin:0;width:100%;height:100%;background:#000;color:#fff}
                body{display:flex;align-items:center;justify-content:center}
                video{width:100%;height:100%;max-height:100%;background:#000;object-fit:contain}
              </style>
            </head>
            <body>
              <video controls autoplay playsinline webkit-playsinline>
                <source src="$safeUrl">
                متصفح جهازك لا يدعم تشغيل هذا الفيديو.
              </video>
            </body>
            </html>
        """.trimIndent()
        webView.loadDataWithBaseURL(streamUrl, html, "text/html", "UTF-8", null)
    }

    private fun startLocalDownload(playAfterDownload: Boolean) {
        val url = urlInput.text.toString().trim()
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            Toast.makeText(this, R.string.no_link, Toast.LENGTH_SHORT).show()
            return
        }
        if (!engineReady) {
            Toast.makeText(this, R.string.engine_starting, Toast.LENGTH_SHORT).show()
            return
        }
        if (downloadRunning) return

        val maxHeight = when (qualitySpinner.selectedItemPosition) {
            0 -> 360
            1 -> 480
            2 -> 720
            3 -> 1080
            else -> 0
        }
        val baseDir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)
        if (baseDir == null) {
            downloadStatus.setText(R.string.download_no_storage)
            return
        }
        val outputDir = File(baseDir, "AVSync_${System.currentTimeMillis()}")
        if (!outputDir.mkdirs() && !outputDir.isDirectory) {
            downloadStatus.setText(R.string.download_no_storage)
            return
        }

        downloadRunning = true
        downloadButton.isEnabled = false
        playButton.isEnabled = false
        downloadStatus.setText(if (playAfterDownload) R.string.download_starting_play else R.string.download_starting)
        Thread {
            try {
                val request = YoutubeDLRequest(url)
                val format = if (maxHeight > 0) {
                    "bestvideo[height<=${maxHeight}]+bestaudio/best[height<=${maxHeight}]/best"
                } else {
                    "bestvideo+bestaudio/best"
                }
                request.addOption("--no-playlist")
                request.addOption("-f", format)
                request.addOption("--merge-output-format", "mp4")
                // إعادة ترميز الناتج لضمان أن الملف النهائي MP4 حتى لو كان المصدر WebM.
                request.addOption("--recode-video", "mp4")
                request.addOption("-o", File(outputDir, "video.%(ext)s").absolutePath)
                val response = YoutubeDL.getInstance().execute(request) { progress, _, _ ->
                    val percent = progress.toInt().coerceIn(0, 100)
                    runOnUiThread {
                        downloadStatus.text = getString(R.string.download_progress, percent)
                    }
                }

                val mp4File = outputDir.listFiles()
                    ?.filter { it.isFile && it.extension.equals("mp4", ignoreCase = true) }
                    ?.maxByOrNull { it.lastModified() }

                if (mp4File == null || !mp4File.exists() || mp4File.length() == 0L) {
                    throw IllegalStateException(getString(R.string.play_not_found) + " — " + response.out.take(300))
                }

                runOnUiThread {
                    downloadStatus.text = getString(R.string.download_done, mp4File.name)
                    if (playAfterDownload) playMp4File(mp4File)
                }
            } catch (e: Exception) {
                val message = e.localizedMessage ?: "رابط غير مدعوم أو فيديو غير متاح للعامة"
                runOnUiThread {
                    downloadStatus.text = getString(R.string.download_error, message)
                }
            } finally {
                downloadRunning = false
                runOnUiThread {
                    downloadButton.isEnabled = true
                    playButton.isEnabled = true
                }
            }
        }.start()
    }

    private fun playMp4File(file: File) {
        try {
            val uri: Uri = FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "video/mp4")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, getString(R.string.play_with)))
        } catch (e: android.content.ActivityNotFoundException) {
            Toast.makeText(this, R.string.play_no_app, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            downloadStatus.text = getString(R.string.download_error, e.localizedMessage ?: "تعذر فتح الفيديو")
        }
    }

    // شاشة "تم صنع التطبيق بواسطة..." لمدة 5 ثواني عند فتح التطبيق
    private fun showSplash(show: Boolean) {
        if (!show) {
            splash.visibility = View.GONE
            return
        }
        splash.postDelayed({
            splash.animate().alpha(0f).setDuration(400).withEndAction {
                splash.visibility = View.GONE
            }.start()
        }, SPLASH_MS)
    }

    private fun setPanelVisible(visible: Boolean) {
        panel.visibility = if (visible) View.VISIBLE else View.GONE
        toggleButton.setText(if (visible) R.string.hide_panel else R.string.show_panel)
        prefs.edit().putBoolean(KEY_PANEL, visible).apply()
    }

    private fun setValue(v: Int) {
        // تقريب لأقرب 50ms
        value = ((v / 50.0).let { Math.round(it) } * 50).toInt().coerceIn(MIN, MAX)
        prefs.edit().putInt(KEY_VALUE, value).apply()
        renderValue()
        applyValueToPage()
    }

    private fun renderValue() {
        seek.progress = value - MIN
        valueText.text = (if (value > 0) "+$value" else "$value") + " ms"
        modeText.setText(
            when {
                value > 0 -> R.string.mode_audio
                value < 0 -> R.string.mode_video
                else -> R.string.mode_none
            }
        )
    }
}
