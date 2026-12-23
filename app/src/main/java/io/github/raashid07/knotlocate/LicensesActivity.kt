package io.github.raashid07.knotlocate

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/** The app's license and the notices of the software it includes, read from the assets so every APK carries them. */
class LicensesActivity : Activity() {
    private fun d(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.load(this)
        val p = Ui.p
        Ui.systemBars(this, p.bg, p.bg)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(p.bg))

        val back = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(p.text)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(d(12), d(12), d(12), d(12))
            background = Ui.pressable(this@LicensesActivity, Color.TRANSPARENT, 24f)
            contentDescription = "Back"
            setOnClickListener { finish() }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(8), d(4), d(10), d(4))
            addView(back, LinearLayout.LayoutParams(d(48), d(52)))
            addView(label(this@LicensesActivity, "Open source licenses", 20f, p.text, weight = 700),
                LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = d(4) })
        }

        val text = FILES.joinToString("\n\n\n") { name ->
            plain(assets.open("licenses/$name").bufferedReader().use { it.readText() })
        }
        val body = label(this, "KnotLocate is free software under the GNU General Public License v3.0.\n\n$text", 12.5f, p.muted).apply {
            setLineSpacing(0f, 1.2f)
            setTextIsSelectable(true)
            setPadding(d(18), d(8), d(18), d(24))
        }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
            addView(bar, LinearLayout.LayoutParams(-1, -2))
            addView(ScrollView(this@LicensesActivity).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        })
    }

    companion object {
        /** Shown in this order, from assets/licenses. */
        val FILES = listOf("THIRD_PARTY_LICENSES.md", "PlusJakartaSans-OFL.txt", "GPL-3.0.txt")

        /** Drops the Markdown markers, which would only be noise on screen. */
        fun plain(text: String): String = text.lineSequence()
            .filterNot { it.startsWith("```") }
            .joinToString("\n") { it.replace(Regex("^#+ "), "").replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1") }
            .trim()
    }
}
