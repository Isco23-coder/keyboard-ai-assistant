package com.zarni.sskeyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

/** Emoji + Unicode symbols panel. Glyph support is probed with Paint.hasGlyph so only renderable characters show. */
class EmojiPanel(ctx: Context, private val prefs: Prefs, private val onPick: (String) -> Unit,
                 private val onBack: () -> Unit, private val onDelete: () -> Unit) : LinearLayout(ctx) {
    private val d = resources.displayMetrics.density
    private val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private val fg = if (dark) 0xFFF2F2F7.toInt() else 0xFF1B1B1F.toInt()
    private val probe = Paint()
    private val grid = GridView(ctx)
    private val cats = LinkedHashMap<String, List<String>>()
    private var tabs = mutableListOf<TextView>()

    private fun range(vararg r: IntRange): List<String> = r.flatMap { it.toList() }
        .map { String(Character.toChars(it)) }.filter { probe.hasGlyph(it) }

    init {
        orientation = VERTICAL
        setBackgroundColor(if (dark) 0xFF1C1C1E.toInt() else 0xFFE9EBEF.toInt())
        cats["Recent"] = emptyList()
        cats["Smileys"] = range(0x1F600..0x1F64F, 0x1F910..0x1F92F, 0x1F970..0x1F97A)
        cats["People"] = range(0x1F466..0x1F487, 0x1F44A..0x1F450, 0x1F590..0x1F596, 0x1F9D1..0x1F9DF)
        cats["Nature"] = range(0x1F400..0x1F43E, 0x1F980..0x1F9AE, 0x1F331..0x1F344)
        cats["Food"] = range(0x1F32D..0x1F37F, 0x1F950..0x1F96B)
        cats["Travel"] = range(0x1F680..0x1F6C5, 0x1F30D..0x1F320)
        cats["Objects"] = range(0x1F4A1..0x1F4FF, 0x1F3A0..0x1F3CA)
        cats["Symbols"] = range(0x2600..0x26FF, 0x2700..0x27BF, 0x1F300..0x1F30C)
        cats["Hearts"] = listOf("❤️") + range(0x1F493..0x1F49F, 0x1F90D..0x1F90E)
        cats["Arrows"] = range(0x2190..0x21FF, 0x27F0..0x27FF)
        cats["Math"] = range(0x2200..0x22FF, 0x00B1..0x00B1)
        cats["Currency"] = range(0x20A0..0x20CF, 0x00A2..0x00A5)
        cats["Myanmar"] = range(0x1000..0x109F)
        cats["Box"] = range(0x2500..0x259F)

        grid.numColumns = 8
        grid.verticalSpacing = (2 * d).toInt()
        grid.selector = android.graphics.drawable.ColorDrawable(0)
        val scroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val bar = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        for (name in cats.keys) {
            val t = TextView(context).apply {
                this.text = name; setTextColor(fg); textSize = 13f; setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)
                gravity = Gravity.CENTER; minHeight = (40 * d).toInt()
                setOnClickListener { select(name) }
            }
            tabs.add(t); bar.addView(t)
        }
        scroll.addView(bar)
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (40 * d).toInt()))
        addView(grid, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bottom = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun btn(label: String, w: Int, f: () -> Unit) = TextView(context).apply {
            text = label; setTextColor(fg); textSize = 16f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { f() }
        }
        bottom.addView(btn("ABC", 1, onBack), LayoutParams(0, (44 * d).toInt(), 1f))
        bottom.addView(View(context), LayoutParams(0, 1, 4f))
        bottom.addView(btn("⌫", 1, onDelete), LayoutParams(0, (44 * d).toInt(), 1f))
        addView(bottom, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (44 * d).toInt()))
        select("Smileys")
    }

    fun refreshRecents() { cats["Recent"] = prefs.recents }

    fun select(name: String) {
        refreshRecents()
        val items = cats[name].orEmpty()
        tabs.forEachIndexed { i, t -> t.alpha = if (cats.keys.elementAt(i) == name) 1f else 0.5f }
        grid.numColumns = if (name == "Myanmar" || name == "Math" || name == "Box") 8 else 8
        grid.adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(p: Int) = items[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, v: View?, parent: ViewGroup): View {
                val t = (v as? TextView) ?: TextView(parent.context).apply {
                    gravity = Gravity.CENTER; textSize = 24f; setTextColor(fg)
                    layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (46 * d).toInt())
                }
                t.text = items[p]
                return t
            }
        }
        grid.setOnItemClickListener { _, _, p, _ ->
            val s = items[p]; onPick(s)
            prefs.recents = (listOf(s) + prefs.recents.filter { it != s })
        }
    }
}
