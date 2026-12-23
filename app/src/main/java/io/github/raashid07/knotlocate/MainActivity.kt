package io.github.raashid07.knotlocate

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.view.ViewOutlineProvider
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.provider.MediaStore
import android.text.TextUtils
import android.util.Base64
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

/** Secret for this run of the app: websites cannot know it, so they cannot make their own version of the start page. */
private val START_KEY = java.util.UUID.randomUUID().toString()

private fun homeUrl() = WEB_BASE + "home.html?theme=" + (if (Ui.p.dark) "dark" else "light") + "&k=" + START_KEY + "&s=" + Uri.encode(Shortcuts.forPage())
private const val INCOGNITO_URL = WEB_BASE + "incognito.html"
private const val INCOGNITO_PROFILE = "incognito"
private const val MAX_TABS = 20
private const val INCOGNITO_BAR = 0xFF202124.toInt()
private const val INCOGNITO_BG = 0xFF0C0E15.toInt() // top bar of an incognito tab
private const val INCOGNITO_PILL = 0xFF1E2230.toInt() // the address pill inside an incognito tab

// Request codes for Android permission and activity results
private const val REQ_LOCATION = 1
private const val REQ_STARTUP = 2
private const val REQ_MEDIA = 3
private const val REQ_FILE = 4

/** One browser tab: its own WebView plus the state shown in the UI. Incognito tabs use a separate profile. */
class Tab(val id: Int, val web: WebView, val openerId: Int?, val incognito: Boolean = false) {
    var url: String = ""
    var title: String = ""
    var apiCalls = 0
    var loading = false
    var progress = 0
    var closed = false
    var warning = false // Safe Browsing warning is showing: never show the padlock
    var error = false // the page failed to load: nothing to remember
    @Volatile var requested: String? = null // last address asked for by the page itself
    var lastRecorded = "" // address last saved to history for this tab
    var thumb: android.graphics.Bitmap? = null // small picture of the page for the tab switcher (never for incognito)

    // "Desktop site": asks websites for their computer layout. Kept per tab, off for every new tab.
    var desktop = false
    var desktopScript: androidx.webkit.ScriptHandler? = null
    var normalUaMeta: androidx.webkit.UserAgentMetadata? = null // the phone's own browser hints, put back when Desktop site goes off

    // A blob: download the user just confirmed. Only a message carrying this one-time nonce is accepted.
    var pendingBlobNonce: String? = null
    var pendingBlobName: String = "download"
}

/**
 * A small multi-tab browser. Every page (and every frame) of every tab gets a document-start script that
 * replaces navigator.geolocation with a stub talking to this activity. The real location is read here,
 * protected in [Protector], and only the protected result is sent back to the page.
 *
 * Layout: address bar on top, page in the middle, labelled navigation bar at the bottom
 * (Back, Forward, Home, Tabs, Privacy, More). The tab switcher covers the page area.
 */
class MainActivity : Activity() {
    private lateinit var urlBar: EditText
    private lateinit var urlRow: LinearLayout
    private lateinit var topBar: FrameLayout
    private lateinit var incognitoBadge: TextView
    private lateinit var progress: ProgressBar
    private lateinit var reloadButton: ImageButton
    private lateinit var lockIcon: ImageView
    private lateinit var webHost: FrameLayout
    private lateinit var switcher: LinearLayout
    private lateinit var switcherList: LinearLayout
    private lateinit var switcherTitle: TextView
    private lateinit var switcherCount: TextView
    private lateinit var backItem: View
    private lateinit var forwardItem: View
    private lateinit var tabsCount: TextView
    private lateinit var privacyIcon: ImageView
    private lateinit var privacyOrb: FrameLayout
    private lateinit var privacyLabel: TextView
    private lateinit var badge: TextView
    private lateinit var moreItem: View
    private val barIconViews = mutableListOf<ImageView>() // icons inside the address bar that follow the incognito colours

    private val tabs = mutableListOf<Tab>()
    private lateinit var current: Tab
    private var nextTabId = 1
    private var warnedNoProtection = false

    private val consent = LocationConsent() // per-site answers, this app session only
    private val consentWaiters = HashMap<String, MutableList<(Boolean) -> Unit>>()
    private val permissionWaiters = mutableListOf<(Boolean) -> Unit>()
    private lateinit var realLocation: RealLocation

    // Camera and microphone: "Allow" answers are remembered per site until the app closes (never for "Deny").
    private val mediaConsent = HashMap<String, Boolean>()
    private val mediaWaiters = mutableListOf<Pair<List<String>, (Boolean) -> Unit>>()

    // File upload chooser (and camera capture for upload forms)
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var captureFile: java.io.File? = null
    private var captureUri: Uri? = null
    private var fileIncognito = false // the upload was asked for by an incognito tab

