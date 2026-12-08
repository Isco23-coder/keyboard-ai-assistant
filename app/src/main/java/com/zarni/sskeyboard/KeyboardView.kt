package com.zarni.sskeyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import kotlin.math.abs

interface KeyboardListener {
    fun onText(s: String)
    fun onCode(code: Int)
    fun onToolbar(id: Int)
    fun onCursorMove(delta: Int)
    fun onPress()
    fun onLongPressHaptic()
    fun onSuggestion(i: Int) {}
}

object Tool { const val EMOJI = 1; const val CLIP = 2; const val MIC = 3; const val SETTINGS = 4; const val MORE = 5 }

/** Single canvas-drawn view: toolbar + key rows + long-press popup. */
@SuppressLint("ViewConstructor")
class KeyboardView(ctx: Context, private val listener: KeyboardListener, private val prefs: Prefs) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())

    var layer = Layer.LETTERS; private set
    var shift = 0            // 0 off, 1 one-shot, 2 caps lock
    var actionLabel = "↵"
    var languageLabel = "English"
    var lang = "EN"
    var recording = false
    var voiceEnabled = true
    /** Words shown in place of the toolbar icons while a word is being typed (left to right). */
    var suggestions: List<String> = emptyList()
        set(v) { if (v != field) { field = v; downToolbar = -1; invalidate() } }

    internal var rows: List<List<Key>> = emptyList(); private set
    private val dark get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private val fs get() = prefs.fontSize.toFloat()
    private val toolbarH get() = 46 * d
    private val rowH get() = 56 * d * prefs.heightPct / 100f
    private val gap = 4.5f * d
    private val pad = 6 * d

    private val icons = HashMap<Int, Drawable>()
    private fun icon(res: Int): Drawable = icons.getOrPut(res) { ContextCompat.getDrawable(context, res)!!.mutate() }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.RIGHT }

    // touch state
    private var down: Key? = null
    private var downToolbar = -1
    private var downX = 0f
    private var popup: List<String> = emptyList()
    private var popupSel = -1
    private var popupKey: Key? = null
    private var spaceDragged = false
    private var lastCursorX = 0f
    private var repeating = false
    private var pointer = -1          // id of the finger that owns `down`

    private val longPress = Runnable {
        val k = down ?: return@Runnable
        if (k.popups.isNotEmpty()) {
            // The corner number comes first, then the key's accents, so e/i/o/u/y still give 3/8/9/7/6.
            popup = listOfNotNull(k.hint) + k.popups; popupKey = k; popupSel = 0
            listener.onLongPressHaptic(); invalidate()
        } else if (k.code == Codes.SPACE) {
            listener.onLongPressHaptic()
        } else if (k.code == Codes.SHIFT) {
            // Caps lock. Clear `down` so releasing the key doesn't count as a tap that turns it off again.
            shift = 2; lastShiftTap = 0; listener.onLongPressHaptic(); down = null; rebuild()
        } else if (k.code == Codes.ENTER) {
            listener.onCode(Codes.EMOJI); listener.onLongPressHaptic(); down = null
        } else if (k.hint != null) {
            popup = listOf(k.hint); popupKey = k; popupSel = 0
            listener.onLongPressHaptic(); invalidate()
        }
    }
    private val repeat = object : Runnable {
        override fun run() {
            if (down?.code == Codes.DEL) { repeating = true; listener.onCode(Codes.DEL); handler.postDelayed(this, 45) }
        }
    }

    fun setLayer(l: Layer) { layer = l; rebuild(); invalidate() }
    fun rebuild() {
        rows = Layouts.build(layer, shift != 0, prefs.numberRow, actionLabel, languageLabel, lang, prefs.burmese)
        layoutKeys(width.toFloat())
        requestLayout(); invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        val rc = if (rows.isEmpty()) 5 else rows.size
        setMeasuredDimension(MeasureSpec.getSize(w), (toolbarH + (0 until rc).sumOf { rowHeight(it).toDouble() }.toFloat() + pad * 2).toInt())
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { layoutKeys(w.toFloat()) }

    private fun rowHeight(i: Int) =
        if (i == 0 && layer == Layer.LETTERS && prefs.numberRow) rowH * 0.93f else rowH

    private fun layoutKeys(w: Float) {
        if (w <= 0f) return
        // Samsung geometry: every key owns a slot proportional to its weight (gap included),
        // so key centres line up across rows; the number row is a little shorter.
        var y = toolbarH + pad
        for ((i, row) in rows.withIndex()) {
            val total = row.sumOf { it.weight.toDouble() }.toFloat()
            val avail = w - pad * 2
            val h = rowHeight(i)
            var x = pad
            for (k in row) {
                val kw = avail * k.weight / total
                k.l = x + gap / 2; k.r = x + kw - gap / 2; k.t = y + gap / 2; k.b = y + h - gap / 2
                x += kw
            }
            y += h
        }
    }

    private val toolIds = intArrayOf(Tool.EMOJI, Tool.CLIP, Tool.MIC, Tool.SETTINGS, Tool.MORE)
    private val toolRes = intArrayOf(R.drawable.ic_emoji, R.drawable.ic_clipboard, R.drawable.ic_mic, R.drawable.ic_settings, R.drawable.ic_more)

    // With suggestions the row is: [‹ show toolbar] [word] [word] [word] [mic]
    private val slots get() = if (suggestions.isNotEmpty()) suggestions.size + 2 else toolIds.size
    private val side get() = 44 * d
    internal fun toolRect(i: Int): RectF {
        if (suggestions.isNotEmpty()) {
            val n = suggestions.size
            val w = (width - side * 2) / n
            return when (i) {
                0 -> RectF(0f, 0f, side, toolbarH)
                n + 1 -> RectF(width - side, 0f, width.toFloat(), toolbarH)
                else -> RectF(side + (i - 1) * w, 0f, side + i * w, toolbarH)
            }
        }
        val w = width / slots.toFloat()
        return RectF(i * w, 0f, (i + 1) * w, toolbarH)
    }

    // Samsung-like palette (light / dark)
    private val bg get() = if (dark) 0xFF000000.toInt() else 0xFFD9DCE2.toInt()
    private val keyBg get() = if (dark) 0xFF48484A.toInt() else 0xFFFFFFFF.toInt()
    private val fnBg get() = if (dark) 0xFF2C2C2E.toInt() else 0xFFBFC3CC.toInt()
    private val keyFg get() = if (dark) 0xFFF2F2F7.toInt() else 0xFF1B1B1F.toInt()
    private val accent = 0xFF3E82F7.toInt()

    override fun onDraw(c: Canvas) {
        c.drawColor(bg)
        if (dark) { fill.color = 0xFF161616.toInt(); c.drawRect(0f, 0f, width.toFloat(), toolbarH, fill) }
        if (suggestions.isNotEmpty()) { drawSuggestions(c); for (row in rows) for (k in row) drawKey(c, k); drawPopup(c); return }
        // toolbar
        for (i in toolIds.indices) {
            val r = toolRect(i)
            if (dark) { fill.color = 0xFF2A2A2C.toInt(); c.drawCircle(r.centerX(), r.centerY(), 19 * d, fill) }
            val dr = icon(toolRes[i])
            val tint = if (toolIds[i] == Tool.MIC && recording) 0xFFE53935.toInt() else keyFg
            dr.setTint(tint)
            val s = 22 * d
            dr.setBounds((r.centerX() - s / 2).toInt(), (r.centerY() - s / 2).toInt(), (r.centerX() + s / 2).toInt(), (r.centerY() + s / 2).toInt())
            if (toolIds[i] == Tool.MIC && !voiceEnabled) dr.alpha = 80 else dr.alpha = 255
            dr.draw(c)
        }
        for (row in rows) for (k in row) drawKey(c, k)
        drawPopup(c)
    }

    private fun drawSuggestions(c: Canvas) {
        val n = suggestions.size
        val mid = n / 2
        if (downToolbar == 0 || downToolbar == n + 1) { fill.color = if (dark) 0xFF2A2A2C.toInt() else 0xFFC8CCD4.toInt(); c.drawRect(toolRect(downToolbar), fill) }
        // ‹ : back to the toolbar icons
        val back = toolRect(0)
        text.color = keyFg; text.textSize = 24 * d; text.isFakeBoldText = false
        c.drawText("‹", back.centerX(), back.centerY() - (text.descent() + text.ascent()) / 2, text)
        val m = toolRect(n + 1); val sz = 22 * d
        val dr = icon(R.drawable.ic_mic)
        dr.setTint(if (recording) 0xFFE53935.toInt() else keyFg); dr.alpha = if (voiceEnabled) 255 else 80
        dr.setBounds((m.centerX() - sz / 2).toInt(), (m.centerY() - sz / 2).toInt(), (m.centerX() + sz / 2).toInt(), (m.centerY() + sz / 2).toInt())
        dr.draw(c)
        for ((i, w) in suggestions.withIndex()) {
            val r = toolRect(i + 1)
            if (i + 1 == downToolbar) { fill.color = if (dark) 0xFF2A2A2C.toInt() else 0xFFC8CCD4.toInt(); c.drawRect(r, fill) }
            fill.color = if (dark) 0xFF3A3A3C.toInt() else 0xFFB0B4BC.toInt()   // thin divider
            c.drawRect(r.left, r.top + 12 * d, r.left + d, r.bottom - 12 * d, fill)
            text.color = keyFg
            text.isFakeBoldText = i == mid && suggestions.size > 1   // the best guess, like Samsung
            text.textSize = 17 * d
            // shrink long words to fit their slot
            val maxW = r.width() - 12 * d
            val tw = text.measureText(w)
            if (tw > maxW) text.textSize = 17 * d * maxW / tw
            c.drawText(w, r.centerX(), r.centerY() - (text.descent() + text.ascent()) / 2, text)
            text.isFakeBoldText = false
        }
    }

    private fun drawKey(c: Canvas, k: Key) {
        if (k.code == 1000) return
        val pressed = k === down && popup.isEmpty()
        val isEnter = k.code == Codes.ENTER
        val isShiftOn = k.code == Codes.SHIFT && shift != 0
        fill.color = when {
            isEnter -> accent
            isShiftOn && shift == 2 -> accent
            k.function || k.code == Codes.SHIFT || k.code == Codes.DEL -> fnBg
            else -> keyBg
        }
        if (pressed) fill.color = blend(fill.color, if (dark) Color.WHITE else Color.BLACK, 0.16f)
        val rad = 7 * d
        if (!dark || pressed) c.drawRoundRect(k.l, k.t, k.r, k.b, rad, rad, fill)
        val cx = (k.l + k.r) / 2; val cy = (k.t + k.b) / 2
        val fg = when {
            dark && (isEnter || isShiftOn) -> accent
            isEnter || (isShiftOn && shift == 2) -> Color.WHITE
            else -> keyFg
        }
        when (k.code) {
            Codes.SHIFT -> drawIcon(c, if (isShiftOn) R.drawable.ic_shift else R.drawable.ic_shift, cx, cy, fg, isShiftOn && shift == 1)
            Codes.DEL -> drawIcon(c, R.drawable.ic_backspace, cx, cy, fg, false)
            Codes.LANG -> drawIcon(c, R.drawable.ic_globe, cx, cy, fg, false)
            Codes.ENTER -> when (k.label) {
                "↵" -> drawIcon(c, R.drawable.ic_enter, cx, cy, fg, false)
                "Search" -> drawIcon(c, R.drawable.ic_search, cx, cy, fg, false)
                else -> label(c, k.label, cx, cy, fg, ks * 0.8f, k)
            }
            Codes.SPACE -> label(c, k.label, cx, cy, if (dark) 0xFFE6E6EA.toInt() else 0xFF45454C.toInt(), ks * 0.62f, k)
            else -> {
                when {
                    (layer == Layer.NUMBER || layer == Layer.PHONE) && k.label.length == 1 ->
                        label(c, k.label, cx, cy, fg, ks * 1.3f, k)
                    k.label == "," || k.label == "." -> label(c, k.label, cx, cy, fg, ks * 1.35f, k, bold = true)
                    k.code == Codes.SYM -> label(c, k.label, cx, cy, fg, ks * 1.05f, k)
                    k.label.length == 1 -> label(c, k.label, cx, cy, fg, ks, k)
                    else -> label(c, k.label, cx, cy, fg, ks * 0.8f, k)
                }
                k.hint?.let {
                    hintPaint.color = if (dark) 0xFF9A9AA0.toInt() else 0xFF8A8A92.toInt()
                    hintPaint.textSize = 10 * d
                    c.drawText(it, k.r - 5 * d, k.t + 12 * d, hintPaint)
                }
            }
        }
    }

    private fun drawIcon(c: Canvas, res: Int, cx: Float, cy: Float, color: Int, underline: Boolean) {
        val dr = icon(res); dr.setTint(color); dr.alpha = 255
        val s = 22 * d
        dr.setBounds((cx - s / 2).toInt(), (cy - s / 2).toInt(), (cx + s / 2).toInt(), (cy + s / 2).toInt())
        dr.draw(c)
        if (underline) { fill.color = color; c.drawRect(cx - 7 * d, cy + 11 * d, cx + 7 * d, cy + 12.5f * d, fill) }
    }

    // Key glyphs are drawn at Samsung's size: the font-size setting 19 maps to Samsung's default.
    private val ks get() = fs * 0.77f

    private fun label(c: Canvas, s: String, cx: Float, cy: Float, color: Int, sp: Float, k: Key? = null, bold: Boolean = false) {
        text.color = color; text.textSize = sp * d; text.isFakeBoldText = bold
        if (k != null) {   // shrink wide labels (ဪ, ဩ...) so they stay inside their key
            val maxW = (k.r - k.l) * 0.82f
            val tw = text.measureText(s)
            if (tw > maxW) text.textSize *= maxW / tw
        }
        val fm = text.fontMetrics
        c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2, text)
    }

    private fun drawPopup(c: Canvas) {
        val k = popupKey ?: return
        if (popup.isEmpty()) return
        val cell = 42 * d; val h = 52 * d
        val total = cell * popup.size
        var left = (k.l + k.r) / 2 - total / 2
        left = left.coerceIn(2 * d, width - total - 2 * d)
        val top = k.t - h - 6 * d
        fill.color = if (dark) 0xFF3A3A3C.toInt() else 0xFFFFFFFF.toInt()
        c.drawRoundRect(left, top, left + total, top + h, 10 * d, 10 * d, fill)
        for (i in popup.indices) {
            if (i == popupSel) { fill.color = accent; c.drawRoundRect(left + i * cell + 3 * d, top + 3 * d, left + (i + 1) * cell - 3 * d, top + h - 3 * d, 8 * d, 8 * d, fill) }
            label(c, popup[i], left + i * cell + cell / 2, top + h / 2, if (i == popupSel) Color.WHITE else keyFg, fs + 2f)
        }
        popupLeft = left; popupCell = cell
    }
    private var popupLeft = 0f
    private var popupCell = 1f

    private fun blend(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) * (1 - t) + Color.red(b) * t).toInt(),
        (Color.green(a) * (1 - t) + Color.green(b) * t).toInt(),
        (Color.blue(a) * (1 - t) + Color.blue(b) * t).toInt())

    private fun keyAt(x: Float, y: Float): Key? {
        var best: Key? = null; var bd = Float.MAX_VALUE
        for (row in rows) for (k in row) {
            if (k.code == 1000) continue
            if (k.contains(x, y)) return k
        }
        // forgive taps in the gaps: nearest key within a row band
        for (row in rows) for (k in row) {
            if (k.code == 1000) continue
            val cy = (k.t + k.b) / 2
            if (abs(y - cy) > rowH / 2) continue
            val dx = if (x < k.l) k.l - x else if (x > k.r) x - k.r else 0f
            if (dx < bd) { bd = dx; best = k }
        }
        return if (bd < gap * 1.6f) best else null
    }

    /** A finger lands on a key: it becomes the key being pressed. */
    private fun press(x: Float, y: Float, id: Int) {
        downX = x; lastCursorX = x; spaceDragged = false; repeating = false
        val k = keyAt(x, y) ?: return
        down = k; pointer = id; listener.onPress()
        handler.postDelayed(longPress, 380)
        if (k.code == Codes.DEL) handler.postDelayed(repeat, 380)
        invalidate()
    }

    /** The finger owning `down` lifts (or another finger lands first): type the key. */
    private fun release() {
        handler.removeCallbacks(longPress); handler.removeCallbacks(repeat)
        val k = down; down = null; pointer = -1
        if (k != null) {
            if (popup.isNotEmpty() && popupSel >= 0) listener.onText(popup[popupSel])
            else if (!spaceDragged && !repeating) fire(k)
        }
        popup = emptyList(); popupKey = null; popupSel = -1
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (e.y < toolbarH) {
                    downToolbar = (0 until slots).firstOrNull { toolRect(it).contains(e.x, e.y) } ?: -1
                    if (downToolbar >= 0) { listener.onPress(); if (suggestions.isNotEmpty()) invalidate() }
                    return true
                }
                press(e.x, e.y, e.getPointerId(0))
            }
            // Fast two-thumb typing: a second finger lands before the first lifts. Type the first key
            // now and follow the new finger, instead of dropping the second key.
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (downToolbar >= 0) return true
                val i = e.actionIndex
                if (e.getY(i) < toolbarH) return true
                if (down != null && popup.isEmpty() && !spaceDragged && !repeating) release()
                else if (down != null) return true     // first finger is choosing a popup or moving the cursor
                press(e.getX(i), e.getY(i), e.getPointerId(i))
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (e.getPointerId(e.actionIndex) == pointer) release()
            }
            MotionEvent.ACTION_MOVE -> {
                val k = down ?: return true
                val pi = e.findPointerIndex(pointer).takeIf { it >= 0 } ?: return true
                val ex = e.getX(pi); val ey = e.getY(pi)
                if (popup.isNotEmpty()) {
                    val idx = ((ex - popupLeft) / popupCell).toInt().coerceIn(0, popup.size - 1)
                    if (idx != popupSel) { popupSel = idx; invalidate() }
                } else if (k.code == Codes.SPACE) {
                    if (abs(ex - downX) > 16 * d || spaceDragged) {
                        spaceDragged = true; handler.removeCallbacks(longPress)
                        val step = 14 * d
                        while (abs(ex - lastCursorX) >= step) {
                            val dir = if (ex > lastCursorX) 1 else -1
                            listener.onCursorMove(dir); lastCursorX += dir * step
                        }
                    }
                } else if (k.code != Codes.DEL && !k.contains(ex, ey) && (ey < k.t - rowH || abs(ex - (k.l + k.r) / 2) > rowH * 1.4f)) {
                    handler.removeCallbacks(longPress)
                }
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress); handler.removeCallbacks(repeat)
                if (downToolbar >= 0) {
                    val i = downToolbar; downToolbar = -1
                    if (suggestions.isNotEmpty()) {
                        val n = suggestions.size
                        invalidate()
                        if (toolRect(i).contains(e.x, e.y)) when (i) {
                            0 -> suggestions = emptyList()          // show the icons until the text changes
                            n + 1 -> listener.onToolbar(Tool.MIC)
                            else -> listener.onSuggestion(i - 1)
                        }
                    }
                    else if (i < toolIds.size && toolRect(i).contains(e.x, e.y)) listener.onToolbar(toolIds[i])
                    return true
                }
                if (e.getPointerId(e.actionIndex) == pointer) release()
                else { down = null; pointer = -1; popup = emptyList(); popupKey = null; popupSel = -1; invalidate() }
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress); handler.removeCallbacks(repeat)
                down = null; pointer = -1; downToolbar = -1; popup = emptyList(); popupKey = null; invalidate()
            }
        }
        return true
    }

    private fun fire(k: Key) {
        when (k.code) {
            0 -> listener.onText(k.label)
            Codes.SPACE -> listener.onText(" ")
            Codes.SHIFT -> {
                // A quick second tap always means caps lock, even when auto-capitalisation had turned shift on.
                val now = System.currentTimeMillis()
                shift = if (now - lastShiftTap < 350) 2 else if (shift == 0) 1 else 0
                lastShiftTap = if (shift == 2) 0 else now
                rebuild()
            }
            Codes.SYM -> setLayer(Layer.SYMBOLS1)
            Codes.SYM1 -> setLayer(Layer.SYMBOLS1)
            Codes.SYM2 -> setLayer(Layer.SYMBOLS2)
            Codes.ABC -> { setLayer(Layer.LETTERS); listener.onCode(Codes.ABC) }   // lets the service re-check auto-capitals
            else -> listener.onCode(k.code)
        }
    }
    private var lastShiftTap = 0L

    /** Called by service after each commit so one-shot shift resets and auto-cap applies. */
    fun afterCommit(autoCapNow: Boolean) {
        if (layer != Layer.LETTERS) return
        val want = when { shift == 2 -> 2; autoCapNow -> 1; else -> 0 }
        if (want != shift) { shift = want; rebuild() }
    }
    fun consumeOneShot() { if (shift == 1) { shift = 0; rebuild() } }
}
