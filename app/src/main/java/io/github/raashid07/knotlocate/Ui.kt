package io.github.raashid07.knotlocate

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.LinearLayout
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.TextView

/** Colour tokens for one theme. Every screen draws only from these, so light and dark stay consistent. */
class Palette(
    val dark: Boolean,
    val bg: Int, // page background behind everything
    val surface: Int, // cards, bars, sheets
    val surface2: Int, // fields, chips, quiet fills
    val border: Int,
    val text: Int,
    val muted: Int,
    val accent: Int,
    val accentSoft: Int, // tinted background behind accent icons
    val onAccent: Int,
    val success: Int,
    val warn: Int,
    val danger: Int,
)

object Ui {
    val LIGHT = Palette(
        dark = false,
        bg = 0xFFF3F5F9.toInt(),
        surface = 0xFFFFFFFF.toInt(),
        surface2 = 0xFFEDF0F6.toInt(),
        border = 0xFFE1E6EF.toInt(),
        text = 0xFF0F172A.toInt(),
        muted = 0xFF5B6577.toInt(),
        accent = 0xFF0D9488.toInt(),
        accentSoft = 0xFFD7F4F0.toInt(),
        onAccent = 0xFFFFFFFF.toInt(),
        success = 0xFF16A34A.toInt(),
        warn = 0xFFD97706.toInt(),
        danger = 0xFFDC2626.toInt(),
    )
    val DARK = Palette(
        dark = true,
        bg = 0xFF0B1220.toInt(),
        surface = 0xFF131C2E.toInt(),
        surface2 = 0xFF1B263B.toInt(),
        border = 0xFF263248.toInt(),
        text = 0xFFE8EDF7.toInt(),
        muted = 0xFF94A1B9.toInt(),
        accent = 0xFF2DD4BF.toInt(),
        accentSoft = 0xFF12383A.toInt(),
        onAccent = 0xFF04201C.toInt(),
        success = 0xFF4ADE80.toInt(),
        warn = 0xFFFBBF24.toInt(),
        danger = 0xFFF87171.toInt(),
    )

    /** The theme currently in use. Changed only through [setDark]. */
    var p: Palette = LIGHT
        private set

    private val fonts = HashMap<Int, Typeface>()

    /** The app's typeface (Plus Jakarta Sans, bundled) at the given weight, 200..800. */
    fun font(c: Context, weight: Int): Typeface = fonts.getOrPut(weight) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                Typeface.Builder(c.applicationContext.assets, "web/fonts/PlusJakartaSans.ttf")
                    .setFontVariationSettings("'wght' $weight")
                    .build() ?: Typeface.DEFAULT
            } else {
                Typeface.create("sans-serif", if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
            }
        } catch (_: Exception) {
            Typeface.DEFAULT
        }
    }

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("ui", Context.MODE_PRIVATE)

    fun systemDark(c: Context): Boolean =
        (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** Dark mode on or off: the user's choice, or the phone's setting until they choose. */
    fun isDark(c: Context): Boolean {
        val p = prefs(c)
        return if (p.contains("dark")) p.getBoolean("dark", false) else systemDark(c)
    }

    /** Loads the saved choice. Call before any view is built. */
    fun load(c: Context) {
        p = if (isDark(c)) DARK else LIGHT
    }

    fun setDark(c: Context, dark: Boolean) {
        prefs(c).edit().putBoolean("dark", dark).apply()
        p = if (dark) DARK else LIGHT
    }

    fun dpf(c: Context, v: Float): Float = v * c.resources.displayMetrics.density
    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()

    /** A rounded rectangle, optionally with a thin outline. */
    fun rounded(c: Context, fill: Int, radiusDp: Float, stroke: Int = 0, strokeDp: Float = 1f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = dpf(c, radiusDp)
            if (stroke != 0) setStroke(maxOf(1, dp(c, strokeDp.toInt().coerceAtLeast(1))), stroke)
        }

    /** A rounded fill with a ripple on press. */
    fun pressable(c: Context, fill: Int, radiusDp: Float, stroke: Int = 0): Drawable {
        val content = if (fill == Color.TRANSPARENT && stroke == 0) null else rounded(c, fill, radiusDp, stroke)
        val mask = rounded(c, Color.WHITE, radiusDp)
        val ripple = if (p.dark) 0x33FFFFFF else 0x1F0F172A
        return RippleDrawable(ColorStateList.valueOf(ripple), content, mask)
    }

    /** Status and navigation bars take the colour of the screen they sit on. */
    fun systemBars(a: Activity, statusColor: Int, navColor: Int) {
        a.window.statusBarColor = statusColor
        a.window.navigationBarColor = navColor
        var flags = a.window.decorView.systemUiVisibility
        flags = if (isLight(statusColor)) flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            flags = if (isLight(navColor)) flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        }
        a.window.decorView.systemUiVisibility = flags
        fitSystemBars(a, statusColor, navColor)
    }

    /**
     * Android 15 and later draw every app behind the status bar, the navigation bar and the keyboard, and ignore the
     * bar colours set above. So keep the content clear of them and paint the space behind them ourselves.
     */
    private fun fitSystemBars(a: Activity, statusColor: Int, navColor: Int) {
        if (android.os.Build.VERSION.SDK_INT < 35) return
        a.window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val content = a.findViewById<android.view.View>(android.R.id.content)
        content.background = object : android.graphics.drawable.Drawable() {
            private val paint = android.graphics.Paint()
            override fun draw(canvas: android.graphics.Canvas) {
                val b = bounds
                paint.color = navColor
                canvas.drawRect(b, paint)
                paint.color = statusColor
                canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), (b.top + content.paddingTop).toFloat(), paint)
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(filter: android.graphics.ColorFilter?) {}

            @Deprecated("Deprecated in Java")
            override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
        }
        content.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(
                android.view.WindowInsets.Type.systemBars() or
                    android.view.WindowInsets.Type.displayCutout() or
                    android.view.WindowInsets.Type.ime(),
            )
            v.setPadding(i.left, i.top, i.right, i.bottom)
            v.invalidate()
            android.view.WindowInsets.CONSUMED
        }
        content.requestApplyInsets()
    }

    private fun isLight(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return (0.299 * r + 0.587 * g + 0.114 * b) > 160
    }
}

