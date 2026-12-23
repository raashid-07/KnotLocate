package io.github.raashid07.knotlocate

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/** What the user chose to clear. */
data class ClearChoice(
    val history: Boolean,
    val cookies: Boolean,
    val cache: Boolean,
    val range: HistoryUtil.Range,
)

object DataCleaner {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("maintenance", Context.MODE_PRIVATE)

    /**
     * Clears the chosen data. History honours the time range. Cookies, site data and cache are all-or-nothing:
     * Android's browser engine cannot clear them for a time range.
     * Returns a short description of what was cleared.
     */
    fun clear(activity: Activity, choice: ClearChoice, now: Long = System.currentTimeMillis()): String {
        val done = ArrayList<String>()
        IncognitoSettings.clear() // whatever is ticked: nothing chosen in incognito outlives a clear
        if (choice.history) {
            History.clear(HistoryUtil.rangeStart(choice.range, now))
            done.add("history")
        }
        if (choice.cookies) {
            val cookies = android.webkit.CookieManager.getInstance()
            cookies.removeAllCookies(null)
            cookies.flush()
            android.webkit.WebStorage.getInstance().deleteAllData()
            LGStore.mutate { s -> s.put("cachedPos", JSONObject()) }
            // Open pages belong to the old session: the browser screen closes them and forgets this session's
            // location, camera and microphone answers the next time it is shown.
            prefs(activity).edit().putBoolean("resetSession", true).apply()
            done.add("cookies and site data")
        }
        if (choice.cache) {
            val web = android.webkit.WebView(activity)
            web.clearCache(true)
            web.clearFormData()
            web.destroy()
            done.add("cache")
        }
        return if (done.isEmpty()) "Nothing selected" else "Cleared " + done.joinToString(", ")
    }

    /** True once if a clear since the last call needs the browser screen to reset its session. */
    fun takePendingSessionReset(context: Context): Boolean {
        val p = prefs(context)
        val pending = p.getBoolean("resetSession", false)
        if (pending) p.edit().putBoolean("resetSession", false).apply()
        return pending
    }
}

/**
 * The "Clear browsing data" sheet: choose what to clear and, for history, how far back.
 * [onCleared] runs after clearing, with the summary text.
 */
