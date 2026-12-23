package io.github.raashid07.knotlocate

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader

const val ASSET_HOST = "appassets.androidplatform.net"
const val WEB_BASE = "https://$ASSET_HOST/assets/web/"

fun assetLoader(activity: Activity): WebViewAssetLoader =
    WebViewAssetLoader.Builder()
        .setDomain(ASSET_HOST)
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(activity))
        .build()

/**
 * Hosts one of the extension's own pages (popup.html, options.html, faq.html) from bundled assets.
 * browser-shim.js emulates the WebExtension APIs those pages expect and talks to [Native].
 */
open class LocalWebActivity : Activity() {
    protected lateinit var web: WebView
    protected open val showToolbar = false
    private var toolbarTitle: android.widget.TextView? = null

    private fun pageTitle(page: String): String = when {
        page.startsWith("faq") -> "Help"
        page.startsWith("options") -> "Settings"
        else -> "KNOTLOCATE"
    }

    private fun buildToolbar(title: String): android.view.View {
        val p = Ui.p
        val bar = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setBackgroundColor(p.bg)
            setPadding(Ui.dp(this@LocalWebActivity, 8), 0, Ui.dp(this@LocalWebActivity, 8), 0)
        }
        val back = android.widget.ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(p.text)
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            val pad = Ui.dp(this@LocalWebActivity, 12)
            setPadding(pad, pad, pad, pad)
            background = Ui.pressable(this@LocalWebActivity, android.graphics.Color.TRANSPARENT, 24f)
            contentDescription = "Back"
            setOnClickListener { finish() }
        }
        val heading = label(this, title, 19f, p.text, weight = 700)
        toolbarTitle = heading
        bar.addView(back, android.widget.LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 56)))
        bar.addView(heading, android.widget.LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = Ui.dp(this@LocalWebActivity, 4) })
        return bar
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = finish()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.load(this)
        LGStore.init(this)

        val page = intent.getStringExtra(EXTRA_PAGE) ?: "options.html"
        val loader = assetLoader(this)

        web = WebView(this)
        if (showToolbar) {
            val root = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
            root.addView(buildToolbar(pageTitle(page)))
            root.addView(web, android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
            setContentView(root)
        } else {
            setContentView(web)
        }
        if (showToolbar) Ui.systemBars(this, Ui.p.bg, Ui.p.bg)
        web.setBackgroundColor(Ui.p.bg) // no white flash before the page paints
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        web.webViewClient = object : WebViewClient() {
            // Settings and help can simply be closed and opened again.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                finish()
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            // The settings pages link to one another inside this screen: keep the title in step with the page.
            override fun onPageFinished(view: WebView, url: String) {
                toolbarTitle?.text = pageTitle(url.removePrefix(WEB_BASE))
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (uri.host == ASSET_HOST) return false
                // External links open in the KNOTLOCATE browser, never inside this privileged page.
                startActivity(
                    Intent(this@LocalWebActivity, MainActivity::class.java)
                        .setAction(Intent.ACTION_VIEW)
                        .setData(uri)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
                )
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            // Never hand the real location to these pages (e.g. the map's "locate me" control).
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                callback.invoke(origin, false, false)
            }

            // No camera, microphone or other device access for these pages.
            override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
                request.deny()
            }
        }
        // Tell the page which theme to wear before it paints, so there is no flash of the wrong colours.
        if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(
                web,
                "document.documentElement.setAttribute('data-theme','${if (Ui.p.dark) "dark" else "light"}');",
                setOf("https://$ASSET_HOST"),
            )
        }
        web.addJavascriptInterface(Native(), "LGNative")
        web.loadUrl(WEB_BASE + page)
    }

    /** Bridge for browser-shim.js. Only ever attached to the bundled pages. */
    inner class Native {
        @JavascriptInterface
        fun version(): String = "1.0.0"

        @JavascriptInterface
        fun storageGet(): String = LGStore.getRaw() ?: ""

        @JavascriptInterface
        fun storageSet(json: String) {
            LGStore.setRaw(json)
        }

        @JavascriptInterface
        fun storageClear() {
            LGStore.clear()
        }

        @JavascriptInterface
        fun tabState(): String {
            val url = intent.getStringExtra(EXTRA_CALL_URL) ?: ""
            val calls = intent.getIntExtra(EXTRA_API_CALLS, 0)
            return org.json.JSONObject().put("callUrl", url).put("apiCalls", calls).toString()
        }

        @JavascriptInterface
        fun openPage(url: String) {
            val name = url.removePrefix(WEB_BASE)
            runOnUiThread {
                startActivity(
                    Intent(this@LocalWebActivity, PageActivity::class.java)
                        .putExtra(EXTRA_PAGE, name)
                        .putExtra(EXTRA_CALL_URL, intent.getStringExtra(EXTRA_CALL_URL))
                        .putExtra(EXTRA_API_CALLS, intent.getIntExtra(EXTRA_API_CALLS, 0)),
                )
            }
        }

        @JavascriptInterface
        fun close() {
            runOnUiThread { finish() }
        }
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PAGE = "page"
        const val EXTRA_CALL_URL = "callUrl"
        const val EXTRA_API_CALLS = "apiCalls"
    }
}

/** Full-screen options / FAQ pages. */
class PageActivity : LocalWebActivity() {
    override val showToolbar = true
}

object Colors {
    const val TEXT = 0xFF202124.toInt()
    const val MUTED = 0xFF5F6368.toInt()
    const val ACCENT = 0xFF1A73E8.toInt()
    const val GREEN = 0xFF1E8E3E.toInt()
    const val AMBER = 0xFFE37400.toInt()
    const val DIVIDER = 0xFFDADCE0.toInt()
}

fun Activity.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun selectableBackground(a: Activity): android.graphics.drawable.Drawable? {
    val tv = android.util.TypedValue()
    a.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
    return a.getDrawable(tv.resourceId)
}

/** White system bars with dark icons, to match the light UI. */
fun styleSystemBars(a: Activity) {
    a.window.statusBarColor = android.graphics.Color.WHITE
    a.window.navigationBarColor = android.graphics.Color.WHITE
    var flags = a.window.decorView.systemUiVisibility or android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
        flags = flags or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }
    a.window.decorView.systemUiVisibility = flags
}