private fun Context.d(v: Int) = Ui.dp(this, v)

fun label(a: Context, text: String, sizeSp: Float, color: Int, medium: Boolean = false, weight: Int = if (medium) 600 else 450) = TextView(a).apply {
    this.text = text
    textSize = sizeSp
    setTextColor(color)
    typeface = Ui.font(a, weight)
    letterSpacing = 0.012f
    includeFontPadding = false
}

/**
 * Shows a dialog that another app can't trick the user into answering: taps are ignored while something is drawn
 * over it, and on Android 12 and newer other apps' overlays are hidden while it is open.
 */
private fun Dialog.showUncovered() {
    window?.decorView?.filterTouchesWhenObscured = true
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) window?.setHideOverlayWindows(true)
    show()
}

/**
 * A centred card dialog, used instead of the stock AlertDialog so every prompt matches the app.
 * Closing it any way other than the confirm button calls [onDismiss] once.
 */
fun Activity.premiumDialog(
    title: String,
    message: String,
    positive: String,
    negative: String? = "Cancel",
    destructive: Boolean = false,
    onPositive: () -> Unit,
    onDismiss: (() -> Unit)? = null,
): Dialog {
    val p = Ui.p
    val dialog = Dialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    var confirmed = false

    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.rounded(this@premiumDialog, p.surface, 28f, p.border)
        setPadding(d(24), d(24), d(24), d(16))
        elevation = d(8).toFloat()
    }
    card.addView(label(this, title, 20f, p.text, weight = 700))
    card.addView(
        label(this, message, 14.5f, p.muted).apply { setLineSpacing(0f, 1.25f) },
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = d(10) },
    )

    val buttons = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
    }
    if (negative != null) {
        buttons.addView(
            label(this, negative, 15f, p.muted, medium = true).apply {
                gravity = Gravity.CENTER
                setPadding(d(18), d(12), d(18), d(12))
                background = Ui.pressable(this@premiumDialog, Color.TRANSPARENT, 20f)
                setOnClickListener { dialog.dismiss() }
            },
        )
    }
    val fill = if (destructive) (if (p.dark) 0xFFDC2626.toInt() else p.danger) else p.accent
    buttons.addView(
        label(this, positive, 15f, if (destructive) Color.WHITE else p.onAccent, medium = true).apply {
            gravity = Gravity.CENTER
            setPadding(d(22), d(12), d(22), d(12))
            background = Ui.pressable(this@premiumDialog, fill, 20f)
            setOnClickListener {
                confirmed = true
                dialog.dismiss()
                onPositive()
            }
        },
        LinearLayout.LayoutParams(-2, -2).apply { leftMargin = d(6) },
    )
    card.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = d(20) })

    dialog.setContentView(card)
    dialog.setOnDismissListener { if (!confirmed) onDismiss?.invoke() }
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val width = minOf(resources.displayMetrics.widthPixels - d(48), d(380))
        setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        setGravity(Gravity.CENTER)
        setDimAmount(0.6f)
        attributes = attributes.apply { windowAnimations = R.style.DialogAnim }
    }
    dialog.showUncovered()
    return dialog
}