fun Activity.showClearDataSheet(onCleared: (String) -> Unit) {
    val p = Ui.p
    fun d(v: Int) = Ui.dp(this, v)
    var sheet: Dialog? = null
    var range = HistoryUtil.Range.ALL
    var wantHistory = true
    var wantCookies = true
    var wantCache = true

    val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    column.addView(label(this, "Clear browsing data", 22f, p.text, weight = 700), LinearLayout.LayoutParams(-2, -2).apply { setMargins(d(14), d(4), d(14), d(14)) })

    // ---- time range (for history)
    column.addView(label(this, "Time range", 12.5f, p.muted, weight = 600), LinearLayout.LayoutParams(-2, -2).apply { setMargins(d(14), 0, d(14), d(8)) })
    val chipViews = HashMap<HistoryUtil.Range, TextView>()
    val note = label(this, "Cookies, site data and cache can only be cleared for all time.", 12.5f, p.muted).apply {
        setLineSpacing(0f, 1.2f)
        visibility = View.GONE
    }
    fun refreshNote() {
        note.visibility = if (range != HistoryUtil.Range.ALL && (wantCookies || wantCache)) View.VISIBLE else View.GONE
    }
    fun paintChips() {
        for ((r, v) in chipViews) {
            val on = r == range
            v.background = Ui.rounded(this, if (on) p.accent else p.surface2, 18f, if (on) p.accent else p.border)
            v.setTextColor(if (on) p.onAccent else p.text)
        }
    }
    // Four equal chips in a 2x2 grid, so every choice is visible without scrolling
    val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    var gridRow: LinearLayout? = null
    for ((i, r) in HistoryUtil.Range.values().withIndex()) {
        if (i % 2 == 0) {
            gridRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            grid.addView(gridRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = d(8) })
        }
        val chip = label(this, r.label, 14f, p.text, weight = 600).apply {
            gravity = Gravity.CENTER
            setPadding(d(12), d(12), d(12), d(12))
            isClickable = true
            setOnClickListener {
                range = r
                paintChips()
                refreshNote()
            }
        }
        chipViews[r] = chip
        gridRow?.addView(chip, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i % 2 == 0) rightMargin = d(4) else leftMargin = d(4) })
    }
    paintChips()
    column.addView(grid, LinearLayout.LayoutParams(-1, -2).apply { setMargins(d(10), 0, d(10), d(0)) })
    column.addView(note, LinearLayout.LayoutParams(-2, -2).apply { setMargins(d(14), d(4), d(14), d(6)) })

    // ---- what to clear
    column.addView(label(this, "Clear", 12.5f, p.muted, weight = 600), LinearLayout.LayoutParams(-2, -2).apply { setMargins(d(14), d(14), d(14), d(4)) })
    val button = label(this, "Clear data", 16f, Color.WHITE, weight = 700).apply {
        gravity = Gravity.CENTER
        setPadding(d(24), d(15), d(24), d(15))
        isClickable = true
    }
    fun paintButton() {
        val any = wantHistory || wantCookies || wantCache
        button.background = Ui.pressable(this, if (any) (if (p.dark) 0xFFDC2626.toInt() else p.danger) else p.border, 26f)
        button.alpha = if (any) 1f else 0.6f
    }

    fun option(title: String, subtitle: String, get: () -> Boolean, set: (Boolean) -> Unit): View {
        val check = FrameLayout(this)
        fun paint() {
            val on = get()
            check.background = if (on) Ui.rounded(this, p.accent, 12f) else Ui.rounded(this, Color.TRANSPARENT, 12f, p.border, 2f)
            check.removeAllViews()
            if (on) check.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_check)
                setColorFilter(p.onAccent)
            }, FrameLayout.LayoutParams(d(16), d(16), Gravity.CENTER))
        }
        paint()
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(this@showClearDataSheet, title, 15.5f, p.text, weight = 600))
            addView(label(this@showClearDataSheet, subtitle, 12.5f, p.muted), LinearLayout.LayoutParams(-2, -2).apply { topMargin = d(2) })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(14), d(12), d(14), d(12))
            background = Ui.pressable(this@showClearDataSheet, Color.TRANSPARENT, 18f)
            isClickable = true
            setOnClickListener {
                set(!get())
                paint()
                paintButton()
                refreshNote()
            }
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            addView(check, LinearLayout.LayoutParams(d(24), d(24)))
        }
    }

    val pages = History.count()
    column.addView(option("Browsing history", if (pages == 0) "Nothing saved yet" else "$pages page" + (if (pages == 1) "" else "s") + " saved", { wantHistory }, { wantHistory = it }))
    column.addView(option("Cookies and site data", "Signs you out of sites and closes your tabs", { wantCookies }, { wantCookies = it }))
    column.addView(option("Cached images and files", "Frees space; pages may load slower once", { wantCache }, { wantCache = it }))

    paintButton()
    button.setOnClickListener {
        if (!(wantHistory || wantCookies || wantCache)) return@setOnClickListener
        val summary = DataCleaner.clear(this, ClearChoice(wantHistory, wantCookies, wantCache, range))
        sheet?.dismiss()
        Toast.makeText(this, summary, Toast.LENGTH_SHORT).show()
        onCleared(summary)
    }
    column.addView(button, LinearLayout.LayoutParams(-1, -2).apply { setMargins(d(10), d(18), d(10), d(6)) })

    val scroll = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        addView(column, ViewGroup.LayoutParams(-1, -2))
    }
    sheet = bottomSheet(scroll)
}
