package com.example.avsync

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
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
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.core.content.FileProvider
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.ffmpeg.FFmpeg
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    companion object {
        private const val MIN = -20000
        private const val MAX = 5000
        private const val PREFS = "avsync"
        private const val KEY_VALUE = "value"
        private const val KEY_PANEL = "panel_visible"
        private const val KEY_TOP = "top_visible"
        private const val KEY_BG = "theme_bg"
        private const val KEY_ACCENT = "theme_accent"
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
    private lateinit var refreshButton: Button
    private lateinit var topBar: View
    private lateinit var hideTopButton: Button
    private lateinit var showTopButton: View
    @Volatile private var engineReady = false
    @Volatile private var downloadRunning = false

    // الجودات المتاحة للرابط الحالي (بأحجامها وروابطها الفعلية)
    private var qualityOptions: List<QualityOption> = emptyList()
    // الرابط الأصلي اللي اتجابت له الجودات
    private var formatsSource: String = ""
    // الرابط الأصلي للفيديو (مش رابط البث المستخرج)
    private var sourceUrl: String = ""
    // رابط البث اللي اتكتب في الخانة بعد التشغيل
    private var streamShown: String = ""
    // رابط اتطلب قبل ما المحرك يجهز
    private var pendingFetchUrl: String? = null

    private lateinit var colors: ThemeColors
    private var currentLabels: List<String> = emptyList()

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
        colors = ThemeColors.from(
            prefs.getInt(KEY_BG, ThemeColors.DEFAULT_BG),
            prefs.getInt(KEY_ACCENT, ThemeColors.DEFAULT_ACCENT)
        )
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
        refreshButton = findViewById(R.id.refreshButton)
        topBar = findViewById(R.id.topBar)
        hideTopButton = findViewById(R.id.hideTopButton)
        showTopButton = findViewById(R.id.showTopButton)
        showSplash(savedInstanceState == null)
        initializeDownloadEngine()

        setupWebView()
        setupControls()
        renderValue()
        setPanelVisible(prefs.getBoolean(KEY_PANEL, true))
        setTopVisible(prefs.getBoolean(KEY_TOP, true))
        showQualityPlaceholder()
        hideTopButton.setOnClickListener { setTopVisible(false) }
        showTopButton.setOnClickListener { setTopVisible(true) }
        findViewById<View>(R.id.themeButton).setOnClickListener { showThemeDialog() }
        applyTheme()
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
        sourceUrl = url
        webView.loadUrl(url)
        fetchFormats(url)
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
        sourceUrl = url
        webView.loadUrl(url)
        fetchFormats(url)
    }

    private fun loadFromInput() {
        var url = urlInput.text.toString().trim()
        if (url.isEmpty()) return
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
        sourceUrl = url
        webView.loadUrl(url)
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(urlInput.windowToken, 0)
        fetchFormats(url)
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
                if (!urlInput.hasFocus() && url != null &&
                    url != streamShown && !url.startsWith("data:") && url != "about:blank"
                ) {
                    urlInput.setText(url)
                    sourceUrl = url
                }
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
        refreshButton.setOnClickListener {
            val src = currentSource()
            if (src.startsWith("http://") || src.startsWith("https://")) fetchFormats(src, force = true)
            else Toast.makeText(this, R.string.no_link, Toast.LENGTH_SHORT).show()
        }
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
                runOnUiThread {
                    downloadStatus.setText(R.string.engine_ready)
                    pendingFetchUrl?.let { pendingFetchUrl = null; fetchFormats(it) }
                }
            } catch (e: Exception) {
                engineReady = false
                runOnUiThread {
                    downloadStatus.text = getString(R.string.download_error, e.localizedMessage ?: "تهيئة المحرك")
                }
            }
        }.start()
    }

    /* ---------------- المظهر والألوان ---------------- */

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Int): Float = v * resources.displayMetrics.density

    private fun applyColors(bg: Int, accent: Int) {
        colors = ThemeColors.from(bg, accent)
        prefs.edit().putInt(KEY_BG, colors.bg).putInt(KEY_ACCENT, colors.accent).apply()
        applyTheme()
    }

    private fun applyTheme() {
        val c = colors
        val pill = dpf(24)
        val rip = ColorUtils.setAlphaComponent(c.accent, 70)

        window.statusBarColor = c.bg
        window.navigationBarColor = c.bg
        val ctl = WindowCompat.getInsetsController(window, window.decorView)
        ctl.isAppearanceLightStatusBars = !c.dark
        ctl.isAppearanceLightNavigationBars = !c.dark

        findViewById<View>(R.id.content).setBackgroundColor(c.bg)

        val r = dpf(22)
        topBar.background = GradientDrawable().apply {
            setColor(c.surface)
            cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
        }
        panel.background = GradientDrawable().apply {
            setColor(c.surface)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }

        fun fill(v: TextView, bg: Int, fg: Int) {
            v.background = rippleOf(shapeOf(bg, pill), rip)
            v.setTextColor(fg)
        }
        fun outline(v: TextView, stroke: Int, fg: Int) {
            v.background = rippleOf(shapeOf(Color.TRANSPARENT, pill, stroke, dp(2)), rip)
            v.setTextColor(fg)
        }
        fun flat(v: TextView, fg: Int) {
            v.background = rippleOf(shapeOf(Color.TRANSPARENT, pill), rip)
            v.setTextColor(fg)
        }

        urlInput.background = shapeOf(c.chip, pill)
        urlInput.setTextColor(c.text)
        urlInput.setHintTextColor(c.muted)
        fill(findViewById(R.id.pasteButton), c.chip, c.accent)
        fill(findViewById(R.id.goButton), c.accent, c.onAccent)

        findViewById<View>(R.id.qualityBox).background = shapeOf(c.chip, pill)
        findViewById<TextView>(R.id.qualityArrow).setTextColor(c.muted)
        qualitySpinner.setPopupBackgroundDrawable(shapeOf(c.surface, dpf(14), c.chip, dp(1)))
        fill(refreshButton, c.chip, c.accent)

        fill(playButton, c.accent, c.onAccent)
        outline(downloadButton, c.accent, c.accent)
        downloadStatus.setTextColor(c.muted)

        flat(findViewById(R.id.themeButton), c.muted)
        flat(hideTopButton, c.muted)
        toggleButton.background = rippleOf(shapeOf(c.surface, 0f), rip)
        toggleButton.setTextColor(c.muted)

        valueText.setTextColor(c.text)
        modeText.setTextColor(c.muted)
        seek.progressTintList = ColorStateList.valueOf(c.accent)
        seek.thumbTintList = ColorStateList.valueOf(c.accent)
        seek.progressBackgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(c.muted, 110))
        for (id in listOf(R.id.m500, R.id.m100, R.id.p100, R.id.p500, R.id.m5000, R.id.m1000, R.id.p1000, R.id.p5000)) {
            fill(findViewById(id), c.chip, c.accent)
        }
        outline(findViewById(R.id.resetButton), ColorUtils.setAlphaComponent(c.muted, 140), c.muted)

        showTopButton.background = shapeOf(ColorUtils.setAlphaComponent(c.accent, 0xE0), 1000f)
        (showTopButton as TextView).setTextColor(c.onAccent)

        // إعادة بناء قايمة الجودات بألوانها الجديدة مع الحفاظ على الاختيار
        val sel = qualitySpinner.selectedItemPosition
        if (currentLabels.isNotEmpty()) {
            setSpinnerItems(currentLabels)
            if (sel in currentLabels.indices) qualitySpinner.setSelection(sel)
        }
    }

    private fun hexOf(color: Int): String = String.format(Locale.US, "#%06X", color and 0xFFFFFF)

    private fun parseHex(raw: String): Int? = try {
        val t = raw.trim()
        Color.parseColor(if (t.startsWith("#")) t else "#$t") or 0xFF000000.toInt()
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun swatchRow(list: List<Int>, selected: Int, onPick: (Int) -> Unit): View {
        val c = colors
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (color in list) {
            val isSel = (color or 0xFF000000.toInt()) == selected
            val sw = View(this)
            sw.layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(10) }
            sw.background = if (isSel) shapeOf(color, 1000f, c.text, dp(3))
            else shapeOf(color, 1000f, ColorUtils.setAlphaComponent(c.muted, 120), dp(1))
            sw.setOnClickListener { onPick(color) }
            row.addView(sw)
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun showThemeDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(12))
        }
        val dialog = AlertDialog.Builder(this).setView(box).create()
        renderThemeDialog(box, dialog)
        dialog.show()
    }

    private fun renderThemeDialog(box: LinearLayout, dialog: AlertDialog) {
        val c = colors
        box.removeAllViews()
        dialog.window?.setBackgroundDrawable(shapeOf(c.surface, dpf(24)))

        fun label(t: String) = TextView(this).apply {
            text = t
            setTextColor(c.muted)
            textSize = 12f
            setPadding(0, dp(14), 0, dp(8))
        }
        fun hexField(color: Int, hint: String) = EditText(this).apply {
            setText(hexOf(color))
            this.hint = hint
            setTextColor(c.text)
            setHintTextColor(c.muted)
            textSize = 13f
            maxLines = 1
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = shapeOf(c.chip, dpf(20))
            setPadding(dp(14), 0, dp(14), 0)
        }
        fun button(text: String, filled: Boolean, onClick: () -> Unit) = Button(this).apply {
            this.text = text
            isAllCaps = false
            stateListAnimator = null
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            textSize = 14f
            if (filled) {
                background = shapeOf(c.accent, dpf(22))
                setTextColor(c.onAccent)
            } else {
                background = shapeOf(Color.TRANSPARENT, dpf(22), ColorUtils.setAlphaComponent(c.muted, 140), dp(1))
                setTextColor(c.text)
            }
            setOnClickListener { onClick() }
        }

        box.addView(TextView(this).apply {
            setText(R.string.theme_title)
            setTextColor(c.text)
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
        })

        box.addView(label(getString(R.string.theme_accent)))
        box.addView(swatchRow(Palette.accents, c.accent) {
            applyColors(c.bg, it)
            renderThemeDialog(box, dialog)
        })

        box.addView(label(getString(R.string.theme_background)))
        box.addView(swatchRow(Palette.backgrounds, c.bg) {
            applyColors(it, c.accent)
            renderThemeDialog(box, dialog)
        })

        box.addView(label(getString(R.string.theme_custom)))
        val accentHex = hexField(c.accent, "#7C5CFF")
        val bgHex = hexField(c.bg, "#0F0F14")
        val hexRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        hexRow.addView(accentHex, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
        hexRow.addView(bgHex, LinearLayout.LayoutParams(0, dp(42), 1f))
        box.addView(hexRow)

        val applyBtn = button(getString(R.string.theme_apply), true) {
            val a = parseHex(accentHex.text.toString())
            val b = parseHex(bgHex.text.toString())
            if (a == null || b == null) {
                Toast.makeText(this, R.string.theme_bad_hex, Toast.LENGTH_SHORT).show()
            } else {
                applyColors(b, a)
                renderThemeDialog(box, dialog)
            }
        }
        box.addView(applyBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(44)
        ).apply { topMargin = dp(12) })

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bottom.addView(button(getString(R.string.theme_reset), false) {
            applyColors(ThemeColors.DEFAULT_BG, ThemeColors.DEFAULT_ACCENT)
            renderThemeDialog(box, dialog)
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        bottom.addView(button(getString(R.string.theme_done), false) { dialog.dismiss() },
            LinearLayout.LayoutParams(0, dp(44), 1f))
        box.addView(bottom, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
    }

    /* ---------------- الجودات والأحجام ---------------- */

    // الرابط الأصلي الحقيقي (لو الخانة فيها رابط البث المستخرج نرجع للأصلي)
    private fun currentSource(): String {
        val t = urlInput.text.toString().trim()
        return if (t.isNotEmpty() && t == streamShown && sourceUrl.isNotEmpty()) sourceUrl else t
    }

    private fun setBusy(busy: Boolean) {
        for (b in listOf(playButton, downloadButton, refreshButton)) {
            b.isEnabled = !busy
            b.alpha = if (busy) 0.45f else 1f
        }
    }

    private fun setSpinnerItems(items: List<String>) {
        currentLabels = items
        val c = colors
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(c.text)
                v.textSize = 14f
                v.maxLines = 1
                v.ellipsize = TextUtils.TruncateAt.END
                return v
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getDropDownView(position, convertView, parent) as TextView
                v.setTextColor(c.text)
                v.textSize = 14f
                v.setBackgroundColor(Color.TRANSPARENT)
                v.setPadding(dp(16), dp(12), dp(16), dp(12))
                return v
            }
        }
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        qualitySpinner.adapter = adapter
    }

    private fun showQualityPlaceholder() {
        qualityOptions = emptyList()
        setSpinnerItems(listOf(getString(R.string.quality_placeholder)))
    }

    private fun optionLabel(o: QualityOption): String {
        val name = if (o.height > 0) {
            "${o.height}p" + (if (o.fps >= 50) o.fps.toString() else "")
        } else o.title
        val size = if (o.sizeBytes > 0) {
            (if (o.approx) "~" else "") + formatSize(o.sizeBytes)
        } else getString(R.string.size_unknown)
        val extra = if (o.noAudio) "  •  " + getString(R.string.no_audio) else ""
        // LRM في الأول عشان الترتيب يفضل ثابت جوه الواجهة العربي
        return "\u200E$name  •  $size$extra"
    }

    private fun fetchFormats(url: String, force: Boolean = false) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            Toast.makeText(this, R.string.no_link, Toast.LENGTH_SHORT).show()
            return
        }
        if (!engineReady) {
            pendingFetchUrl = url
            downloadStatus.setText(R.string.engine_starting)
            return
        }
        if (downloadRunning) {
            if (force) Toast.makeText(this, R.string.busy_wait, Toast.LENGTH_SHORT).show()
            return
        }
        downloadRunning = true
        setBusy(true)
        downloadStatus.setText(R.string.fetching_formats)

        Thread {
            try {
                val request = YoutubeDLRequest(url)
                request.addOption("--no-playlist")
                request.addOption("--no-warnings")
                request.addOption("--dump-single-json")
                val response = YoutubeDL.getInstance().execute(request) { _, _, _ -> }
                val out = response.out
                val s = out.indexOf('{')
                val e = out.lastIndexOf('}')
                if (s < 0 || e <= s) throw IllegalStateException(getString(R.string.no_formats))
                var info = JSONObject(out.substring(s, e + 1))
                if (!info.has("formats") && info.has("entries")) {
                    val entries = info.optJSONArray("entries")
                    if (entries != null) {
                        for (i in 0 until entries.length()) {
                            val first = entries.optJSONObject(i)
                            if (first != null) { info = first; break }
                        }
                    }
                }
                val picks = pickFormats(info)
                if (picks.isEmpty()) throw IllegalStateException(getString(R.string.no_formats))
                probeMissingSizes(picks)
                val options = picks.map { toOption(it) }
                runOnUiThread { applyQualityOptions(url, options) }
            } catch (e: Exception) {
                val message = e.localizedMessage ?: "الرابط غير مدعوم أو يتطلب تسجيل دخول"
                runOnUiThread {
                    downloadStatus.text = getString(R.string.download_error, message)
                }
            } finally {
                downloadRunning = false
                runOnUiThread { setBusy(false) }
            }
        }.start()
    }

    private fun applyQualityOptions(url: String, options: List<QualityOption>) {
        val previousHeight = qualityOptions.getOrNull(qualitySpinner.selectedItemPosition)?.height ?: -1
        qualityOptions = options
        formatsSource = url
        sourceUrl = url
        setSpinnerItems(options.map { optionLabel(it) })
        val keep = options.indexOfFirst { it.height == previousHeight && previousHeight > 0 }
        qualitySpinner.setSelection(if (keep >= 0) keep else 0)
        downloadStatus.text = getString(R.string.formats_ready, options.size)
    }

    // يرجّع (الرابط الأصلي، الجودة المختارة) أو null لو لازم نجيب الجودات الأول
    private fun requireOption(): Pair<String, QualityOption>? {
        val src = currentSource()
        if (!src.startsWith("http://") && !src.startsWith("https://")) {
            Toast.makeText(this, R.string.no_link, Toast.LENGTH_SHORT).show()
            return null
        }
        if (!engineReady) {
            Toast.makeText(this, R.string.engine_starting, Toast.LENGTH_SHORT).show()
            return null
        }
        if (downloadRunning) {
            Toast.makeText(this, R.string.busy_wait, Toast.LENGTH_SHORT).show()
            return null
        }
        val opt = qualityOptions.getOrNull(qualitySpinner.selectedItemPosition)
        if (opt == null || formatsSource != src) {
            // الجودات لسه مجبتهاش لهذا الرابط: نجيبها ويختار المستخدم
            fetchFormats(src)
            return null
        }
        return src to opt
    }

    /* ---------------- تشغيل مباشر داخل التطبيق بدون تنزيل ---------------- */

    private fun startStreamPlayback() {
        val (src, opt) = requireOption() ?: return
        if (!opt.streamable) {
            downloadStatus.setText(R.string.stream_not_supported)
            return
        }
        sourceUrl = src
        streamShown = opt.videoUrl
        // إظهار رابط البث المستخرج للجودة المختارة بالظبط
        urlInput.setText(opt.videoUrl)
        val audio = opt.audioUrl
        if (audio == null) {
            playDirectStreamInWebView(opt.videoUrl)
            downloadStatus.text = getString(R.string.stream_ready, optionLabel(opt))
        } else {
            playSplitStreamInWebView(opt.videoUrl, audio)
            downloadStatus.text = getString(R.string.stream_ready_split, optionLabel(opt))
        }
    }

    private fun htmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun jsString(s: String): String = "'" + s
        .replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\n", "") + "'"

    private fun playDirectStreamInWebView(streamUrl: String) = playSyncPage(streamUrl, null)

    private fun playSplitStreamInWebView(videoUrl: String, audioUrl: String) =
        playSyncPage(videoUrl, audioUrl)

    // مشغّل واحد لكل الحالات. تأخير الصورة/الصوت بيتم بتحريك وقت عنصر الصوت نفسه
    // (من غير ما نلتقط فريمات ونرسمها، وده اللي كان بيعمل التقطيع).
    //  - audioUrl == null: الفيديو فيه صوت جواه. من غير تأخير بيشتغل عادي،
    //    ومع أي تأخير بنشغّل الصوت من عنصر تاني على نفس الرابط ونكتم صوت الفيديو.
    //  - audioUrl != null: الصورة والصوت مساران منفصلان ومتزامنان دايمًا.
    @SuppressLint("SetJavaScriptEnabled")
    private fun playSyncPage(videoUrl: String, audioUrl: String?) {
        val safeVideo = htmlEscape(videoUrl)
        val jsVideo = jsString(videoUrl)
        val jsAudio = jsString(audioUrl ?: videoUrl)
        val same = audioUrl == null
        val initial = value
        val startMuted = if (!same || initial != 0) "muted" else ""
        val html = """
            <!doctype html>
            <html lang="ar" data-avsync-split="1">
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1">
              <meta charset="utf-8">
              <script>window.__avSyncFixV2 = true;</script>
              <style>
                html,body{margin:0;width:100%;height:100%;background:#000;color:#fff;font-family:sans-serif}
                body{display:flex;align-items:center;justify-content:center}
                #v{width:100%;height:100%;max-height:100%;background:#000;object-fit:contain}
                #msg{position:absolute;left:0;right:0;bottom:56px;text-align:center;font-size:13px;padding:6px;background:rgba(0,0,0,.6);display:none}
              </style>
            </head>
            <body>
              <video id="v" controls autoplay $startMuted playsinline webkit-playsinline src="$safeVideo"></video>
              <audio id="a" preload="auto"></audio>
              <div id="msg"></div>
              <script>
              (function () {
                var v = document.getElementById('v');
                var a = document.getElementById('a');
                var msg = document.getElementById('msg');
                var aUrl = $jsAudio;
                var same = $same;
                var off = $initial / 1000;   // موجب = تأخير الصوت | سالب = تأخير الصورة
                function say(t) { msg.textContent = t || ''; msg.style.display = t ? 'block' : 'none'; }
                function useA() { return !same || off !== 0; }
                function tgt() { return v.currentTime - off; }
                function ok(t) { return t >= 0 && (!isFinite(a.duration) || t <= a.duration - 0.05); }
                function play(el) { try { var p = el.play(); if (p && p.catch) p.catch(function () {}); } catch (e) {} }
                function seekA(t) { try { a.currentTime = t; } catch (e) {} }
                function mode() {
                  if (useA()) {
                    v.muted = true;
                    if (!a.getAttribute('src')) { a.src = aUrl; a.load(); }
                  } else {
                    if (a.getAttribute('src')) { a.pause(); a.removeAttribute('src'); a.load(); }
                    v.muted = false;
                  }
                }
                function align() {
                  if (!useA()) return;
                  var t = tgt();
                  if (!ok(t)) { if (!a.paused) a.pause(); return; }
                  seekA(t);
                  if (!v.paused && !v.ended) play(a);
                }
                v.addEventListener('play', align);
                v.addEventListener('playing', function () { say(''); align(); });
                v.addEventListener('seeking', align);
                v.addEventListener('seeked', align);
                v.addEventListener('pause', function () { a.pause(); });
                v.addEventListener('waiting', function () { a.pause(); });
                v.addEventListener('ended', function () { a.pause(); });
                v.addEventListener('ratechange', function () { a.playbackRate = v.playbackRate; });
                v.addEventListener('volumechange', function () {
                  if (useA() && !v.muted) v.muted = true;
                  a.volume = v.volume;
                });
                v.addEventListener('error', function () { say('تعذر تشغيل الفيديو: الرابط منتهي أو غير مدعوم'); });
                a.addEventListener('error', function () { if (useA()) say('تعذر تشغيل الصوت: الرابط منتهي أو غير مدعوم'); });
                a.addEventListener('loadedmetadata', align);
                setInterval(function () {
                  if (!useA() || v.paused || v.ended || v.readyState < 3) return;
                  var t = tgt();
                  if (!ok(t)) { if (!a.paused) a.pause(); return; }
                  if (a.seeking) return;
                  if (a.paused) { seekA(t); play(a); return; }
                  if (a.readyState >= 2 && Math.abs(a.currentTime - t) > 0.3) seekA(t);
                }, 400);
                window.__avSetValue = function (ms) { off = (Number(ms) || 0) / 1000; mode(); align(); };
                mode();
              })();
              </script>
            </body>
            </html>
        """.trimIndent()
        webView.loadDataWithBaseURL(videoUrl, html, "text/html", "UTF-8", null)
    }

    private fun startLocalDownload(playAfterDownload: Boolean) {
        val (url, opt) = requireOption() ?: return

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
        setBusy(true)
        downloadStatus.setText(if (playAfterDownload) R.string.download_starting_play else R.string.download_starting)
        Thread {
            try {
                val request = YoutubeDLRequest(url)
                // الجودة المختارة بالظبط عن طريق رقم الفورمات (مش سقف ارتفاع)
                request.addOption("--no-playlist")
                request.addOption("-f", opt.downloadFormat)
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
                runOnUiThread { setBusy(false) }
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

    private fun setTopVisible(visible: Boolean) {
        topBar.visibility = if (visible) View.VISIBLE else View.GONE
        showTopButton.visibility = if (visible) View.GONE else View.VISIBLE
        prefs.edit().putBoolean(KEY_TOP, visible).apply()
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

/* ======================= اختيار الجودات وأحجامها ======================= */

internal class Fmt(
    val id: String,
    val ext: String,
    val height: Int,
    val fps: Int,
    val vcodec: String,
    val acodec: String,
    val url: String,
    val protocol: String,
    val tbr: Double,
    val abr: Double,
    val langPref: Int,
    val note: String,
    val audioOnly: Boolean,
    val headers: Map<String, String>,
    var size: Long,
    var approx: Boolean
) {
    val streamable: Boolean
        get() = protocol.isEmpty() || protocol == "https" || protocol == "http" || protocol.startsWith("m3u8")
    val hasAudio: Boolean
        get() = !audioOnly && acodec != "none"
}

internal class Pick(val height: Int, val title: String, val video: Fmt, val audio: Fmt?)

internal class QualityOption(
    val height: Int,
    val title: String,
    val fps: Int,
    val sizeBytes: Long,
    val approx: Boolean,
    val videoUrl: String,
    val audioUrl: String?,
    val noAudio: Boolean,
    val streamable: Boolean,
    val downloadFormat: String
)

private fun JSONObject.str(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

private fun JSONObject.num(key: String): Double? =
    if (!has(key) || isNull(key)) null else optDouble(key, Double.NaN).takeIf { !it.isNaN() }

private fun parseFormat(o: JSONObject, duration: Double): Fmt? {
    val id = o.str("format_id") ?: return null
    val url = o.str("url") ?: return null
    val ext = o.str("ext") ?: ""
    val note = o.str("format_note") ?: ""
    if (ext == "mhtml" || note.contains("storyboard", ignoreCase = true)) return null
    val vcodec = o.str("vcodec") ?: ""
    val acodec = o.str("acodec") ?: ""
    val resolution = o.str("resolution") ?: ""
    var height = o.num("height")?.toInt() ?: 0
    if (height <= 0) {
        height = Regex("(\\d{3,4})x(\\d{3,4})").find(resolution)?.groupValues?.get(2)?.toIntOrNull()
            ?: Regex("(\\d{3,4})p").find(note)?.groupValues?.get(1)?.toIntOrNull()
            ?: 0
    }
    val audioOnly = vcodec == "none" || resolution.equals("audio only", ignoreCase = true)
    val tbr = o.num("tbr") ?: 0.0
    val abr = o.num("abr") ?: 0.0

    var size = (o.num("filesize") ?: 0.0).toLong()
    var approx = false
    if (size <= 0) {
        size = (o.num("filesize_approx") ?: 0.0).toLong()
        approx = size > 0
    }
    if (size <= 0 && tbr > 0 && duration > 0) {
        size = (tbr * 125.0 * duration).toLong() // kbit/s → bytes
        approx = true
    }

    val headers = HashMap<String, String>()
    o.optJSONObject("http_headers")?.let { h ->
        h.keys().forEach { k ->
            if (!k.equals("Accept-Encoding", ignoreCase = true)) headers[k] = h.optString(k)
        }
    }

    return Fmt(
        id = id, ext = ext, height = height,
        fps = o.num("fps")?.toInt() ?: 0,
        vcodec = vcodec, acodec = acodec, url = url,
        protocol = o.str("protocol") ?: "",
        tbr = tbr, abr = abr,
        langPref = o.num("language_preference")?.toInt() ?: 0,
        note = note, audioOnly = audioOnly, headers = headers,
        size = size, approx = approx
    )
}

private fun codecScore(f: Fmt): Int = when {
    f.vcodec.startsWith("avc") || f.vcodec.contains("264") -> 3
    f.vcodec.startsWith("vp9") || f.vcodec.startsWith("vp09") -> 2
    else -> 1
}

private fun audioExtScore(f: Fmt): Int = if (f.ext == "m4a" || f.ext == "mp4") 2 else 1

// يختار أحسن فورمات لكل جودة (ارتفاع) — واحدة بس لكل جودة، بالظبط
private fun pickFormats(info: JSONObject): List<Pick> {
    val duration = info.num("duration") ?: 0.0
    val fmts = ArrayList<Fmt>()
    val arr = info.optJSONArray("formats")
    if (arr != null) {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            parseFormat(o, duration)?.let { fmts.add(it) }
        }
    }
    if (fmts.isEmpty()) parseFormat(info, duration)?.let { fmts.add(it) }

    val audios = fmts.filter { it.audioOnly }
    val videos = fmts.filter { !it.audioOnly }

    val bestAudio = audios.maxWithOrNull(
        compareBy<Fmt>(
            { if (it.streamable) 1 else 0 },
            { it.langPref },
            { audioExtScore(it) },
            { if (it.abr > 0) it.abr else it.tbr }
        )
    )
    val videoOrder = compareBy<Fmt>(
        { if (it.streamable) 1 else 0 },
        { codecScore(it) },
        { if (it.tbr > 0) it.tbr else it.size.toDouble() }
    )

    val picks = ArrayList<Pick>()
    videos.filter { it.height > 0 }.groupBy { it.height }.forEach { (h, group) ->
        val combined = group.filter { it.hasAudio }
        val v = (if (combined.isNotEmpty()) combined else group).maxWithOrNull(videoOrder)
            ?: return@forEach
        picks.add(Pick(h, "${h}p", v, if (v.hasAudio) null else bestAudio))
    }
    videos.filter { it.height <= 0 }.forEach { v ->
        picks.add(Pick(0, v.note.ifEmpty { v.id }, v, if (v.hasAudio) null else bestAudio))
    }
    if (picks.isEmpty() && bestAudio != null) {
        picks.add(Pick(0, "صوت فقط", bestAudio, null))
    }
    return picks.sortedByDescending { it.height }
}

// لو المصدر مدّيش الحجم (زي فيسبوك) نسأل السيرفر عن الحجم الحقيقي
private fun probeSize(f: Fmt): Long {
    return try {
        val conn = URL(f.url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 6000
            conn.readTimeout = 6000
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = true
            f.headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (f.headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                conn.setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
                )
            }
            conn.setRequestProperty("Range", "bytes=0-0")
            val total = conn.getHeaderField("Content-Range")
                ?.substringAfterLast('/')?.trim()?.toLongOrNull()
            when {
                total != null && total > 0 -> total
                conn.responseCode == 200 -> conn.contentLengthLong.coerceAtLeast(0L)
                else -> 0L
            }
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        0L
    }
}

private fun probeMissingSizes(picks: List<Pick>) {
    val need = picks.flatMap { listOfNotNull(it.video, it.audio) }.distinct().filter {
        it.size <= 0 && (it.protocol.isEmpty() || it.protocol == "https" || it.protocol == "http")
    }
    if (need.isEmpty()) return
    val pool = Executors.newFixedThreadPool(6)
    try {
        val tasks = need.map { f ->
            Callable<Unit> {
                val s = probeSize(f)
                if (s > 0) { f.size = s; f.approx = false }
            }
        }
        pool.invokeAll(tasks, 20, TimeUnit.SECONDS)
    } finally {
        pool.shutdownNow()
    }
}

private fun toOption(p: Pick): QualityOption {
    val vs = p.video.size
    val asz = p.audio?.size ?: 0L
    val total = if (vs > 0) vs + asz else 0L
    val approx = p.video.approx || p.audio?.approx == true || (p.audio != null && asz <= 0)
    return QualityOption(
        height = p.height,
        title = p.title,
        fps = p.video.fps,
        sizeBytes = total,
        approx = approx,
        videoUrl = p.video.url,
        audioUrl = p.audio?.url,
        noAudio = p.audio == null && !p.video.hasAudio && !p.video.audioOnly,
        streamable = p.video.streamable && (p.audio?.streamable ?: true),
        downloadFormat = p.audio?.let { "${p.video.id}+${it.id}" } ?: p.video.id
    )
}

private fun formatSize(bytes: Long): String {
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
        bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        else -> String.format(Locale.US, "%.0f KB", bytes / kb)
    }
}