/** A sheet that slides up from the bottom, with a drag handle. */
fun Activity.bottomSheet(content: View): Dialog {
    val p = Ui.p
    val dialog = Dialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val top = FrameLayout(this)
    val sheet = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val r = Ui.dpf(this@bottomSheet, 28f)
        background = GradientDrawable().apply {
            setColor(p.surface)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        setPadding(d(8), d(10), d(8), d(20))
    }
    val handle = View(this).apply { background = Ui.rounded(this@bottomSheet, p.border, 3f) }
    sheet.addView(handle, LinearLayout.LayoutParams(d(40), d(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = d(10) })
    sheet.addView(content, LinearLayout.LayoutParams(-1, -2))
    top.addView(sheet, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
    dialog.setContentView(top)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
        setGravity(Gravity.BOTTOM)
        setDimAmount(0.5f)
        attributes = attributes.apply { windowAnimations = R.style.SheetAnim }
    }
    dialog.showUncovered()
    return dialog
}

/** Keeps a view tappable with a soft press effect. */
fun View.pressEffect() {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
        }
        false
    }
}

@Suppress("unused")
private fun ViewGroup.noop() = Unit

/**
 * A card dialog with text fields. [onSubmit] gets the field values and returns an error message to show
 * (the dialog stays open), or null when everything was accepted (the dialog closes).
 */
fun Activity.formDialog(
    title: String,
    labels: List<String>,
    hints: List<String>,
    initial: List<String>,
    positive: String,
    onSubmit: (List<String>) -> String?,
): Dialog {
    val p = Ui.p
    val dialog = Dialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.rounded(this@formDialog, p.surface, 28f, p.border)
        setPadding(d(24), d(24), d(24), d(16))
        elevation = d(8).toFloat()
    }
    card.addView(label(this, title, 20f, p.text, weight = 700))

    val edits = ArrayList<EditText>()
    val error = label(this, "", 13f, p.danger, weight = 600).apply { visibility = View.GONE }

    fun submit() {
        val message = onSubmit(edits.map { it.text.toString() })
        if (message == null) {
            dialog.dismiss()
        } else {
            error.text = message
            error.visibility = View.VISIBLE
        }
    }

    for (i in labels.indices) {
        val last = i == labels.size - 1
        card.addView(label(this, labels[i], 12.5f, p.muted, weight = 600), LinearLayout.LayoutParams(-2, -2).apply { topMargin = d(16) })
        val field = EditText(this).apply {
            setText(initial.getOrElse(i) { "" })
            hint = hints.getOrElse(i) { "" }
            setSingleLine()
            textSize = 15.5f
            typeface = Ui.font(this@formDialog, 500)
            setTextColor(p.text)
            setHintTextColor(p.muted)
            background = Ui.rounded(this@formDialog, p.surface2, 14f, p.border)
            setPadding(d(14), d(12), d(14), d(12))
            inputType = InputType.TYPE_CLASS_TEXT or (if (last) InputType.TYPE_TEXT_VARIATION_URI else InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
            imeOptions = if (last) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
            setSelectAllOnFocus(true)
            if (last) {
                setOnEditorActionListener { _, action, _ ->
                    if (action == EditorInfo.IME_ACTION_DONE) {
                        submit()
                        true
                    } else {
                        false
                    }
                }
            }
        }
        edits.add(field)
        card.addView(field, LinearLayout.LayoutParams(-1, -2).apply { topMargin = d(6) })
    }
    card.addView(error, LinearLayout.LayoutParams(-2, -2).apply { topMargin = d(12) })

    val buttons = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
    }
    buttons.addView(
        label(this, "Cancel", 15f, p.muted, weight = 600).apply {
            gravity = Gravity.CENTER
            setPadding(d(18), d(12), d(18), d(12))
            background = Ui.pressable(this@formDialog, Color.TRANSPARENT, 20f)
            setOnClickListener { dialog.dismiss() }
        },
    )
    buttons.addView(
        label(this, positive, 15f, p.onAccent, weight = 600).apply {
            gravity = Gravity.CENTER
            setPadding(d(24), d(12), d(24), d(12))
            background = Ui.pressable(this@formDialog, p.accent, 20f)
            setOnClickListener { submit() }
        },
        LinearLayout.LayoutParams(-2, -2).apply { leftMargin = d(6) },
    )
    card.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = d(20) })

    dialog.setContentView(card)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val width = minOf(resources.displayMetrics.widthPixels - d(48), d(380))
        setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        setGravity(Gravity.CENTER)
        setDimAmount(0.6f)
        setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        attributes = attributes.apply { windowAnimations = R.style.DialogAnim }
    }
    dialog.showUncovered()
    edits.firstOrNull()?.requestFocus()
    return dialog
}