    // Fullscreen video
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.load(this) // light or dark, before any view exists
        LGStore.init(this)
        Shortcuts.init(this)
        History.init(this)
        realLocation = RealLocation(this)
        android.webkit.WebView.setWebContentsDebuggingEnabled(false)
        deleteIncognitoData() // an earlier run may have been killed before it could clean up
        buildUi()
        java.io.File(cacheDir, "captures").deleteRecursively() // photos taken for upload forms in an earlier run
        createTab(safeStartUrl(intent) ?: homeUrl())
        askStartupPermissions()
    }

    /**
     * On the first start of each app version, ask for everything a browser commonly needs, in one go, so websites
     * work without surprises later: location, camera, microphone and notifications (for download notices).
     * Sites still ask the user each time before they get any of it.
     */
    private fun askStartupPermissions() {
        val version = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionCode
        } catch (_: Exception) {
            0
        }
        val prefs = getSharedPreferences("startup", MODE_PRIVATE)
        if (prefs.getInt("askedVersion", 0) >= version) return
        prefs.edit().putInt("askedVersion", version).apply()

        val wanted = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
        )
        // Choosing a file for an upload form needs no storage or media permission: Android's picker hands it over.
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), REQ_STARTUP)
    }

    // ---------------------------------------------------------------- incognito profile

    private fun incognitoSupported() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    /** Empties the incognito profile right now (cookies and site storage). Works even while WebViews still use it. */
    private fun clearIncognitoData() {
        if (!incognitoSupported()) return
        try {
            val profile = androidx.webkit.ProfileStore.getInstance().getProfile(INCOGNITO_PROFILE) ?: return
            profile.cookieManager.removeAllCookies(null)
            profile.cookieManager.flush()
            profile.webStorage.deleteAllData()
        } catch (e: Exception) {
            android.util.Log.w("LG", "clearing incognito data failed", e)
        }
    }

    /** Empties and then deletes the incognito profile. Deleting only works when no WebView is using it. */
    private fun deleteIncognitoData() {
        IncognitoSettings.clear()
        UploadCleaner.deleteIncognitoCopies(java.io.File(cacheDir, "captures"))
        if (!incognitoSupported()) return
        clearIncognitoData()
        try {
            val deleted = androidx.webkit.ProfileStore.getInstance().deleteProfile(INCOGNITO_PROFILE)
            android.util.Log.i("LG", "deleteProfile=$deleted")
        } catch (e: Exception) {
            android.util.Log.w("LG", "deleteProfile failed", e)
        }
    }

    private fun wipeIncognitoIfUnused() {
        if (tabs.none { it.incognito }) {
            consent.clearIncognito() // incognito location decisions end with the session
            mediaConsent.keys.removeAll { it.startsWith("incognito|") } // and so do camera and microphone ones
            deleteIncognitoData()
            // The engine may still be releasing the last WebView: try once more shortly after.
            urlBar.postDelayed({ if (tabs.none { it.incognito }) deleteIncognitoData() }, 1500)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        safeStartUrl(intent)?.let {
            hideSwitcher() // or the new page would open underneath the tab switcher
            createTab(it)
        }
    }

    /**
     * Intents can come from any app. Only web links are accepted (http is upgraded to https): never javascript:,
     * file:, content:, intent: or data: URLs, which would run script in the current page or read local files.
     */
    private fun safeStartUrl(i: Intent?): String? {
        val uri = i?.data ?: return null
        return WebPolicy.incomingUrl(uri.scheme, uri.host, uri.toString(), ASSET_HOST)
    }

    override fun onResume() {
        super.onResume()
        applyPendingSessionReset()
        if (::current.isInitialized) {
            current.web.onResume()
            refreshIndicator()
        }
    }

    /** After cookies and site data were cleared (here or from the History screen) the open pages are stale. */
    private fun applyPendingSessionReset() {
        if (!DataCleaner.takePendingSessionReset(this)) return
        consent.clear()
        mediaConsent.clear()
        if (::current.isInitialized) closeAllTabs()
    }

    // ---------------------------------------------------------------- history

    /** Remember a visited page: real https pages only, never incognito, never a failed load. */
    private fun recordVisit(tab: Tab, url: String) {
        if (!History.enabled || tab.error || tab.warning || tab.closed) return
        if (!HistoryUtil.shouldRecord(url, tab.incognito)) return
        val clean = HistoryUtil.cleanUrl(url)
        if (clean == tab.lastRecorded) return
        tab.lastRecorded = clean
        History.record(clean, tab.title, System.currentTimeMillis())
    }

    override fun onPause() {
        if (::current.isInitialized && !current.closed) current.web.onPause()
        super.onPause()
    }

    // ---------------------------------------------------------------- UI

    private fun d(v: Int) = Ui.dp(this, v)

    private fun iconButton(res: Int, description: String, tint: Int, sizeDp: Int = 44, padDp: Int = 11, onClick: () -> Unit) = ImageButton(this).apply {
        setImageResource(res)
        setColorFilter(tint)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(d(padDp), d(padDp), d(padDp), d(padDp))
        background = Ui.pressable(this@MainActivity, Color.TRANSPARENT, sizeDp / 2f)
        contentDescription = description
        setOnClickListener { onClick() }
    }

    private fun blend(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
    )

    private fun buildUi() {
        val p = Ui.p
        window.setBackgroundDrawable(ColorDrawable(p.bg))
        barIconViews.clear()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
        }

        // ---- top: the address pill
        urlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.rounded(this@MainActivity, p.surface, 26f, p.border)
            elevation = d(3).toFloat()
        }
        lockIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            setColorFilter(p.muted)
        }
        // A small purple icon chip (not a long word), so the address field keeps its room in the single bar.
        incognitoBadge = TextView(this).apply {
            val mark = getDrawable(R.drawable.ic_incognito)!!.mutate()
            mark.setTint(Color.WHITE)
            mark.setBounds(0, 0, d(16), d(16))
            setCompoundDrawables(mark, null, null, null)
            setPadding(d(6), d(6), d(6), d(6))
            background = Ui.rounded(this@MainActivity, 0xFF7C5CD6.toInt(), 14f)
            contentDescription = "Incognito"
            visibility = View.GONE
        }
        urlBar = EditText(this).apply {
            setSingleLine()
            background = null
            hint = "Search or URL"
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                if (right - left != oldRight - oldLeft) post { if (!hasFocus() && ::current.isInitialized) setText(displayUrl(current)) }
            }
            textSize = 15f
            typeface = Ui.font(this@MainActivity, 500)
            setTextColor(p.text)
            setHintTextColor(p.muted)
            setSelectAllOnFocus(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
            onFocusChangeListener = View.OnFocusChangeListener { _, focused -> onUrlFocus(focused) }
            setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_GO || (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER)) {
                    go(text.toString())
                    true
                } else {
                    false
                }
            }
        }
        reloadButton = iconButton(R.drawable.ic_refresh, "Reload", p.muted, sizeDp = 34, padDp = 8) {
            if (current.loading) current.web.stopLoading() else current.web.reload()
        }

        topBar = FrameLayout(this).apply {
            setPadding(d(14), d(10), d(14), d(10))
            clipChildren = false
            clipToPadding = false
            addView(urlRow, FrameLayout.LayoutParams(-1, d(52)))
        }

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.INVISIBLE
            progressTintList = ColorStateList.valueOf(p.accent)
            progressBackgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        }

        // ---- middle: the page (current tab) with the tab switcher laid over it
        webHost = FrameLayout(this)
        buildSwitcher()
        val content = FrameLayout(this).apply {
            addView(webHost, FrameLayout.LayoutParams(-1, -1))
            addView(switcher, FrameLayout.LayoutParams(-1, -1))
        }

        // ---- bottom: a floating bar with a raised protection button in the middle
        fun barButton(res: Int, description: String, onClick: () -> Unit): FrameLayout {
            val icon = ImageView(this).apply {
                setImageResource(res)
                setColorFilter(p.text)
            }
            barIconViews.add(icon)
            return FrameLayout(this).apply {
                background = Ui.pressable(this@MainActivity, Color.TRANSPARENT, 28f)
                contentDescription = description
                isClickable = true
                setOnClickListener { onClick() }
                pressEffect()
                addView(icon, FrameLayout.LayoutParams(d(23), d(23), Gravity.CENTER))
            }
        }
        val back = barButton(R.drawable.ic_back, "Back") { if (current.web.canGoBack()) current.web.goBack() }
        val forward = barButton(R.drawable.ic_forward, "Forward") { if (current.web.canGoForward()) current.web.goForward() }
        val more = barButton(R.drawable.ic_more, "More") { showMenu() }
        backItem = back
        forwardItem = forward
        moreItem = more

        // Tabs: a rounded square with the number of open tabs inside it
        val tabsIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_tabs)
            setColorFilter(p.text)
        }
        barIconViews.add(tabsIcon)
        tabsCount = label(this, "1", 10.5f, p.text, weight = 700).apply { gravity = Gravity.CENTER }
        val tabsButton = FrameLayout(this).apply {
            background = Ui.pressable(this@MainActivity, Color.TRANSPARENT, 28f)
            contentDescription = "Tabs"
            isClickable = true
            setOnClickListener { toggleSwitcher() }
            pressEffect()
            addView(tabsIcon, FrameLayout.LayoutParams(d(23), d(23), Gravity.CENTER))
            addView(tabsCount, FrameLayout.LayoutParams(d(23), d(23), Gravity.CENTER))
        }

        // The protection button sits above the bar. Its colour tells the state: green protected, amber real, grey paused.
        privacyIcon = ImageView(this).apply { setImageResource(R.drawable.ic_shield_check) }
        privacyOrb = FrameLayout(this).apply {
            background = Ui.pressable(this@MainActivity, Color.TRANSPARENT, 28f)
            isClickable = true
            setOnClickListener { openSitePopup() }
            pressEffect()
            addView(privacyIcon, FrameLayout.LayoutParams(d(23), d(23), Gravity.CENTER))
        }
        privacyLabel = label(this, "Medium", 10f, p.accent, weight = 700).apply { elevation = d(11).toFloat() }
        badge = label(this, "0", 9.5f, p.bg, weight = 700).apply {
            gravity = Gravity.CENTER
            minWidth = d(18)
            setPadding(d(5), d(2), d(5), d(2))
            background = Ui.rounded(this@MainActivity, p.text, 9f)
            visibility = View.GONE
        }

        // One bar: Back and Forward, the address, Reload, the protection button (with the count of location requests),
        // Tabs and More, all inside the same rounded card.
        val orbHolder = FrameLayout(this).apply {
            clipChildren = false
            addView(privacyOrb, FrameLayout.LayoutParams(-1, -1))
            addView(badge, FrameLayout.LayoutParams(-2, d(16), Gravity.TOP or Gravity.END).apply { topMargin = d(6); rightMargin = d(0) })
        }
        urlRow.addView(back, LinearLayout.LayoutParams(d(36), d(48)).apply { leftMargin = d(4) })
        urlRow.addView(forward, LinearLayout.LayoutParams(d(36), d(48)))
        urlRow.addView(lockIcon, LinearLayout.LayoutParams(d(18), d(18)).apply { leftMargin = d(4); rightMargin = d(7) })
        urlRow.addView(incognitoBadge, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = d(6) })
        urlRow.addView(urlBar, LinearLayout.LayoutParams(0, d(48), 1f))
        urlRow.addView(reloadButton, LinearLayout.LayoutParams(d(34), d(34)))
        urlRow.addView(orbHolder, LinearLayout.LayoutParams(d(36), d(48)))
        urlRow.addView(tabsButton, LinearLayout.LayoutParams(d(36), d(48)))
        urlRow.addView(more, LinearLayout.LayoutParams(d(36), d(48)).apply { rightMargin = d(4) })

        root.addView(topBar, LinearLayout.LayoutParams(-1, -2))
        root.addView(progress, LinearLayout.LayoutParams(-1, d(2)))
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    /** The address pill shows only the site's name until it is tapped, then the full address to edit. */
    private fun displayUrl(tab: Tab): String {
        if (!isRealPage(tab.url)) return ""
        val host = WebPolicy.shownHost(Protector.extractDomain(tab.url)).ifEmpty { tab.url }
        // A long name is cut at the START: the end is the part that says whose site it really is.
        val room = urlBar.width - urlBar.paddingLeft - urlBar.paddingRight
        if (room <= 0) return host
        return TextUtils.ellipsize(host, urlBar.paint, room.toFloat(), TextUtils.TruncateAt.START).toString()
    }

    private fun onUrlFocus(focused: Boolean) {
        if (!::current.isInitialized) return
        if (focused) {
            urlBar.setText(if (isRealPage(current.url)) current.url else "")
            urlBar.post { urlBar.selectAll() }
        } else {
            urlBar.setText(displayUrl(current))
        }
        updateLeadingIcon()
    }

    private fun updateLeadingIcon() {
        if (!::current.isInitialized) return
        val p = Ui.p
        val secure = isRealPage(current.url) && !urlBar.hasFocus()
        when {
            secure && current.warning -> {
                lockIcon.setImageResource(R.drawable.ic_shield)
                lockIcon.setColorFilter(p.danger)
            }
            secure -> {
                lockIcon.setImageResource(R.drawable.ic_lock)
                lockIcon.setColorFilter(p.accent) // the app's own teal, like the privacy orb
            }
            else -> {
                lockIcon.setImageResource(R.drawable.ic_search)
                lockIcon.setColorFilter(if (current.incognito) 0xFFA7B0C0.toInt() else p.muted)
            }
        }
    }

    // ---------------------------------------------------------------- tabs

    private fun createTab(url: String?, select: Boolean = true, opener: Tab? = null, incognito: Boolean = opener?.incognito == true): Tab? {
        if (tabs.size >= MAX_TABS) {
            Toast.makeText(this, "Too many tabs open. Close one first.", Toast.LENGTH_SHORT).show()
            return null
        }
        if (incognito && !incognitoSupported()) {
            Toast.makeText(this, "Incognito needs a newer Android System WebView. Update it in Google Play.", Toast.LENGTH_LONG).show()
            return null
        }
        val web = if (incognito) PrivateWebView(this) else WebView(this)
        if (incognito) {
            // A separate profile: its own cookies, site storage and cache, deleted when the last incognito tab closes.
            // Must be set before the WebView is used for anything.
            try {
                androidx.webkit.ProfileStore.getInstance().getOrCreateProfile(INCOGNITO_PROFILE)
                WebViewCompat.setProfile(web, INCOGNITO_PROFILE)
            } catch (_: Exception) {
                web.destroy()
                Toast.makeText(this, "Could not start an incognito tab.", Toast.LENGTH_LONG).show()
                return null
            }
        }
        val tab = Tab(nextTabId++, web, opener?.id, incognito)
        tabs.add(tab)
        setupWebView(tab)
        if (url != null) tab.web.loadUrl(url)
        if (select) selectTab(tab) else {
            tab.web.onPause()
            syncTabCount()
        }
        return tab
    }

    private fun selectTab(tab: Tab) {
        if (::current.isInitialized && current !== tab && !current.closed) {
            captureThumb(current)
            current.web.onPause()
        }
        current = tab
        urlBar.imeOptions = Keyboard.options(EditorInfo.IME_ACTION_GO, tab.incognito)
        // Release the address bar so it shows the new tab's URL and not text typed for the previous one.
        urlBar.clearFocus()
        webHost.removeAllViews()
        (tab.web.parent as? ViewGroup)?.removeView(tab.web)
        webHost.addView(tab.web, FrameLayout.LayoutParams(-1, -1))
        tab.web.onResume()
        // Give the page the focus: a still-focused address bar would stay blank and hide which site is showing.
        tab.web.requestFocus()
        syncUi()
    }

    /**
     * The engine process behind a tab's page died (a crash, or out of memory). That view can't be used again, so the
     * tab is replaced by a fresh one that says so. The page is not reloaded by itself, in case it is the cause.
     */
    private fun recoverTab(dead: Tab) {
        val index = tabs.indexOf(dead)
        if (dead.closed || index < 0) return
        val wasCurrent = dead === current
        dead.closed = true
        tabs.removeAt(index)
        (dead.web.parent as? ViewGroup)?.removeView(dead.web)
        dead.web.destroy()
        val fresh = createTab(null, select = false, incognito = dead.incognito) ?: createTab(homeUrl()) ?: return
        tabs.remove(fresh)
        tabs.add(index.coerceAtMost(tabs.size), fresh)
        val address = dead.url.ifEmpty { homeUrl() }
        fresh.error = true
        fresh.web.loadDataWithBaseURL(WEB_BASE, errorPage(address, "This page stopped working."), "text/html", "utf-8", address)
        if (wasCurrent) selectTab(fresh)
        syncTabCount()
        if (switcher.visibility == View.VISIBLE) renderSwitcher()
    }

    private fun destroyTab(tab: Tab) {
        if (tab.incognito) {
            // Leave nothing behind in the shared incognito cache or history.
            tab.web.clearCache(true)
            tab.web.clearHistory()
            tab.web.clearFormData()
        }
        tab.closed = true
        (tab.web.parent as? ViewGroup)?.removeView(tab.web)
        tab.web.stopLoading()
        tab.web.destroy()
    }

    private fun closeTab(tab: Tab) {
        val index = tabs.indexOf(tab)
        if (index < 0) return
        val wasCurrent = tab === current
        tabs.remove(tab)
        destroyTab(tab)
        if (tabs.isEmpty()) {
            createTab(homeUrl())
        } else if (wasCurrent) {
            selectTab(tabs.firstOrNull { it.id == tab.openerId } ?: tabs[(index - 1).coerceAtLeast(0)])
        }
        if (tab.incognito) wipeIncognitoIfUnused()
        syncTabCount()
        if (switcher.visibility == View.VISIBLE) renderSwitcher()
    }

    private fun closeAllTabs() {
        tabs.toList().forEach { destroyTab(it) }
        tabs.clear()
        webHost.removeAllViews()
        wipeIncognitoIfUnused()
        createTab(homeUrl())
        if (switcher.visibility == View.VISIBLE) renderSwitcher()
    }

    private fun openNewTab(incognito: Boolean = false) {
        hideSwitcher()
        if (createTab(if (incognito) INCOGNITO_URL else homeUrl(), incognito = incognito) != null) {
            urlBar.requestFocus()
            urlBar.post { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(urlBar, 0) }
        }
    }

    private fun syncTabCount() {
        tabsCount.text = tabs.size.toString()
    }

    // ---------------------------------------------------------------- tab switcher

    private val avatarColors = intArrayOf(0xFF0D9488.toInt(), 0xFF6366F1.toInt(), 0xFFEC4899.toInt(), 0xFFF59E0B.toInt(), 0xFF3B82F6.toInt(), 0xFF10B981.toInt())

    private fun pill(icon: Int, text: String, fill: Int, fg: Int, outline: Int = 0, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        background = Ui.pressable(this@MainActivity, fill, 24f, outline)
        isClickable = true
        setOnClickListener { onClick() }
        pressEffect()
        addView(ImageView(this@MainActivity).apply {
            setImageResource(icon)
            setColorFilter(fg)
        }, LinearLayout.LayoutParams(d(20), d(20)))
        addView(label(this@MainActivity, text, 14.5f, fg, medium = true), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = d(8) })
    }

    private fun buildSwitcher() {
        val p = Ui.p
        switcherTitle = label(this, "Tabs", 28f, p.text, weight = 700)
        switcherCount = label(this, "1 open", 13.5f, p.muted)

        val closeAll = label(this, "Close all", 14f, p.accent, medium = true).apply {
            setPadding(d(14), d(10), d(14), d(10))
            background = Ui.pressable(this@MainActivity, Color.TRANSPARENT, 18f)
            setOnClickListener {
                premiumDialog(
                    title = "Close all tabs?",
                    message = "Every open tab is closed, and incognito tabs are wiped.",
                    positive = "Close all",
                    destructive = true,
                    onPositive = { closeAllTabs() },
                )
            }
        }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(switcherTitle)
            addView(switcherCount, LinearLayout.LayoutParams(-2, -2).apply { topMargin = d(4) })
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
            addView(closeAll)
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(pill(R.drawable.ic_incognito, "Incognito", INCOGNITO_PILL, Color.WHITE, 0xFF2B3142.toInt()) { openNewTab(incognito = true) }, LinearLayout.LayoutParams(0, d(48), 1f).apply { rightMargin = d(6) })
            addView(pill(R.drawable.ic_add, "New tab", p.accent, p.onAccent) { openNewTab() }, LinearLayout.LayoutParams(0, d(48), 1f).apply { leftMargin = d(6) })
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(20), d(14), d(14), d(8))
            addView(titleRow)
            addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = d(16); rightMargin = d(6) })
        }
        switcherList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(14), d(8), d(14), d(24))
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(switcherList, ViewGroup.LayoutParams(-1, -2))
        }
        switcher = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
            visibility = View.GONE
            isClickable = true // swallow touches so the page underneath is not triggered
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }

    private fun letterAvatar(text: String, incognito: Boolean): View {
        val letter = text.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "•"
        if (incognito) {
            return ImageView(this).apply {
                setImageResource(R.drawable.ic_incognito)
                setColorFilter(Color.WHITE)
                setPadding(d(4), d(4), d(4), d(4))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFF7C5CD6.toInt())
                }
            }
        }
        return label(this, letter, 12f, Color.WHITE, medium = true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(avatarColors[Math.abs(text.hashCode()) % avatarColors.size])
            }
        }
    }

    private fun thumbView(tab: Tab, incognito: Boolean): View {
        val p = Ui.p
        val frame = FrameLayout(this).apply {
            background = Ui.rounded(this@MainActivity, if (incognito) 0xFF11141C.toInt() else p.surface2, 14f)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, Ui.dpf(this@MainActivity, 14f))
                }
            }
        }
        val bmp = tab.thumb
        when {
            bmp != null && !incognito -> frame.addView(
                ImageView(this).apply {
                    setImageBitmap(bmp)
                    scaleType = ImageView.ScaleType.MATRIX
                    // Show the top of the page, scaled to the card's width.
                    addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
                        val w = r - l
                        if (w > 0) {
                            val m = Matrix()
                            val s = w.toFloat() / bmp.width
                            m.setScale(s, s)
                            (v as ImageView).imageMatrix = m
                        }
                    }
                },
                FrameLayout.LayoutParams(-1, -1),
            )
            incognito -> frame.addView(
                ImageView(this).apply {
                    setImageResource(R.drawable.ic_incognito)
                    setColorFilter(0xFF566074.toInt())
                },
                FrameLayout.LayoutParams(d(44), d(44), Gravity.CENTER),
            )
            else -> frame.addView(
                ImageView(this).apply { setImageResource(R.drawable.ic_launcher_foreground) },
                FrameLayout.LayoutParams(d(96), d(96), Gravity.CENTER),
            )
        }
        return frame
    }

    private fun tabCard(tab: Tab): View {
        val p = Ui.p
        val selected = tab === current
        val inc = tab.incognito
        val textColor = if (inc) Color.WHITE else p.text
        val muted = if (inc) 0xFFA7B0C0.toInt() else p.muted
        val domain = if (isRealPage(tab.url)) Protector.extractDomain(tab.url).removePrefix("www.") else ""
        val title = tab.title.ifBlank { domain.ifEmpty { if (inc) "Incognito tab" else "New tab" } }

        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(this@MainActivity, title, 13f, textColor, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(
                label(this@MainActivity, domain.ifEmpty { if (inc) "Private" else "Start page" }, 11f, muted).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = d(2) },
            )
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(letterAvatar(domain.ifEmpty { title }, inc), LinearLayout.LayoutParams(d(26), d(26)).apply { leftMargin = d(10); rightMargin = d(8) })
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            addView(iconButton(R.drawable.ic_close, "Close tab", muted, 36) { closeTab(tab) }, LinearLayout.LayoutParams(d(38), d(38)))
        }
        val outline = if (selected) p.accent else if (inc) 0xFF2B3142.toInt() else p.border
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(this@MainActivity, if (inc) INCOGNITO_PILL else p.surface, 20f, outline, if (selected) 2f else 1f)
            elevation = d(2).toFloat()
            isClickable = true
            setOnClickListener {
                selectTab(tab)
                hideSwitcher()
            }
            pressEffect()
            addView(top, LinearLayout.LayoutParams(-1, d(48)))
            addView(thumbView(tab, inc), LinearLayout.LayoutParams(-1, d(150)).apply { setMargins(d(6), 0, d(6), d(6)) })
        }
    }

    private fun renderSwitcher() {
        switcherCount.text = if (tabs.size == 1) "1 open" else "${tabs.size} open"
        switcherList.removeAllViews()
        var row: LinearLayout? = null
        tabs.forEachIndexed { i, tab ->
            if (i % 2 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                switcherList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = d(12) })
            }
            row?.addView(
                tabCard(tab),
                LinearLayout.LayoutParams(0, -2, 1f).apply { if (i % 2 == 0) rightMargin = d(6) else leftMargin = d(6) },
            )
        }
        if (tabs.size % 2 == 1) row?.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = d(6) })
    }

    private fun toggleSwitcher() {
        if (switcher.visibility == View.VISIBLE) hideSwitcher() else showSwitcher()
    }

    private fun showSwitcher() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(urlBar.windowToken, 0)
        urlBar.clearFocus()
        captureThumb(current)
        renderSwitcher()
        switcher.alpha = 0f
        switcher.translationY = d(24).toFloat()
        switcher.visibility = View.VISIBLE
        switcher.animate().alpha(1f).translationY(0f).setDuration(200).start()
    }

    private fun hideSwitcher() {
        if (switcher.visibility != View.VISIBLE) return
        switcher.animate().alpha(0f).translationY(d(24).toFloat()).setDuration(150).withEndAction {
            switcher.visibility = View.GONE
        }.start()
    }

    /** A small picture of the page, shown on its card in the tab switcher. Never taken for incognito tabs. */
    private fun captureThumb(tab: Tab) {
        if (tab.incognito || tab.closed || tab.web.parent == null) return
        val w = tab.web.width
        val h = tab.web.height
        if (w <= 0 || h <= 0) return
        try {
            val scale = 0.4f
            val bmp = Bitmap.createBitmap((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.scale(scale, scale)
            tab.web.draw(canvas)
            tab.thumb = bmp
        } catch (_: Throwable) {
            // no picture: the card shows its placeholder instead
        }
    }

    // ---------------------------------------------------------------- navigation and menu

    private fun go(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        val url = when {
            text.startsWith("https://") -> text
            text.startsWith("http://") -> "https://" + text.removePrefix("http://") // HTTPS only
            text.contains(' ') || !text.contains('.') -> "https://www.google.com/search?q=" + Uri.encode(text)
            else -> "https://$text"
        }
        current.web.loadUrl(url)
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(urlBar.windowToken, 0)
        urlBar.clearFocus()
        current.web.requestFocus()
    }

    /** Turns dark mode on or off and redraws the whole app in the new theme, keeping every tab. */
    private fun setDarkMode(on: Boolean) {
        Ui.setDark(this, on)
        rebuildUi()
    }

    // ---------------------------------------------------------------- desktop site and text size

    private fun textZoomPercent(): Int =
        BrowseMode.normalizeTextSize(getSharedPreferences("browser", MODE_PRIVATE).getInt("textZoom", 100))

    /** Websites use the chosen text size. The app's own pages and error pages always stay at 100%. */
    private fun applyTextZoom(tab: Tab, url: String = tab.url) {
        if (tab.closed) return
        tab.web.settings.textZoom = if (isRealPage(url)) textZoomPercent() else 100
    }

    private fun setTextZoomPercent(percent: Int) {
        getSharedPreferences("browser", MODE_PRIVATE).edit().putInt("textZoom", percent).apply()
        tabs.forEach { applyTextZoom(it) }
    }

    /**
     * A computer layout is wider than the screen. Android only applies a page's starting zoom at the very first layout,
     * which happens before the "Desktop site" script has widened the page, so zoom out here once the page has loaded
     * until the whole page width fits. Pinching afterwards works as usual.
     */
    private fun fitDesktopPage(tab: Tab) {
        if (!tab.desktop || tab.closed) return
        tab.web.evaluateJavascript(
            "(function(){return document.documentElement.clientWidth+','+(window.visualViewport?window.visualViewport.scale:1)})()",
        ) { result ->
            if (!tab.desktop || tab.closed) return@evaluateJavascript
            val parts = result?.trim('"')?.split(',') ?: return@evaluateJavascript
            val layoutWidth = parts.getOrNull(0)?.toFloatOrNull() ?: return@evaluateJavascript
            val scale = parts.getOrNull(1)?.toFloatOrNull() ?: return@evaluateJavascript
            val screenWidth = tab.web.width / resources.displayMetrics.density
            if (layoutWidth < 600f || screenWidth <= 0f || scale <= 0f) return@evaluateJavascript // not a wide page
            val factor = (screenWidth / layoutWidth) / scale
            if (factor in 0.97f..1.03f) return@evaluateJavascript // already fits
            tab.web.zoomBy(factor.coerceIn(0.05f, 1f))
        }
    }

    /** Turns "Desktop site" on or off for one tab and reloads it, so the website sends the matching layout. */
    private fun setDesktopSite(tab: Tab, on: Boolean) {
        tab.desktop = on
        tab.web.settings.userAgentString =
            if (on) BrowseMode.desktopUserAgent(android.webkit.WebSettings.getDefaultUserAgent(this)) else null // null = the normal phone identity
        // The newer browser hints ("Sec-CH-UA-Mobile" and navigator.userAgentData) are separate from the identity text:
        // without this a site still sees "mobile: yes" and serves the phone layout.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            try {
                val settings = tab.web.settings
                if (on) {
                    val current = androidx.webkit.WebSettingsCompat.getUserAgentMetadata(settings)
                    if (tab.normalUaMeta == null) tab.normalUaMeta = current
                    androidx.webkit.WebSettingsCompat.setUserAgentMetadata(
                        settings,
                        androidx.webkit.UserAgentMetadata.Builder(current)
                            // The brand list says "Android WebView", which gives away an embedded browser: call it Chrome.
                            .setBrandVersionList(
                                current.brandVersionList.map {
                                    if (it.brand == "Android WebView") {
                                        androidx.webkit.UserAgentMetadata.BrandVersion.Builder()
                                            .setBrand("Google Chrome")
                                            .setMajorVersion(it.majorVersion)
                                            .setFullVersion(it.fullVersion)
                                            .build()
                                    } else it
                                },
                            )
                            .setMobile(false)
                            .setPlatform("Linux")
                            .setPlatformVersion("6.5.0")
                            .setModel("")
                            .setArchitecture("x86")
                            .setBitness(64)
                            .build(),
                    )
                } else tab.normalUaMeta?.let { androidx.webkit.WebSettingsCompat.setUserAgentMetadata(settings, it) }
            } catch (_: Exception) {
            }
        }
        tab.desktopScript?.remove()
        tab.desktopScript = null
        if (on && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            tab.desktopScript = WebViewCompat.addDocumentStartJavaScript(tab.web, BrowseMode.desktopScript(ASSET_HOST), setOf("*"))
        }
        tab.web.reload()
    }

    private fun showTextSizeSheet() {
        val p = Ui.p
        val chosen = textZoomPercent()
        var sheet: Dialog? = null
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(label(this, "Text size", 22f, p.text, weight = 700), LinearLayout.LayoutParams(-2, -2).apply { setMargins(d(14), d(4), d(14), 0) })
        column.addView(
            label(this, "For text on websites. You can also pinch a page to zoom it.", 13.5f, p.muted),
            LinearLayout.LayoutParams(-2, -2).apply { setMargins(d(14), d(4), d(14), d(12)) },
        )
        BrowseMode.TEXT_SIZES.forEach { percent ->
            // Both need a fixed size: a bare View with no size would grow to fill the whole row.
            val trailing: View = if (percent == chosen) {
                ImageView(this).apply {
                    setImageResource(R.drawable.ic_check)
                    setColorFilter(p.accent)
                    layoutParams = LinearLayout.LayoutParams(d(20), d(20))
                }
            } else View(this).apply { layoutParams = LinearLayout.LayoutParams(d(20), d(20)) }
            column.addView(sheetRow(R.drawable.ic_text_size, BrowseMode.textSizeName(percent), "$percent%", trailing = trailing, onClick = {
                sheet?.dismiss()
                setTextZoomPercent(percent)
            }))
        }
        sheet = bottomSheet(column)
    }

    private fun rebuildUi() {
        val wasSwitcherOpen = ::switcher.isInitialized && switcher.visibility == View.VISIBLE
        buildUi()
        if (::current.isInitialized) selectTab(current)
        tabs.forEach { applyWebTheme(it) }
        if (wasSwitcherOpen) showSwitcher()
    }

    /** Dark pages: our own start pages follow the theme, and websites get darkened where Android allows it. */
    private fun applyWebTheme(tab: Tab) {
        if (tab.closed) return
        val theme = if (Ui.p.dark) "dark" else "light"
        if (tab.url.startsWith(WEB_BASE + "home.html")) {
            tab.web.evaluateJavascript("document.documentElement.setAttribute('data-theme','$theme')", null)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            androidx.webkit.WebSettingsCompat.setAlgorithmicDarkeningAllowed(tab.web.settings, Ui.p.dark)
        }
    }

    private fun quickAction(icon: Int, text: String, enabled: Boolean = true, onClick: () -> Unit): View {
        val p = Ui.p
        val circle = FrameLayout(this).apply {
            background = Ui.pressable(this@MainActivity, p.accentSoft, 28f)
            addView(ImageView(this@MainActivity).apply {
                setImageResource(icon)
                setColorFilter(p.accent)
            }, FrameLayout.LayoutParams(d(24), d(24), Gravity.CENTER))
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            alpha = if (enabled) 1f else 0.4f
            isEnabled = enabled
            if (enabled) {
                isClickable = true
                setOnClickListener { onClick() }
                pressEffect()
            }
            addView(circle, LinearLayout.LayoutParams(d(56), d(56)))
            addView(label(this@MainActivity, text, 12f, p.text, medium = true), LinearLayout.LayoutParams(-2, -2).apply { topMargin = d(8) })
        }
    }

    private fun sheetRow(icon: Int, title: String, subtitle: String? = null, destructive: Boolean = false, trailing: View? = null, onClick: (() -> Unit)? = null): View {
        val p = Ui.p
        val tint = if (destructive) p.danger else p.accent
        val soft = if (destructive) ((p.danger and 0x00FFFFFF) or 0x26000000) else p.accentSoft
        val iconBox = FrameLayout(this).apply {
            background = Ui.rounded(this@MainActivity, soft, 14f)
            addView(ImageView(this@MainActivity).apply {
                setImageResource(icon)
                setColorFilter(tint)
            }, FrameLayout.LayoutParams(d(20), d(20), Gravity.CENTER))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(this@MainActivity, title, 15.5f, if (destructive) p.danger else p.text, medium = true))
            if (subtitle != null) addView(label(this@MainActivity, subtitle, 12.5f, p.muted), LinearLayout.LayoutParams(-2, -2).apply { topMargin = d(2) })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = d(60)
            setPadding(d(12), d(8), d(14), d(8))
            background = Ui.pressable(this@MainActivity, Color.TRANSPARENT, 18f)
            if (onClick != null) {
                isClickable = true
                setOnClickListener { onClick() }
            }
            addView(iconBox, LinearLayout.LayoutParams(d(40), d(40)))
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = d(14) })
            if (trailing != null) addView(trailing)
            else if (onClick != null) addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_chevron)
                setColorFilter(p.muted)
            }, LinearLayout.LayoutParams(d(20), d(20)))
        }
    }

    private fun showMenu() {
        val p = Ui.p
        val st = settingsFor(current.incognito)
        val onPage = isRealPage(current.url)
        val paused = st.optBoolean("paused")
        var sheet: Dialog? = null
        fun then(block: () -> Unit): () -> Unit = {
            sheet?.dismiss()
            block()
        }

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val quick = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(d(4), d(6), d(4), d(14))
            weightSum = 4f
        }
        fun addQuick(v: View) = quick.addView(v, LinearLayout.LayoutParams(0, -2, 1f))
        addQuick(quickAction(R.drawable.ic_add, "New tab", onClick = then { openNewTab() }))
        addQuick(quickAction(R.drawable.ic_incognito, "Incognito", onClick = then { openNewTab(incognito = true) }))
        addQuick(quickAction(R.drawable.ic_share, "Share", enabled = onPage, onClick = then {
            startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, current.url),
                    "Share page",
                ),
            )
        }))
        addQuick(quickAction(R.drawable.ic_home, "Home", onClick = then {
            hideSwitcher()
            current.web.loadUrl(if (current.incognito) INCOGNITO_URL else homeUrl())
        }))
        column.addView(quick)
        column.addView(View(this).apply { setBackgroundColor(p.border) }, LinearLayout.LayoutParams(-1, 1).apply { setMargins(d(10), 0, d(10), d(6)) })

        if (onPage) column.addView(sheetRow(R.drawable.ic_shield, "Privacy for this site", "Choose how this site sees your location", onClick = then { openSitePopup() }))
        if (onPage) {
            val pinned = Shortcuts.contains(current.url)
            column.addView(sheetRow(
                if (pinned) R.drawable.ic_bookmark_done else R.drawable.ic_bookmark,
                if (pinned) "On your start page" else "Add to start page",
                if (pinned) "Tap to remove this shortcut" else "Pin this site as a shortcut",
                onClick = then { togglePinned(current) },
            ))
        }
        column.addView(sheetRow(R.drawable.ic_history, "History", "Pages you have visited", onClick = then {
            startActivity(Intent(this, HistoryActivity::class.java))
        }))
        column.addView(sheetRow(R.drawable.ic_settings, "Options", "Privacy levels, fixed and saved locations", onClick = then { openPage("options.html") }))
        column.addView(sheetRow(R.drawable.ic_lock, "App permissions", "Camera, photos, location and more", onClick = then {
            startActivity(
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.fromParts("package", packageName, null)),
            )
        }))
        column.addView(sheetRow(R.drawable.ic_help, "Help", "Questions and answers", onClick = then { openPage("faq.html#general") }))
        column.addView(sheetRow(R.drawable.ic_license, "Open source licenses", "Software used in this app", onClick = then {
            startActivity(Intent(this, LicensesActivity::class.java))
        }))

        column.addView(sheetRow(R.drawable.ic_text_size, "Text size", BrowseMode.textSizeName(textZoomPercent()), onClick = then { showTextSizeSheet() }))
        if (onPage) {
            val desktopSwitch = android.widget.Switch(this).apply {
                isChecked = current.desktop
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, p.muted))
                trackTintList = ColorStateList(states, intArrayOf(p.accent, p.border))
                setOnCheckedChangeListener { _, on ->
                    sheet?.dismiss()
                    setDesktopSite(current, on)
                }
            }
            column.addView(sheetRow(R.drawable.ic_desktop, "Desktop site", if (current.desktop) "On: showing the computer version" else "Off", trailing = desktopSwitch, onClick = null).apply {
                isClickable = true
                setOnClickListener { desktopSwitch.toggle() }
            })
        }

        val darkSwitch = android.widget.Switch(this).apply {
            isChecked = p.dark
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, p.muted))
            trackTintList = ColorStateList(states, intArrayOf(p.accent, p.border))
            setOnCheckedChangeListener { _, on ->
                sheet?.dismiss()
                setDarkMode(on)
            }
        }
        column.addView(sheetRow(if (p.dark) R.drawable.ic_moon else R.drawable.ic_sun, "Dark mode", if (p.dark) "On" else "Off", trailing = darkSwitch, onClick = null).apply {
            isClickable = true
            setOnClickListener { darkSwitch.toggle() }
        })
        column.addView(sheetRow(R.drawable.ic_delete, "Clear browsing data", "Choose what to clear and for how long", destructive = true, onClick = then {
            showClearDataSheet {
                applyPendingSessionReset()
            }
        }))

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(column, ViewGroup.LayoutParams(-1, -2))
        }
        sheet = bottomSheet(scroll)
    }

    // ---------------------------------------------------------------- start-page shortcuts

    /** Redraws every start page that is open, so a change shows straight away. */
    private fun refreshHomeTabs() {
        tabs.filter { !it.closed && it.url.startsWith(WEB_BASE + "home.html") }.forEach { it.web.loadUrl(homeUrl()) }
    }

    private fun handleShortcutRequest(action: String, index: Int) {
        when (action) {
            "add" -> showShortcutEditor(null)
            "menu" -> showShortcutMenu(index)
        }
    }

    private fun togglePinned(tab: Tab) {
        val url = tab.url.substringBefore('#')
        if (Shortcuts.contains(url)) {
            Shortcuts.removeUrl(url)
            Toast.makeText(this, "Removed from your start page", Toast.LENGTH_SHORT).show()
        } else {
            val message = when (Shortcuts.add(null, url)) {
                Shortcuts.Result.OK -> "Added to your start page"
                Shortcuts.Result.FULL -> "Your start page is full. Remove a shortcut first."
                Shortcuts.Result.DUPLICATE -> "Already on your start page"
                Shortcuts.Result.INVALID -> "This page cannot be added"
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
        refreshHomeTabs()
    }

    private fun showShortcutEditor(index: Int?) {
        val existing = index?.let { Shortcuts.all().getOrNull(it) }
        if (index != null && existing == null) return
        formDialog(
            title = if (existing == null) "New shortcut" else "Edit shortcut",
            labels = listOf("Name", "Address"),
            hints = listOf("Optional", "example.com"),
            initial = listOf(existing?.title ?: "", existing?.url ?: ""),
            positive = if (existing == null) "Add" else "Save",
        ) { values ->
            val result = if (index == null) Shortcuts.add(values[0], values[1]) else Shortcuts.update(index, values[0], values[1])
            when (result) {
                Shortcuts.Result.OK -> {
                    refreshHomeTabs()
                    null
                }
                Shortcuts.Result.INVALID -> "Enter a web address, like example.com"
                Shortcuts.Result.DUPLICATE -> "That site is already on your start page"
                Shortcuts.Result.FULL -> "Your start page is full. Remove a shortcut first."
            }
        }
    }

    private fun showShortcutMenu(index: Int) {
        val item = Shortcuts.all().getOrNull(index) ?: return
        val p = Ui.p
        var sheet: Dialog? = null
        fun then(block: () -> Unit): () -> Unit = {
            sheet?.dismiss()
            block()
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(label(this, item.title, 22f, p.text, weight = 700), LinearLayout.LayoutParams(-2, -2).apply { setMargins(d(14), d(4), d(14), 0) })
        column.addView(label(this, ShortcutUtil.hostOf(item.url), 13.5f, p.muted), LinearLayout.LayoutParams(-2, -2).apply { setMargins(d(14), d(4), d(14), d(12)) })
        column.addView(sheetRow(R.drawable.ic_edit, "Edit", "Change the name or address", onClick = then { showShortcutEditor(index) }))
        column.addView(sheetRow(R.drawable.ic_delete, "Remove", "Take it off your start page", destructive = true, onClick = then {
            Shortcuts.remove(index)
            refreshHomeTabs()
            Toast.makeText(this, "Removed ${item.title}", Toast.LENGTH_SHORT).show()
        }))
        column.addView(sheetRow(R.drawable.ic_refresh, "Reset shortcuts", "Bring back the original set", onClick = then {
            Shortcuts.reset()
            refreshHomeTabs()
            Toast.makeText(this, "Shortcuts reset", Toast.LENGTH_SHORT).show()
        }))
        sheet = bottomSheet(column)
    }

    private fun stateExtras(i: Intent): Intent =
        i.putExtra(LocalWebActivity.EXTRA_CALL_URL, if (isRealPage(current.url)) current.url else "")
            .putExtra(LocalWebActivity.EXTRA_API_CALLS, current.apiCalls)

    private fun isRealPage(url: String) = url.startsWith("https://") && !url.startsWith(WEB_BASE)

    /** The per-site privacy sheet: pick how this site (or, on the start page, every site) sees your location. */
    private fun openSitePopup() {
        val p = Ui.p
        val st = settingsFor(current.incognito)
        val onPage = isRealPage(current.url)
        val domain = if (onPage) Protector.extractDomain(current.url) else ""
        val paused = st.optBoolean("paused")
        val active = Protector.levelFor(st, domain)
        val levels = st.getJSONObject("levels")
        var sheet: Dialog? = null

        fun radius(key: String): String {
            val m = levels.optJSONObject(key)?.optDouble("radius", 0.0) ?: 0.0
            return if (m >= 1000) "%.1f km".format(m / 1000).replace(".0 km", " km") else "${m.toInt()} m"
        }
        val options = listOf(
            Triple("low", "Low", "Close to you, within about ${radius("low")}"),
            Triple("medium", "Medium", "Blurred by about ${radius("medium")}"),
            Triple("high", "High", "Blurred by about ${radius("high")}"),
            Triple("fixed", "Fixed location", "Always the place you chose in Options"),
            Triple("real", "Real location", "No protection for this site"),
        )

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(
            label(this, "Location privacy", 22f, p.text, medium = true),
            LinearLayout.LayoutParams(-2, -2).apply { setMargins(d(14), d(4), d(14), 0) },
        )
        column.addView(
            label(this, if (onPage) domain.removePrefix("www.") else "Applies to every site", 13.5f, p.muted),
            LinearLayout.LayoutParams(-2, -2).apply { setMargins(d(14), d(4), d(14), d(12)) },
        )
        if (paused) {
            column.addView(
                label(this, "KNOTLOCATE is paused, so sites currently see your real location.", 13f, p.warn, medium = true).apply {
                    background = Ui.rounded(this@MainActivity, p.surface2, 14f)
                    setPadding(d(14), d(10), d(14), d(10))
                },
                LinearLayout.LayoutParams(-1, -2).apply { setMargins(d(6), 0, d(6), d(10)) },
            )
        }

        for ((key, title, sub) in options) {
            val selected = key == active
            val tint = if (key == "real") p.warn else p.accent
            val check = FrameLayout(this).apply {
                background = if (selected) Ui.rounded(this@MainActivity, tint, 12f) else Ui.rounded(this@MainActivity, Color.TRANSPARENT, 12f, p.border, 2f)
                if (selected) addView(ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_check)
                    setColorFilter(if (key == "real") Color.WHITE else p.onAccent)
                }, FrameLayout.LayoutParams(d(16), d(16), Gravity.CENTER))
            }
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(this@MainActivity, title, 15.5f, p.text, medium = true))
                addView(label(this@MainActivity, sub, 12.5f, p.muted), LinearLayout.LayoutParams(-2, -2).apply { topMargin = d(2) })
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(d(14), d(12), d(14), d(12))
                background = Ui.pressable(this@MainActivity, if (selected) p.accentSoft else Color.TRANSPARENT, 18f)
                isClickable = true
                setOnClickListener {
                    if (onPage && current.incognito) IncognitoSettings.setLevel(domain, key) else LGStore.mutate { cur ->
                        if (onPage) {
                            val per = cur.getJSONObject("domainLevel")
                            if (key == cur.getString("defaultLevel")) per.remove(domain) else per.put(domain, key)
                        } else {
                            cur.put("defaultLevel", key)
                        }
                    }
                    refreshIndicator()
                    sheet?.dismiss()
                    if (key == "fixed") {
                        Toast.makeText(this@MainActivity, "Set the place in Options, Fixed Location", Toast.LENGTH_SHORT).show()
                    }
                }
                addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                addView(check, LinearLayout.LayoutParams(d(24), d(24)))
            }
            column.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = d(4) })
        }

        column.addView(View(this).apply { setBackgroundColor(p.border) }, LinearLayout.LayoutParams(-1, 1).apply { setMargins(d(10), d(8), d(10), d(4)) })
        column.addView(sheetRow(R.drawable.ic_map, "Fixed location and options", "Choose the place sites will see", onClick = {
            sheet?.dismiss()
            openPage("options.html#fixedPos")
        }))
        column.addView(sheetRow(if (paused) R.drawable.ic_play else R.drawable.ic_pause, if (paused) "Resume protection" else "Pause protection", if (paused) "Protect your location again" else "Sites see your real location", onClick = {
            sheet?.dismiss()
            val now = LGStore.mutate { cur ->
                val value = !cur.optBoolean("paused")
                cur.put("paused", value)
                value
            }
            refreshIndicator()
            Toast.makeText(this, if (now) "KNOTLOCATE paused" else "KNOTLOCATE resumed", Toast.LENGTH_SHORT).show()
        }))

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(column, ViewGroup.LayoutParams(-1, -2))
        }
        sheet = bottomSheet(scroll)
    }

    private fun openPage(page: String) =
        startActivity(stateExtras(Intent(this, PageActivity::class.java).putExtra(LocalWebActivity.EXTRA_PAGE, page)))

    private fun setEnabledLook(v: View, enabled: Boolean) {
        v.alpha = if (enabled) 1f else 0.35f
        v.isEnabled = enabled
    }

    /** Refresh everything that depends on the current tab. */
    private fun syncUi() {
        if (!urlBar.hasFocus()) urlBar.setText(displayUrl(current))
        progress.progress = current.progress
        progress.visibility = if (current.loading) View.VISIBLE else View.INVISIBLE
        applyTheme()
        syncTabCount()
        refreshIndicator()
    }

    /** Incognito tabs get a darker top bar and an "Incognito" label; everything else follows the chosen theme. */
    private fun applyTheme() {
        val p = Ui.p
        val inc = current.incognito
        val barBg = if (inc) INCOGNITO_BG else p.bg
        val pill = if (inc) INCOGNITO_PILL else p.surface
        val text = if (inc) Color.WHITE else p.text
        val muted = if (inc) 0xFFA7B0C0.toInt() else p.muted
        topBar.setBackgroundColor(barBg)
        urlRow.background = Ui.rounded(this, pill, 26f, if (inc) 0xFF2B3142.toInt() else p.border)
        urlBar.setTextColor(text)
        urlBar.setHintTextColor(muted)
        reloadButton.setColorFilter(muted)
        barIconViews.forEach { it.setColorFilter(text) }
        tabsCount.setTextColor(text)
        incognitoBadge.visibility = if (inc) View.VISIBLE else View.GONE
        Ui.systemBars(this, barBg, p.bg)
        updateLeadingIcon()
    }

    private fun refreshIndicator() {
        if (!::current.isInitialized) return
        val p = Ui.p
        val st = settingsFor(current.incognito)
        val onPage = isRealPage(current.url)
        val domain = if (onPage) Protector.extractDomain(current.url) else ""
        val paused = st.optBoolean("paused")
        val level = Protector.levelFor(st, domain)

        // Privacy slot: short state label; accent teal = a protected location is shared (the app's own brand colour, not a
        // separate green), amber = real location, grey = paused
        val (text, color) = when {
            paused -> "Paused" to p.muted
            level == "real" -> "Real" to p.warn
            level == "fixed" -> "Fixed" to p.accent
            else -> level.replaceFirstChar { it.uppercase() } to p.accent
        }
        privacyLabel.text = text
        privacyLabel.setTextColor(color)
        privacyIcon.setImageResource(if (paused || level == "real") R.drawable.ic_shield else R.drawable.ic_shield_check)
        privacyIcon.setColorFilter(color) // a line icon like the others; its colour is the state
        privacyOrb.contentDescription = "Location privacy: " + Protector.title(st, domain)

        badge.text = current.apiCalls.toString()
        badge.visibility = if (current.apiCalls > 0) View.VISIBLE else View.GONE

        setEnabledLook(backItem, current.web.canGoBack())
        setEnabledLook(forwardItem, current.web.canGoForward())
        updateLeadingIcon()
        reloadButton.setImageResource(if (current.loading) R.drawable.ic_close else R.drawable.ic_refresh)
        reloadButton.contentDescription = if (current.loading) "Stop loading" else "Reload"
    }

    private fun errorPage(failingUrl: String, description: String): String {
        val p = Ui.p
        fun hex(c: Int) = String.format("#%06X", 0xFFFFFF and c)
        val safeUrl = WebPolicy.escapeHtml(failingUrl)
        val safeDesc = WebPolicy.escapeHtml(description)
        return """
            <html><head><meta name="viewport" content="width=device-width, initial-scale=1">
            <style>@font-face{font-family:'KL Sans';src:url('fonts/PlusJakartaSans.ttf');font-weight:200 800}body{font-family:'KL Sans',sans-serif;margin:0;padding:48px 28px;color:${hex(p.text)};background:${hex(p.bg)};line-height:1.55}
            h1{font-size:1.45em;margin:0 0 6px}.d{color:${hex(p.muted)};word-break:break-all;font-size:.92em}
            .c{background:${hex(p.surface)};border:1px solid ${hex(p.border)};border-radius:20px;padding:22px}
            a.b{display:inline-block;margin-top:18px;padding:12px 26px;background:${hex(p.accent)};color:${hex(p.onAccent)};
            border-radius:24px;text-decoration:none;font-weight:600}</style></head>
            <body><div class="c"><h1>Can't open this page</h1><p class="d">$safeUrl</p><p>$safeDesc</p>
            <a class="b" href="$safeUrl">Try again</a></div></body></html>
        """.trimIndent()
    }

    // ---------------------------------------------------------------- WebView and geolocation bridge

    private fun setupWebView(tab: Tab) {
        val web = tab.web
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportMultipleWindows(true) // target=_blank and user-initiated window.open become tabs
            javaScriptCanOpenWindowsAutomatically = false // script popups without a user gesture stay blocked
            // Camera previews and video pages start playing by themselves. WebView's default blocks that even for
            // muted video, and the block is decided when the page creates the video, so it has to be off from the start.
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW // like Chrome: no insecure content on HTTPS pages
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) safeBrowsingEnabled = true // Google Safe Browsing, as in Chrome
        }
        val cookies = (if (tab.incognito) androidx.webkit.ProfileStore.getInstance().getProfile(INCOGNITO_PROFILE)?.cookieManager else null)
            ?: android.webkit.CookieManager.getInstance()
        cookies.setAcceptThirdPartyCookies(web, false)
        val loader = assetLoader(this)
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url
                if (request.isForMainFrame) tab.requested = u.toString()
                if (u.host.equals(ASSET_HOST, ignoreCase = true) && WebPolicy.isForgedStartPage(u.path, u.getQueryParameter("k"), START_KEY)) {
                    return WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream("Blocked".toByteArray()))
                }
                return loader.shouldInterceptRequest(u)
            }

            // Without this the whole app is closed when a page's process dies.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                view.post { recoverTab(tab) }
                return true
            }

            // Chrome-style Safe Browsing warning (the WebView shows the red page): no padlock while it is up.
            override fun onSafeBrowsingHit(
                view: WebView,
                request: WebResourceRequest,
                threatType: Int,
                callback: android.webkit.SafeBrowsingResponse,
            ) {
                tab.warning = true
                callback.showInterstitial(true)
                if (tab === current) refreshIndicator()
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                applyTextZoom(tab, url)
                tab.warning = false
                tab.error = false
                tab.lastRecorded = ""
                tab.url = url
                tab.apiCalls = 0
                tab.loading = true
                tab.progress = 0
                if (tab === current) syncUi()
            }

            override fun onPageFinished(view: WebView, url: String) {
                tab.loading = false
                tab.url = url
                recordVisit(tab, url)
                applyWebTheme(tab)
                if (tab.desktop) view.postDelayed({ fitDesktopPage(tab) }, 400)
                view.postDelayed({ if (tab === current && !tab.closed) captureThumb(tab) }, 700)
                if (tab === current) syncUi()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                tab.url = url
                // In-page navigation (single-page sites) happens without a new load: remember those pages too.
                if (!tab.loading) recordVisit(tab, url)
                if (tab === current) refreshIndicator()
            }

            // Certificate problems are never bypassable.
            override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
                handler.cancel()
                // An image or frame with a bad certificate is simply not loaded; only the page itself gets the error.
                if (!WebPolicy.isPageItself(error.url, listOf(tab.requested, view.url, tab.url))) return
                tab.error = true
                view.loadDataWithBaseURL(
                    WEB_BASE,
                    errorPage(error.url ?: "", "This connection is not private: the site's certificate is not trusted."),
                    "text/html",
                    "utf-8",
                    error.url,
                )
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                tab.error = true
                val failing = request.url.toString()
                view.loadDataWithBaseURL(WEB_BASE, errorPage(failing, error.description.toString()), "text/html", "utf-8", failing)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.isForMainFrame) tab.requested = request.url.toString()
                return when (WebPolicy.navigation(request.url.scheme, request.isForMainFrame)) {
                    WebPolicy.Navigation.LOAD -> false
                    WebPolicy.Navigation.UPGRADE -> {
                        view.loadUrl(request.url.buildUpon().scheme("https").build().toString())
                        true
                    }
                    WebPolicy.Navigation.BLOCK -> true // includes every other scheme (intent:, market:, file:, ...)
                }
            }
        }
        // Downloads always ask first, like a normal browser.
        web.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            askDownload(tab, url, userAgent, contentDisposition, mimeType)
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                tab.progress = newProgress
                if (tab === current) progress.progress = newProgress
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                tab.title = title ?: ""
                if (History.enabled && !tab.error && HistoryUtil.shouldRecord(tab.url, tab.incognito)) History.updateTitle(tab.url, tab.title)
                if (switcher.visibility == View.VISIBLE) renderSwitcher()
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                if (!isUserGesture) return false
                val child = createTab(null, select = true, opener = tab) ?: return false
                (resultMsg.obj as WebView.WebViewTransport).webView = child.web
                resultMsg.sendToTarget()
                return true
            }

            // Camera and microphone for sites that ask (video calls, photo and scanner pages): the user is asked
            // for every site, and Android's own permission must be on too. Anything else (MIDI, ...) is refused.
            override fun onPermissionRequest(request: PermissionRequest) {
                handleWebPermission(tab, request)
            }

            // Upload forms: pick a file, or take a photo or video with the camera.
            override fun onShowFileChooser(
                view: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean {
                fileIncognito = tab.incognito
                return startFileChooser(filePathCallback, fileChooserParams)
            }

            // Fullscreen video.
            override fun onShowCustomView(view: View, callback: CustomViewCallback) = showCustomView(view, callback)

            override fun onHideCustomView() = hideCustomView()

            override fun onCloseWindow(window: WebView) {
                tabs.firstOrNull { it.web === window }?.let { closeTab(it) }
            }

            // The page-facing API is replaced by our stub, so a native request means something bypassed it.
            // Always deny: the real location must only be read by this app.
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                callback.invoke(origin, false, false)
            }
        }

        val ok = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        if (!ok) {
            if (!warnedNoProtection) {
                warnedNoProtection = true
                Toast.makeText(
                    this,
                    "Update Android System WebView: location protection is unavailable, so location is blocked on all sites.",
                    Toast.LENGTH_LONG,
                ).show()
            }
            return
        }
        val script = assets.open("inject/geolocation.js").bufferedReader().use { it.readText() }
        val origins = setOf("*")
        WebViewCompat.addDocumentStartJavaScript(web, script, origins)
        WebViewCompat.addWebMessageListener(web, "__lgBridge", origins) { _, message, origin, isMainFrame, replyProxy ->
            onPageMessage(tab, message, replyProxy, origin, isMainFrame)
        }
    }

    private fun onPageMessage(tab: Tab, message: WebMessageCompat, reply: JavaScriptReplyProxy, origin: Uri, isMainFrame: Boolean) {
        val id: Int
        val type: String
        try {
            val request = JSONObject(message.data ?: return)
            type = request.optString("type")
            if (type == "shortcut") {
                // Only the app's own start page, in the top frame, may change shortcuts. Websites can reach this
                // bridge too, so the origin and the page are checked every time.
                val fromStartPage = isMainFrame && origin.host == ASSET_HOST && tab.url.startsWith(WEB_BASE + "home.html")
                if (fromStartPage) {
                    val action = request.optString("action")
                    val index = request.optInt("index", -1)
                    runOnUiThread { handleShortcutRequest(action, index) }
                }
                return
            }
            if (type == "download") {
                // Bytes of a blob: file the user confirmed saving. Accepted only with our one-time nonce.
                val nonce = request.optString("nonce")
                val data = request.optString("data")
                runOnUiThread { handleBlobData(tab, nonce, data) }
                return
            }
            id = request.getInt("id")
        } catch (_: Exception) {
            return
        }
        // The tab may be closed while a dialog or the location fix is pending: never touch a destroyed WebView.
        fun send(json: JSONObject) = runOnUiThread {
            if (tab.closed) return@runOnUiThread
            try {
                reply.postMessage(json.put("id", id).toString())
            } catch (_: Exception) {
            }
        }
        fun fail(code: Int, text: String) =
            send(JSONObject().put("success", false).put("position", JSONObject().put("code", code).put("message", text)))

        // Judged by the frame that sent the message. Embedded frames get nothing.
        val domain = WebPolicy.requester(origin.toString(), isMainFrame)
        if (domain == null) {
            if (type == "permission") send(JSONObject().put("state", "denied")) else fail(1, "User denied Geolocation")
            return
        }

        // navigator.permissions.query('geolocation'): answered from KNOTLOCATE's own state, never counted as a
        // location request. 'granted' = the site gets a position without asking (fixed location) or was allowed.
        if (type == "permission") {
            val state = try {
                val st = settingsFor(tab.incognito)
                val answer = consent.answer(domain, tab.incognito, real = !Protector.isPrivate(st, domain))
                when {
                    Protector.usesFixedWithoutApi(st, domain) -> "granted"
                    answer == true -> "granted"
                    answer == false -> "denied"
                    else -> "prompt"
                }
            } catch (_: Exception) {
                "prompt"
            }
            send(JSONObject().put("state", state))
            return
        }

        runOnUiThread {
            tab.apiCalls++
            if (tab === current) refreshIndicator()
        }

        val now = System.currentTimeMillis()

        // 'fixed' level with fixedPosNoAPI: answer without touching the real location (and without a prompt).
        try {
            val st = settingsFor(tab.incognito)
            if (Protector.usesFixedWithoutApi(st, domain)) {
                send(JSONObject().put("success", true).put("position", Protector.fixedNoApi(st, now)))
                return
            }
        } catch (_: Exception) {
            fail(2, "Position unavailable")
            return
        }

        runOnUiThread {
            askConsent(domain, tab.incognito) { allowed ->
                if (!allowed) {
                    fail(1, "User denied Geolocation")
                    return@askConsent
                }
                ensureOsPermission { granted ->
                    if (!granted) {
                        fail(1, "User denied Geolocation")
                        return@ensureOsPermission
                    }
                    realLocation.get(15000) { loc ->
                        if (loc == null) {
                            fail(2, "Position unavailable")
                            return@get
                        }
                        // Fail closed: if anything goes wrong while protecting (e.g. corrupt settings), the page
                        // gets an error and never the real position, and the app does not crash.
                        try {
                            val real = RealLocation.toReal(loc)
                            val pos = if (tab.incognito) {
                                IncognitoSettings.protect(LGStore.get(), domain, real, System.currentTimeMillis())
                            } else {
                                LGStore.mutate { cur -> Protector.protect(cur, domain, real, System.currentTimeMillis()) }
                            }
                            send(JSONObject().put("success", true).put("position", pos))
                        } catch (_: Exception) {
                            fail(2, "Position unavailable")
                        }
                    }
                }
            }
        }
    }

    private fun settingsFor(incognito: Boolean): JSONObject =
        if (incognito) IncognitoSettings.view(LGStore.get()) else LGStore.get()

    /** Per-site permission dialog (the extension relies on the browser's own dialog for this). */
    private fun askConsent(domain: String, incognito: Boolean, cb: (Boolean) -> Unit) {
        // Normal and incognito decisions are kept apart, so an incognito answer never carries over (or leaks) either way.
        val st = settingsFor(incognito)
        // With protection off (Real or Pause) the site gets the real position, which needs its own answer.
        val real = !Protector.isPrivate(st, domain)
        consent.answer(domain, incognito, real)?.let { cb(it); return }
        val key = "$incognito|$real|$domain"
        val waiters = consentWaiters.getOrPut(key) { mutableListOf() }
        waiters.add(cb)
        if (waiters.size > 1) return // a dialog for this site is already showing

        fun resolve(allow: Boolean) {
            consent.record(domain, incognito, real, allow)
            consentWaiters.remove(key)?.forEach { it(allow) }
        }
        premiumDialog(
            title = if (incognito) "Allow location? (incognito)" else "Allow location?",
            message = "$domain wants your location.\n\n" +
                if (!real) {
                    "KNOTLOCATE will give it a protected location (${Protector.title(st, domain)})."
                } else {
                    "It will get your REAL location (${Protector.title(st, domain)})."
                },
            positive = "Allow",
            negative = "Deny",
            onPositive = { resolve(true) },
            onDismiss = { resolve(false) },
        )
    }

    private fun hasOsPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun ensureOsPermission(cb: (Boolean) -> Unit) {
        if (hasOsPermission()) {
            cb(true)
            return
        }
        permissionWaiters.add(cb)
        if (permissionWaiters.size == 1) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOCATION)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_LOCATION -> {
                val granted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
                val waiters = permissionWaiters.toList()
                permissionWaiters.clear()
                waiters.forEach { it(granted) }
            }
            REQ_MEDIA -> {
                val waiters = mediaWaiters.toList()
                mediaWaiters.clear()
                waiters.forEach { (wanted, cb) -> cb(wanted.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) }
            }
            // REQ_STARTUP: nothing to do. Each feature checks its own permission when a site needs it.
        }
    }

    // ---------------------------------------------------------------- camera and microphone for websites

    private fun ensureAndroidPermissions(wanted: List<String>, cb: (Boolean) -> Unit) {
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            cb(true)
            return
        }
        mediaWaiters.add(Pair(wanted, cb))
        if (mediaWaiters.size == 1) requestPermissions(missing.toTypedArray(), REQ_MEDIA)
    }

    private fun handleWebPermission(tab: Tab, request: PermissionRequest) {
        val resources = request.resources.toSet()
        val wantsCamera = PermissionRequest.RESOURCE_VIDEO_CAPTURE in resources
        val wantsMic = PermissionRequest.RESOURCE_AUDIO_CAPTURE in resources
        val drm = PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID in resources
        val origin = request.origin
        if (tab.closed) return
        if (origin.scheme != "https") { // camera and microphone only for secure pages
            request.deny()
            return
        }
        val site = (if (tab.incognito) "incognito|" else "normal|") + (origin.host ?: "")
        if (!wantsCamera && !wantsMic) {
            // Anything else, such as MIDI, is refused.
            if (drm) askProtectedMedia(tab, request, "$site|protected video") else request.deny()
            return
        }
        val what = when {
            wantsCamera && wantsMic -> "camera and microphone"
            wantsCamera -> "camera"
            else -> "microphone"
        }
        val host = origin.host ?: ""
        val key = (if (tab.incognito) "incognito|" else "normal|") + host + "|" + what

        fun proceed() {
            if (tab.closed) return
            val needed = mutableListOf<String>()
            if (wantsCamera) needed.add(Manifest.permission.CAMERA)
            if (wantsMic) needed.add(Manifest.permission.RECORD_AUDIO)
            ensureAndroidPermissions(needed) { granted ->
                if (tab.closed) return@ensureAndroidPermissions
                if (granted) {
                    val allowed = mutableListOf<String>()
                    if (wantsCamera) allowed.add(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                    if (wantsMic) allowed.add(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                    if (drm && mediaConsent["$site|protected video"] == true) allowed.add(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)
                    request.grant(allowed.toTypedArray())
                } else {
                    Toast.makeText(this, "Turn on the $what permission for KNOTLOCATE in Android settings", Toast.LENGTH_LONG).show()
                    request.deny()
                }
            }
        }

        if (mediaConsent[key] == true) {
            proceed()
            return
        }
        premiumDialog(
            title = if (tab.incognito) "Allow $what? (incognito)" else "Allow $what?",
            message = "$host wants to use your $what.",
            positive = "Allow",
            negative = "Deny",
            onPositive = {
                mediaConsent[key] = true
                proceed()
            },
            onDismiss = { if (!tab.closed) request.deny() },
        )
    }

    /** Protected (DRM) video gives the site an identifier for this device, so it is asked about like the camera. */
    private fun askProtectedMedia(tab: Tab, request: PermissionRequest, key: String) {
        val allow = arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)
        if (mediaConsent[key] == true) {
            request.grant(allow)
            return
        }
        premiumDialog(
            title = if (tab.incognito) "Play protected video? (incognito)" else "Play protected video?",
            message = "${request.origin.host} wants to play protected video. It can then identify this device.",
            positive = "Allow",
            negative = "Deny",
            onPositive = {
                mediaConsent[key] = true
                if (!tab.closed) request.grant(allow)
            },
            onDismiss = { if (!tab.closed) request.deny() },
        )
    }

    // ---------------------------------------------------------------- file uploads (and photos for upload forms)

    private fun startFileChooser(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        fileCallback?.onReceiveValue(null) // a previous chooser that never finished
        fileCallback = callback
        captureFile = null
        captureUri = null

        val accept = params.acceptTypes.filter { it.isNotBlank() }
        val wantsImage = accept.isEmpty() || accept.any { it.startsWith("image") || it == "*/*" }
        val wantsVideo = accept.any { it.startsWith("video") }
        val cameraAllowed = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val cameraIntents = mutableListOf<Intent>()

        // Taking a photo or video for the form needs the camera permission: without it the camera app would crash.
        if (cameraAllowed && (wantsImage || wantsVideo)) {
            val video = wantsVideo && !accept.any { it.startsWith("image") }
            val dir = java.io.File(cacheDir, "captures").apply { mkdirs() }
            val file = java.io.File(dir, (if (fileIncognito) UploadCleaner.INCOGNITO_PREFIX else "") + (if (video) "video_" else "photo_") + System.currentTimeMillis() + if (video) ".mp4" else ".jpg")
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", file)
            captureFile = file
            captureUri = uri
            cameraIntents.add(
                Intent(if (video) MediaStore.ACTION_VIDEO_CAPTURE else MediaStore.ACTION_IMAGE_CAPTURE)
                    .putExtra(MediaStore.EXTRA_OUTPUT, uri)
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }

        val launch = if (params.isCaptureEnabled && cameraIntents.isNotEmpty()) {
            cameraIntents.first() // <input capture>: straight to the camera
        } else {
            Intent(Intent.ACTION_CHOOSER).apply {
                putExtra(Intent.EXTRA_INTENT, params.createIntent())
                putExtra(Intent.EXTRA_TITLE, params.title ?: "Choose a file")
                if (cameraIntents.isNotEmpty()) putExtra(Intent.EXTRA_INITIAL_INTENTS, cameraIntents.toTypedArray())
            }
        }
        return try {
            @Suppress("DEPRECATION")
            startActivityForResult(launch, REQ_FILE)
            true
        } catch (_: Exception) {
            fileCallback = null
            callback.onReceiveValue(null)
            true
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_FILE) {
            val callback = fileCallback
            fileCallback = null
            var result: Array<Uri>? = null
            if (resultCode == RESULT_OK) {
                result = WebChromeClient.FileChooserParams.parseResult(resultCode, data)
                if (result == null) { // the camera wrote straight to our file
                    val file = captureFile
                    val uri = captureUri
                    if (file != null && uri != null && file.exists() && file.length() > 0) result = arrayOf(uri)
                }
            }
            captureFile = null
            captureUri = null
            deliverUpload(callback, result)
            return
        }
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }

    /** Photos are handed to the page without their location. Reading them can take a moment, so not on this thread. */
    private fun deliverUpload(callback: ValueCallback<Array<Uri>>?, chosen: Array<Uri>?) {
        if (callback == null) return
        if (chosen == null) {
            callback.onReceiveValue(null)
            return
        }
        val app = applicationContext
        val incognito = fileIncognito
        Thread {
            val (files, held) = UploadCleaner.clean(app, chosen, incognito)
            runOnUiThread {
                if (held > 0) {
                    Toast.makeText(app, "A photo was not added: its location could not be removed", Toast.LENGTH_LONG).show()
                }
                callback.onReceiveValue(if (files.isEmpty()) null else files)
            }
        }.start()
    }

    // ---------------------------------------------------------------- fullscreen video

    private fun showCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        customView = view
        customViewCallback = callback
        view.setBackgroundColor(Color.BLACK)
        (window.decorView as ViewGroup).addView(view, ViewGroup.LayoutParams(-1, -1))
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    private fun hideCustomView() {
        val view = customView ?: return
        (view.parent as? ViewGroup)?.removeView(view)
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        styleSystemBars(this)
        if (::current.isInitialized) applyTheme()
    }

    // ---------------------------------------------------------------- downloads

    private fun askDownload(tab: Tab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        if (!(url.startsWith("https://") || url.startsWith("blob:") || url.startsWith("data:"))) {
            Toast.makeText(this, "Blocked a download from an insecure address", Toast.LENGTH_LONG).show()
            return
        }
        val name = DownloadUtil.sanitizeFileName(URLUtil.guessFileName(url, contentDisposition, mimeType))
        val source = Protector.extractDomain(tab.url).ifEmpty { "this page" }
        premiumDialog(
            title = "Download file?",
            message = "$name\nfrom $source",
            positive = "Download",
            onPositive = { startDownload(tab, url, userAgent, mimeType, name) },
        )
    }

    private fun startDownload(tab: Tab, url: String, userAgent: String?, mimeType: String?, name: String) {
        when {
            url.startsWith("data:") -> {
                val parts = DownloadUtil.splitDataUrl(url)
                val bytes = parts?.let { decodeDataPayload(it) }
                if (parts == null || bytes == null) {
                    Toast.makeText(this, "Could not save $name", Toast.LENGTH_LONG).show()
                    return
                }
                finishSave(name, parts.mime, bytes)
            }
            url.startsWith("blob:") -> {
                // A blob only exists inside the page: ask the page for its bytes. The answer is accepted only with
                // this one-time nonce, so no other script can inject a file.
                val nonce = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
                tab.pendingBlobNonce = nonce
                tab.pendingBlobName = name
                tab.web.evaluateJavascript(
                    "(function(){var u=${JSONObject.quote(url)},n=${JSONObject.quote(nonce)};" +
                        "fetch(u).then(function(r){return r.blob()}).then(function(b){var f=new FileReader();" +
                        "f.onloadend=function(){try{window.__lgBridge.postMessage(JSON.stringify({type:'download',nonce:n,data:f.result}))}catch(e){}};" +
                        "f.readAsDataURL(b)}).catch(function(){})})();",
                    null,
                )
            }
            else -> {
                val cookies = (if (tab.incognito) androidx.webkit.ProfileStore.getInstance().getProfile(INCOGNITO_PROFILE)?.cookieManager else null)
                    ?: android.webkit.CookieManager.getInstance()
                val cookie = cookies.getCookie(url).orEmpty()
                if (cookie.isEmpty()) {
                    enqueueDownload(url, "", userAgent, mimeType, name)
                    return
                }
                // Android's downloader repeats our headers on every redirect, which could hand this site's cookie to
                // another one. So follow the redirects here first, each with only its own cookies.
                Thread {
                    val final = resolveDownload(url, userAgent) { cookies.getCookie(it).orEmpty() }
                    runOnUiThread {
                        if (final == null) {
                            Toast.makeText(this, "Could not start the download", Toast.LENGTH_LONG).show()
                        } else {
                            enqueueDownload(final, cookies.getCookie(final).orEmpty(), userAgent, mimeType, name)
                        }
                    }
                }.start()
            }
        }
    }

    /** The address the file really comes from, or null if it cannot be reached safely (HTTPS all the way). */
    private fun resolveDownload(start: String, userAgent: String?, cookieFor: (String) -> String): String? {
        var url = start
        repeat(8) {
            val c = try {
                java.net.URL(url).openConnection() as java.net.HttpURLConnection
            } catch (_: Exception) {
                return null
            }
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 15000
                c.readTimeout = 15000
                if (!userAgent.isNullOrEmpty()) c.setRequestProperty("User-Agent", userAgent)
                cookieFor(url).takeIf { it.isNotEmpty() }?.let { c.setRequestProperty("Cookie", it) }
                if (c.responseCode !in 300..399) return url
                val next = java.net.URL(java.net.URL(url), c.getHeaderField("Location") ?: return null)
                if (next.protocol != "https") return null
                url = next.toString()
            } catch (_: Exception) {
                return null
            } finally {
                c.disconnect()
            }
        }
        return null
    }

    private fun enqueueDownload(url: String, cookie: String, userAgent: String?, mimeType: String?, name: String) {
        val request = android.app.DownloadManager.Request(Uri.parse(url))
            .setTitle(name)
            .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
        if (!mimeType.isNullOrEmpty()) request.setMimeType(mimeType)
        if (cookie.isNotEmpty()) request.addRequestHeader("Cookie", cookie)
        if (!userAgent.isNullOrEmpty()) request.addRequestHeader("User-Agent", userAgent)
        try {
            (getSystemService(DOWNLOAD_SERVICE) as android.app.DownloadManager).enqueue(request)
            Toast.makeText(this, "Downloading $name", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Could not start the download", Toast.LENGTH_LONG).show()
        }
    }

    private fun decodeDataPayload(parts: DownloadUtil.DataUrl): ByteArray? = try {
        if (parts.base64) Base64.decode(parts.payload, Base64.DEFAULT) else java.net.URLDecoder.decode(parts.payload, "UTF-8").toByteArray()
    } catch (_: Exception) {
        null
    }

    /** The page answered a confirmed blob download. Ignored unless it carries the nonce we handed out. */
    private fun handleBlobData(tab: Tab, nonce: String, data: String) {
        val expected = tab.pendingBlobNonce
        if (expected == null || expected != nonce) return
        tab.pendingBlobNonce = null
        val parts = DownloadUtil.splitDataUrl(data)
        val bytes = parts?.let { decodeDataPayload(it) }
        if (parts == null || bytes == null) {
            Toast.makeText(this, "Could not save ${tab.pendingBlobName}", Toast.LENGTH_LONG).show()
            return
        }
        finishSave(tab.pendingBlobName, parts.mime, bytes)
    }

    private fun finishSave(name: String, mime: String, bytes: ByteArray) {
        val ok = saveToDownloads(name, mime, bytes)
        Toast.makeText(this, if (ok) "Saved to Downloads: $name" else "Could not save $name", Toast.LENGTH_LONG).show()
    }

    private fun saveToDownloads(name: String, mime: String, bytes: ByteArray): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = android.content.ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return false
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                true
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                dir.mkdirs()
                java.io.File(dir, name).writeBytes(bytes)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            customView != null -> hideCustomView()
            switcher.visibility == View.VISIBLE -> hideSwitcher()
            urlBar.hasFocus() -> {
                urlBar.clearFocus()
                current.web.requestFocus()
            }
            current.web.canGoBack() -> current.web.goBack()
            tabs.size > 1 && current.openerId != null -> closeTab(current) // back out of a tab opened from another
            else -> moveTaskToBack(true) // keep the tabs; "Clear browsing data" ends the session
        }
    }

    override fun onDestroy() {
        tabs.toList().forEach { destroyTab(it) }
        tabs.clear()
        deleteIncognitoData()
        super.onDestroy()
    }
}
