package com.example.avsync

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.app.DownloadManager
import android.net.Uri
import android.os.Environment
import android.widget.ArrayAdapter
import android.widget.Spinner
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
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
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    companion object {
        private const val MIN = -20000
        private const val MAX = 5000
        private const val PREFS = "avsync"
        private const val KEY_VALUE = "value"
        private const val KEY_PANEL = "panel_visible"
        private const val KEY_SERVICE_URL = "service_url"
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
    private lateinit var serviceUrlInput: EditText
    private lateinit var qualitySpinner: Spinner
    private lateinit var extractStatus: TextView
    private lateinit var extractButton: Button
    private lateinit var downloadButton: Button
    private lateinit var playExtractedButton: Button
    private var extractedFormats: List<VideoFormat> = emptyList()

    private data class VideoFormat(
        val formatId: String,
        val height: Int,
        val ext: String,
        val directUrl: String
    ) {
        override fun toString(): String = "${height}p · ${ext.uppercase()}"
    }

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
        serviceUrlInput = findViewById(R.id.serviceUrlInput)
        serviceUrlInput.setText(prefs.getString(KEY_SERVICE_URL, "http://10.0.2.2:8000"))
        qualitySpinner = findViewById(R.id.qualitySpinner)
        extractStatus = findViewById(R.id.extractStatus)
        extractButton = findViewById(R.id.extractButton)
        downloadButton = findViewById(R.id.downloadButton)
        playExtractedButton = findViewById(R.id.playExtractedButton)
        seek = findViewById(R.id.seek)
        valueText = findViewById(R.id.valueText)
        modeText = findViewById(R.id.modeText)
        panel = findViewById(R.id.panel)
        toggleButton = findViewById(R.id.toggleButton)
        splash = findViewById(R.id.splash)
        showSplash(savedInstanceState == null)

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
        prefs.edit().putString(KEY_SERVICE_URL, serviceUrlInput.text.toString().trim()).apply()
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
        extractButton.setOnClickListener { extractVideoFormats() }
        downloadButton.setOnClickListener { downloadSelectedFormat() }
        playExtractedButton.setOnClickListener { playSelectedFormat() }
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

    /* ---------------- استخراج وتشغيل وتنزيل الفيديو ---------------- */

    private fun normalizedServiceUrl(): String {
        return serviceUrlInput.text.toString().trim().trimEnd('/')
    }

    private fun encoded(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun currentVideoUrl(): String {
        return urlInput.text.toString().trim()
    }

    private fun extractVideoFormats() {
        val videoUrl = currentVideoUrl()
        val service = normalizedServiceUrl()
        if (videoUrl.isBlank()) {
            Toast.makeText(this, "الصق رابط الفيديو أولاً", Toast.LENGTH_SHORT).show()
            return
        }
        if (service.isBlank()) {
            Toast.makeText(this, "أدخل عنوان خدمة الاستخراج", Toast.LENGTH_SHORT).show()
            return
        }
        extractButton.isEnabled = false
        extractStatus.text = "جارٍ فحص الرابط واستخراج الجودات..."
        Thread {
            try {
                val connection = URL("$service/extract?url=${encoded(videoUrl)}")
                    .openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                val code = connection.responseCode
                val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                    .bufferedReader().use { it.readText() }
                connection.disconnect()
                if (code !in 200..299) {
                    val message = try { JSONObject(body).optString("detail", "تعذر استخراج الفيديو") }
                    catch (_: Exception) { "تعذر استخراج الفيديو ($code)" }
                    throw IllegalStateException(message)
                }
                val json = JSONObject(body)
                val array = json.getJSONArray("formats")
                val formats = ArrayList<VideoFormat>()
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    formats.add(VideoFormat(
                        item.getString("format_id"),
                        item.optInt("height"),
                        item.optString("ext", "mp4"),
                        item.getString("url")
                    ))
                }
                runOnUiThread {
                    extractedFormats = formats.sortedByDescending { it.height }
                    val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, extractedFormats)
                    adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                    qualitySpinner.adapter = adapter
                    extractStatus.text = if (formats.isEmpty()) "لم يتم العثور على جودات قابلة للتشغيل" else "تم العثور على ${formats.size} جودة. اختر الجودة المناسبة."
                }
            } catch (e: Exception) {
                runOnUiThread {
                    extractedFormats = emptyList()
                    extractStatus.text = e.message ?: "فشل استخراج الرابط"
                    Toast.makeText(this, extractStatus.text, Toast.LENGTH_LONG).show()
                }
            } finally {
                runOnUiThread { extractButton.isEnabled = true }
            }
        }.start()
    }

    private fun selectedFormat(): VideoFormat? {
        if (extractedFormats.isEmpty() || qualitySpinner.selectedItemPosition !in extractedFormats.indices) {
            Toast.makeText(this, "استخرج الجودات أولاً", Toast.LENGTH_SHORT).show()
            return null
        }
        return extractedFormats[qualitySpinner.selectedItemPosition]
    }

    private fun playSelectedFormat() {
        val format = selectedFormat() ?: return
        // هذه روابط بصوت وصورة معاً (muxed)، ويمكن تشغيلها مباشرة في WebView.
        webView.loadUrl(format.directUrl)
    }

    private fun downloadSelectedFormat() {
        val format = selectedFormat() ?: return
        val service = normalizedServiceUrl()
        val videoUrl = currentVideoUrl()
        if (service.isBlank() || videoUrl.isBlank()) return
        try {
            val endpoint = "$service/download?url=${encoded(videoUrl)}&height=${format.height}"
            val request = DownloadManager.Request(Uri.parse(endpoint))
                .setTitle("AV Sync Player - ${format.height}p")
                .setDescription("جارٍ تجهيز فيديو MP4")
                .setMimeType("video/mp4")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "AVSync_${System.currentTimeMillis()}_${format.height}p.mp4")
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            extractStatus.text = "بدأ التنزيل. سيظهر إشعار عند اكتمال ملف MP4."
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: "تعذر بدء التنزيل", Toast.LENGTH_LONG).show()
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
