package io.github.raashid07.knotlocate

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView

/** The browsing history: grouped by day, searchable, one entry at a time can be removed. */
class HistoryActivity : Activity() {
    private lateinit var listView: ListView
    private lateinit var empty: TextView
    private lateinit var adapter: HistoryAdapter
    private var query = ""

    private fun d(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.load(this)
        History.init(this)
        LGStore.init(this)
        val p = Ui.p
        Ui.systemBars(this, p.bg, p.bg)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(p.bg))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
        }

        // ---- top bar: back, title, clear
        val back = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(p.text)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(d(12), d(12), d(12), d(12))
            background = Ui.pressable(this@HistoryActivity, Color.TRANSPARENT, 24f)
            contentDescription = "Back"
            setOnClickListener { finish() }
        }
        val clear = label(this, "Clear data", 14f, p.danger, weight = 700).apply {
            setPadding(d(14), d(10), d(14), d(10))
            background = Ui.pressable(this@HistoryActivity, Color.TRANSPARENT, 20f)
            isClickable = true
            setOnClickListener { showClearDataSheet { reload() } }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(8), d(4), d(10), d(4))
            addView(back, LinearLayout.LayoutParams(d(48), d(52)))
            addView(label(this@HistoryActivity, "History", 22f, p.text, weight = 700), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = d(4) })
            addView(clear)
        }
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))

        // ---- search
        val search = EditText(this).apply {
            setSingleLine()
            hint = "Search history"
            textSize = 15f
            typeface = Ui.font(this@HistoryActivity, 500)
            setTextColor(p.text)
            setHintTextColor(p.muted)
            background = null
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString() ?: ""
                    reload()
                }

                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            })
        }
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.rounded(this@HistoryActivity, p.surface, 24f, p.border)
            setPadding(d(16), 0, d(12), 0)
            addView(ImageView(this@HistoryActivity).apply {
                setImageResource(R.drawable.ic_search)
                setColorFilter(p.muted)
            }, LinearLayout.LayoutParams(d(20), d(20)).apply { rightMargin = d(10) })
            addView(search, LinearLayout.LayoutParams(0, d(48), 1f))
        }
        root.addView(searchRow, LinearLayout.LayoutParams(-1, d(48)).apply { setMargins(d(16), d(6), d(16), d(10)) })

        // ---- save history on / off
        val saveSwitch = Switch(this).apply {
            isChecked = History.enabled
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = android.content.res.ColorStateList(states, intArrayOf(Color.WHITE, p.muted))
            trackTintList = android.content.res.ColorStateList(states, intArrayOf(p.accent, p.border))
            setOnCheckedChangeListener { _, on -> History.enabled = on }
        }
        val saveTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(this@HistoryActivity, "Save history", 15f, p.text, weight = 600))
            addView(label(this@HistoryActivity, "Incognito tabs are never saved", 12.5f, p.muted), LinearLayout.LayoutParams(-2, -2).apply { topMargin = d(2) })
        }
        root.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(d(18), d(10), d(16), d(10))
                background = Ui.rounded(this@HistoryActivity, p.surface, 18f, p.border)
                isClickable = true
                setOnClickListener { saveSwitch.toggle() }
                addView(saveTexts, LinearLayout.LayoutParams(0, -2, 1f))
                addView(saveSwitch)
            },
            LinearLayout.LayoutParams(-1, -2).apply { setMargins(d(16), 0, d(16), d(8)) },
        )

        // ---- the list
        adapter = HistoryAdapter()
        listView = ListView(this).apply {
            divider = null
            dividerHeight = 0
            isVerticalScrollBarEnabled = false
            selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            setPadding(d(8), 0, d(8), d(16))
            clipToPadding = false
            this.adapter = this@HistoryActivity.adapter
        }
        empty = label(this, "", 15f, p.muted, weight = 500).apply {
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.3f)
        }
        root.addView(
            FrameLayout(this).apply {
                addView(listView, FrameLayout.LayoutParams(-1, -1))
                addView(empty, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { setMargins(d(40), 0, d(40), d(60)) })
            },
            LinearLayout.LayoutParams(-1, 0, 1f),
        )
        setContentView(root)
        reload()
    }

    private fun reload() {
        val entries = History.list(query)
        adapter.setData(entries)
        val none = entries.isEmpty()
        empty.visibility = if (none) View.VISIBLE else View.GONE
        empty.text = when {
            !none -> ""
            query.isNotBlank() -> "No pages match \"${query.trim()}\""
            !History.enabled -> "History is switched off.\nTurn on Save history to keep the sites you visit."
            else -> "No history yet.\nThe sites you visit will show up here."
        }
    }

    private fun open(entry: HistoryEntry) {
        startActivity(
            Intent(this, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(Uri.parse(entry.url))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        finish()
    }

    private inner class HistoryAdapter : BaseAdapter() {
        private var rows: List<Any> = emptyList() // String = day heading, HistoryEntry = a page
        private val avatarPalette = intArrayOf(0xFF0D9488.toInt(), 0xFF6366F1.toInt(), 0xFFEC4899.toInt(), 0xFFF59E0B.toInt(), 0xFF3B82F6.toInt(), 0xFF10B981.toInt())

        fun setData(entries: List<HistoryEntry>) {
            val now = System.currentTimeMillis()
            val out = ArrayList<Any>()
            var lastLabel = ""
            for (e in entries) {
                val day = HistoryUtil.dayLabel(e.time, now)
                if (day != lastLabel) {
                    out.add(day)
                    lastLabel = day
                }
                out.add(e)
            }
            rows = out
            notifyDataSetChanged()
        }

        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = (rows[position] as? HistoryEntry)?.id ?: -1L
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (rows[position] is String) 0 else 1
        override fun isEnabled(position: Int) = rows[position] is HistoryEntry

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val p = Ui.p
            val item = rows[position]
            if (item is String) {
                return label(this@HistoryActivity, item, 13f, p.muted, weight = 700).apply {
                    setPadding(d(12), d(18), d(12), d(6))
                    letterSpacing = 0.04f
                }
            }
            val e = item as HistoryEntry
            val host = HistoryUtil.hostOf(e.url).removePrefix("www.")
            val title = e.title.ifBlank { host }

            val avatar = label(this@HistoryActivity, host.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "•", 14f, Color.WHITE, weight = 700).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(avatarPalette[Math.abs(host.hashCode()) % avatarPalette.size])
                }
            }
            val texts = LinearLayout(this@HistoryActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(this@HistoryActivity, title, 15f, p.text, weight = 600).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(
                    label(this@HistoryActivity, host + "  ·  " + HistoryUtil.timeOfDay(e.time), 12.5f, p.muted).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(-2, -2).apply { topMargin = d(2) },
                )
            }
            val remove = ImageButton(this@HistoryActivity).apply {
                setImageResource(R.drawable.ic_close)
                setColorFilter(p.muted)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(d(11), d(11), d(11), d(11))
                background = Ui.pressable(this@HistoryActivity, Color.TRANSPARENT, 20f)
                contentDescription = "Remove from history"
                setOnClickListener {
                    History.delete(e.id)
                    reload()
                }
            }
            return LinearLayout(this@HistoryActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(d(10), d(8), d(2), d(8))
                background = Ui.pressable(this@HistoryActivity, Color.TRANSPARENT, 16f)
                isClickable = true
                setOnClickListener { open(e) }
                addView(avatar, LinearLayout.LayoutParams(d(38), d(38)))
                addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = d(14); rightMargin = d(6) })
                addView(remove, LinearLayout.LayoutParams(d(40), d(40)))
            }
        }
    }
}
