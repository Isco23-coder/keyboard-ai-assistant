package com.zarni.sskeyboard

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * Drives the real keyboard with touch events, the way fingers would, and checks the text that ends
 * up in a real text field. Runs on the computer (Robolectric), no phone needed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TypingTest {
    private lateinit var svc: KeyboardService
    private lateinit var kb: KeyboardView
    private lateinit var edit: EditText
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun open(lang: String = "EN", numberRow: Boolean = true, ime: Int = EditorInfo.IME_ACTION_SEND, multiLine: Boolean = false, haptic: Int = 0, cls: Int = 0) {
        ctx.getSharedPreferences("kb", 0).edit().clear()
            .putString("lang", lang).putBoolean("number_row", numberRow).putInt("haptic", haptic).commit()
        svc = Robolectric.buildService(KeyboardService::class.java).create().get()
        svc.onCreateInputView()
        edit = EditText(ctx)
        val ei = EditorInfo().apply {
            inputType = if (cls != 0) cls else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                (if (multiLine) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
            imeOptions = ime or (if (multiLine) EditorInfo.IME_FLAG_NO_ENTER_ACTION else 0)
        }
        // The field itself gets the same settings; onCreateInputConnection fills in its own EditorInfo.
        edit.inputType = ei.inputType; edit.imeOptions = ei.imeOptions
        svc.testConnection = edit.onCreateInputConnection(EditorInfo())
        svc.testEditorInfo = ei
        svc.testKeySink = { edit.dispatchKeyEvent(it) }
        svc.onStartInputView(ei, false)
        kb = svc.keyboardView
        layout()
    }

    private fun layout() {
        kb.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        kb.layout(0, 0, 1080, kb.measuredHeight)
        kb.rebuild()
    }

    private fun idle(ms: Long = 0) { if (ms > 0) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)) else shadowOf(Looper.getMainLooper()).idle() }
    private fun key(label: String) = kb.rows.flatten().firstOrNull { it.label == label } ?: error("no key '$label' in ${kb.rows.flatten().map { it.label }}")
    private fun code(c: Int) = kb.rows.flatten().first { it.code == c }
    private fun cx(k: Key) = (k.l + k.r) / 2
    private fun cy(k: Key) = (k.t + k.b) / 2
    private var t0 = SystemClock.uptimeMillis()

    private fun ev(action: Int, vararg ptrs: Triple<Int, Float, Float>) {
        val props = ptrs.map { MotionEvent.PointerProperties().apply { id = it.first; toolType = MotionEvent.TOOL_TYPE_FINGER } }.toTypedArray()
        val coords = ptrs.map { MotionEvent.PointerCoords().apply { x = it.second; y = it.third; pressure = 1f; size = 1f } }.toTypedArray()
        val e = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), action, ptrs.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
        kb.dispatchTouchEvent(e); e.recycle(); idle()
    }
    private fun down(k: Key) = ev(MotionEvent.ACTION_DOWN, Triple(0, cx(k), cy(k)))
    private fun up(k: Key) = ev(MotionEvent.ACTION_UP, Triple(0, cx(k), cy(k)))
    private fun tap(k: Key) { down(k); up(k) }
    private fun tap(label: String) = tap(key(label))
    private fun type(s: String) = s.forEach { tap(it.toString()) }
    private val text get() = edit.text.toString()

    @Test fun typesLettersWithCapitalAtStart() {
        open()
        tap("Q"); type("wer")
        assertEquals("Qwer", text)
    }

    @Test fun twoThumbRolloverKeepsBothKeys() {
        open()
        val a = key("A"); down(a)
        val s0 = kb.rows.flatten().first { it.label.equals("s", true) }
        // second finger lands on s before the first lifts
        ev(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), Triple(0, cx(a), cy(a)), Triple(1, cx(s0), cy(s0)))
        ev(MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), Triple(0, cx(a), cy(a)), Triple(1, cx(s0), cy(s0)))
        ev(MotionEvent.ACTION_UP, Triple(1, cx(s0), cy(s0)))
        assertEquals("As", text)
    }

    @Test fun longPressShiftLocksCaps() {
        open(); tap("Q"); assertEquals("Q", text)
        val sh = code(Codes.SHIFT); down(sh); idle(500); up(sh)
        tap("W"); tap("E")
        assertEquals("QWE", text)
    }

    @Test fun doubleTapShiftLocksCapsEvenAfterAutoCap() {
        open()   // empty field: auto-capital is on
        val sh = code(Codes.SHIFT); tap(sh); tap(sh)
        tap("A"); tap("B")
        assertEquals("AB", text)
    }

    @Test fun shiftIsOneShot() {
        open(); type("Hello".take(1)); type("i")
        val sh = code(Codes.SHIFT); tap(sh); tap("T"); tap("x")
        assertEquals("HiTx", text)
    }

    @Test fun capitalAfterSentenceEnd() {
        open(); tap("H"); type("i"); tap("."); tap(code(Codes.SPACE)); tap("Y")
        assertEquals("Hi. Y", text)
    }

    @Test fun deleteRemovesLastLetter() {
        open(); tap("A"); type("bc"); tap(code(Codes.DEL))
        assertEquals("Ab", text)
    }

    @Test fun globeOnSymbolPageGoesToLetters() {
        open("EN")
        tap(code(Codes.SYM)); assertEquals(Layer.SYMBOLS1, kb.layer)
        tap(code(Codes.LANG))
        assertEquals(Layer.LETTERS, kb.layer); assertEquals("MY", kb.lang)
        tap("က"); assertEquals("က", text)
    }

    @Test fun burmeseSentenceNoSpace() {
        open("MY")
        tap("န"); tap("င"); tap("်")
        tap("ေ"); tap("န")
        tap("မ"); tapShifted("ှ")
        tap("ေ"); tap("က"); tap("ာ"); tap("င"); tap("်"); tap("း")
        assertEquals("နင်နေမှကောင်း", text)
    }

    private fun tapShifted(label: String) {
        tap(code(Codes.SHIFT)); tap(label)
    }

    @Test fun tallAaAfterNga() {
        open("MY"); tap("င"); tap("ာ")
        assertEquals("ငါ", text)
    }

    @Test fun enterShowsArrowWhereItAddsLines() {
        open(multiLine = true)
        assertEquals("↵", code(Codes.ENTER).label)
        open(ime = EditorInfo.IME_ACTION_SEND)
        assertEquals("Send", code(Codes.ENTER).label)
    }

    @Test fun longPressGivesTopRowNumberWithoutNumberRow() {
        open(numberRow = false)
        val e = key("E"); down(e); idle(500); up(e)
        assertEquals("3", text)
    }

    @Test fun burmeseDigitByLongPressWithoutNumberRow() {
        open("MY", numberRow = false)
        val k = key("ဆ"); down(k); idle(500); up(k)
        assertEquals("၁", text)
    }

    private fun vibrator() = shadowOf(ctx.getSystemService(android.os.VibratorManager::class.java).defaultVibrator)

    @Test fun keyPressVibrates() {
        open(haptic = 1)
        down(key("Q"))
        assertTrue("no vibration on key press", vibrator().isVibrating)
        assertEquals(Haptics.LIGHT_MS, vibrator().milliseconds)
        up(key("Q"))
    }

    @Test fun noVibrationWhenOff() {
        open(haptic = 0)
        tap("Q")
        assertFalse(vibrator().isVibrating)
    }

    private fun tapSuggestion(word: String) {
        val i = kb.suggestions.indexOf(word)
        assertTrue("'$word' not in ${kb.suggestions}", i >= 0)
        val r = kb.toolRect(i + 1)
        ev(MotionEvent.ACTION_DOWN, Triple(0, r.centerX(), r.centerY()))
        ev(MotionEvent.ACTION_UP, Triple(0, r.centerX(), r.centerY()))
    }

    @Test fun suggestsAndCompletesEnglishWord() {
        Dicts.load(ctx)
        open()
        tap("H"); type("el")            // auto-capital: "Hel"
        assertEquals("Hel", text)
        assertTrue(kb.suggestions.toString(), "Hello" in kb.suggestions)
        tapSuggestion("Hello")
        assertEquals("Hello ", text)
        assertTrue("bar shows the toolbar again after a space", kb.suggestions.isEmpty())
    }

    @Test fun noSuggestionsForBurmese() {
        Dicts.load(ctx)
        open(lang = "MY")
        edit.setText("\u1019\u1004\u103A\u1039\u1002\u101C")      // "မင်္ဂလ"
        edit.setSelection(edit.text.length)
        svc.onUpdateSelection(0, 0, edit.text.length, edit.text.length, -1, -1)
        assertTrue(kb.suggestions.toString(), kb.suggestions.isEmpty())
    }

    @Test fun backArrowShowsToolbar() {
        Dicts.load(ctx)
        open()
        tap("H"); type("el")
        assertTrue(kb.suggestions.isNotEmpty())
        val r = kb.toolRect(0)
        ev(MotionEvent.ACTION_DOWN, Triple(0, r.centerX(), r.centerY()))
        ev(MotionEvent.ACTION_UP, Triple(0, r.centerX(), r.centerY()))
        assertTrue(kb.suggestions.isEmpty())
        tap("p")
        assertTrue("words come back with the next letter", kb.suggestions.isNotEmpty())
    }

    @Test fun numberFieldShowsNumberPad() {
        open(cls = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val labels = kb.rows.flatten().map { it.label }
        assertTrue(labels.toString(), labels.containsAll(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")))
        assertFalse("no letters on the number pad", "q" in labels || "Q" in labels)
        assertEquals(4, kb.rows.size)
        val seen = Prefs(ctx).recentFields.first()
        assertTrue(seen, "number box" in seen && "number pad" in seen)   // shown in Settings for bug reports
        tap("5"); tap("0"); tap("."); tap("2")
        assertEquals("50.2", text)
        tap(code(Codes.DEL))
        assertEquals("50.", text)
    }

    @Test fun phoneFieldShowsPhonePad() {
        open(cls = InputType.TYPE_CLASS_PHONE)
        val labels = kb.rows.flatten().map { it.label }
        assertTrue(labels.toString(), labels.containsAll(listOf("1", "0", "*", "#", "+")))
        assertFalse("q" in labels || "Q" in labels)
        tap("+"); tap("9"); tap("5")
        assertEquals("+95", text)
    }

    @Test fun textFieldStillShowsLetters() {
        open()
        assertTrue(kb.rows.flatten().any { it.label == "Q" })
    }
}
