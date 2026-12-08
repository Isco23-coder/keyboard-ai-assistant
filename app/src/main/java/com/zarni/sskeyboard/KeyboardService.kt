package com.zarni.sskeyboard

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class KeyboardService : InputMethodService(), KeyboardListener {
    private lateinit var prefs: Prefs
    private lateinit var haptics: Haptics
    private lateinit var voice: GeminiLive
    private lateinit var kb: KeyboardView
    private lateinit var root: FrameLayout
    private var emoji: EmojiPanel? = null
    private var clipPanel: ScrollView? = null
    private val clips = ArrayDeque<String>()
    private var lastSpaceAt = 0L
    private var passwordField = false
    private var noSuggest = false            // the app asked for no suggestions (e.g. emails, URLs, codes)
    private var sugg = Suggestions.NONE

    // Tests drive the keyboard against a real text field through these; on a phone they are the system's.
    internal var testConnection: android.view.inputmethod.InputConnection? = null
    internal var testEditorInfo: EditorInfo? = null
    private val conn get() = testConnection ?: currentInputConnection
    private val editorInfo get() = testEditorInfo ?: currentInputEditorInfo
    internal val keyboardView get() = kb

    internal var testKeySink: ((KeyEvent) -> Unit)? = null   // where key events go in tests (the text field)

    private fun sendKey(code: Int) {
        val sink = testKeySink
        if (sink == null) { sendDownUpKeyEvents(code); return }
        sink(KeyEvent(KeyEvent.ACTION_DOWN, code)); sink(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    companion object { @Volatile internal var running: KeyboardService? = null }   // for on-device tests

    override fun onDestroy() { if (running === this) running = null; super.onDestroy() }

    override fun onCreate() {
        super.onCreate()
        running = this
        Thread { try { Dicts.load(this) } catch (_: Exception) {} }.start()
        prefs = Prefs(this); haptics = Haptics(this); voice = GeminiLive(prefs, GeminiVoice(prefs))
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).addPrimaryClipChangedListener {
            val t = (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString()
            if (!t.isNullOrBlank()) { clips.remove(t); clips.addFirst(t); while (clips.size > 20) clips.removeLast() }
        }
    }

    override fun onCreateInputView(): View {
        kb = KeyboardView(this, this, prefs)
        root = FrameLayout(this)
        root.addView(kb, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        kb.contentDescription = "SS Keyboard"
        kb.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val nav = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom
            v.setPadding(0, 0, 0, nav)
            insets
        }
        kb.rebuild()
        return root
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        passwordField = variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        kb.voiceEnabled = !passwordField
        noSuggest = passwordField || cls != InputType.TYPE_CLASS_TEXT ||
            info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0 ||
            variation == InputType.TYPE_TEXT_VARIATION_URI || variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
        // Apps that want Enter to add a new line set NO_ENTER_ACTION; then show the return arrow, not "Send".
        kb.actionLabel = if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) "↵" else when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH -> "Search"
            EditorInfo.IME_ACTION_GO -> "Go"
            EditorInfo.IME_ACTION_SEND -> "Send"
            EditorInfo.IME_ACTION_NEXT -> "Next"
            EditorInfo.IME_ACTION_DONE -> "Done"
            else -> "↵"
        }
        pendingE = 0
        hidePanels()
        applyLang(if (prefs.burmese) prefs.lang else "EN")
        kb.shift = 0
        // Number-only fields get the number pad, phone fields the phone pad, as on Samsung.
        kb.setLayer(when (cls) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_DATETIME -> Layer.NUMBER
            InputType.TYPE_CLASS_PHONE -> Layer.PHONE
            else -> Layer.LETTERS
        })
        noteField(info)
        refreshShift()
    }

    /** Remember where the keyboard opened, so a wrong keyboard can be reported from Settings. */
    private fun noteField(info: EditorInfo) {
        val kind = when (info.inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER -> "number box"
            InputType.TYPE_CLASS_PHONE -> "phone box"
            InputType.TYPE_CLASS_DATETIME -> "date box"
            InputType.TYPE_CLASS_TEXT -> "text box"
            else -> "unknown box"
        }
        val shown = when (kb.layer) { Layer.NUMBER -> "number pad"; Layer.PHONE -> "phone pad"; else -> "letters" }
        val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date())
        val line = "$time  ${info.packageName ?: "?"}  ·  $kind (0x${Integer.toHexString(info.inputType)})  →  $shown"
        try { prefs.recentFields = listOf(line) + prefs.recentFields } catch (_: Exception) {}
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        // Drop any voice result still on its way, so it can't be typed into whatever app comes next.
        voice.cancel(); kb.recording = false; voiceRound++
        pendingE = 0
    }

    // 5: if the cursor moves for any reason other than our own typing, a waiting ေ no longer belongs
    // to the next consonant.
    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candStart: Int, candEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candStart, candEnd)
        if (newSelStart != newSelEnd || newSelStart < oldSelStart || newSelStart - oldSelStart > 2) pendingE = 0
        updateSuggestions()   // the user tapped somewhere else in the text, or the app changed it
    }

    // ---- KeyboardListener ----
    override fun onPress() { haptics.keyDown(kb, prefs.haptic) }
    override fun onLongPressHaptic() { haptics.longPress(kb, prefs.haptic) }

    override fun onText(s: String) {
        val ic = conn ?: return
        if (s == " ") {
            val now = System.currentTimeMillis()
            if (prefs.doubleSpacePeriod && now - lastSpaceAt < 450 && ic.getTextBeforeCursor(2, 0)?.matches(Regex("[A-Za-z0-9] ")) == true) {
                ic.deleteSurroundingText(1, 0); ic.commitText(". ", 1); lastSpaceAt = 0; refreshShift(); return
            }
            lastSpaceAt = now
        } else lastSpaceAt = 0
        if (kb.lang == "MY" && burmeseCompose(ic, s)) { kb.consumeOneShot(); refreshShift(); return }
        pendingE = 0
        ic.commitText(s, 1)
        kb.consumeOneShot(); refreshShift()
    }

    // Myanmar "ေ" is typed first (visual order) like Samsung's keyboard: tapping ေ then a consonant
    // yields the Unicode order consonant+ေ, and medials (ျ ြ ွ ှ) are slipped in before the ေ.
    private var pendingE = 0   // 0 none, 1 = bare ေ just tapped, 2 = consonant placed (medials may follow)
    private fun isConsonant(c: Char) = c in '\u1000'..'\u1021' || c == '\u103F' || c in '\u1023'..'\u1027' || c == '\u1029' || c == '\u102A'
    private fun isMedial(c: Char) = c in '\u103B'..'\u103E'
    private fun burmeseCompose(ic: android.view.inputmethod.InputConnection, s: String): Boolean {
        val ch = s.singleOrNull() ?: return false
        val prev = ic.getTextBeforeCursor(1, 0)?.firstOrNull()
        if (ch == '\u102C' && MyanmarText.wantsTallAa(ic.getTextBeforeCursor(3, 0) ?: "")) {
            ic.commitText("\u102B", 1); pendingE = 0; return true
        }
        if (ch == '\u1031') {   // always visual order, as on Samsung: ေ waits for the next consonant
            ic.commitText(s, 1); pendingE = 1; return true
        }
        if (prev == '\u1031' && ((pendingE == 1 && isConsonant(ch)) || (pendingE == 2 && isMedial(ch)))) {
            ic.beginBatchEdit(); ic.deleteSurroundingText(1, 0); ic.commitText(s + "\u1031", 1); ic.endBatchEdit()
            pendingE = 2
            return true
        }
        pendingE = 0
        return false
    }

    override fun onCode(code: Int) {
        val ic = conn ?: return
        pendingE = 0
        when (code) {
            Codes.DEL -> {
                val sel = ic.getSelectedText(0)
                if (!sel.isNullOrEmpty()) ic.commitText("", 1)
                else sendKey(KeyEvent.KEYCODE_DEL)
                kb.post { refreshShift() }   // after the app has applied the delete
            }
            Codes.ENTER -> {
                val ei = editorInfo
                val action = ei.imeOptions and EditorInfo.IME_MASK_ACTION
                if (ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 || action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED)
                    sendKey(KeyEvent.KEYCODE_ENTER)
                else ic.performEditorAction(action)
                refreshShift()
            }
            Codes.EMOJI -> showEmoji()
            // Like Samsung: the globe switches language and always shows that language's letters, also from
            // the symbol pages (there the change was invisible, only the space bar label changed).
            Codes.LANG -> { applyLang(if (kb.lang == "EN") "MY" else "EN"); kb.shift = 0; kb.setLayer(Layer.LETTERS); refreshShift() }
            Codes.ABC -> refreshShift()
        }
    }

    private fun applyLang(l: String) {
        kb.lang = l; prefs.lang = l
        kb.languageLabel = if (l == "MY") "မြန်မာ (Unicode)" else "English"
    }

    override fun onCursorMove(delta: Int) {
        pendingE = 0
        sendKey(if (delta > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
        haptics.keyDown(kb, if (prefs.haptic == 0) 0 else 1)   // light tick per cursor step
    }

    override fun onToolbar(id: Int) {
        when (id) {
            Tool.EMOJI -> showEmoji()
            Tool.CLIP -> showClipboard()
            Tool.MIC -> toggleVoice()
            Tool.SETTINGS, Tool.MORE -> startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    // ---- auto-capitalisation ----
    private fun shouldAutoCap(): Boolean {
        if (!prefs.autoCap || kb.lang == "MY") return false
        val ei = editorInfo ?: return false
        if (ei.inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
        return (conn?.getCursorCapsMode(ei.inputType) ?: 0) != 0
    }
    private fun refreshShift() { kb.afterCommit(shouldAutoCap()); updateSuggestions() }

    // ---- word suggestions ----
    private fun updateSuggestions() {
        if (!::kb.isInitialized) return
        sugg = computeSuggestions()
        kb.suggestions = sugg.words
    }

    private fun computeSuggestions(): Suggestions {
        if (!prefs.suggestions || noSuggest || pendingE == 1 || kb.recording) return Suggestions.NONE
        val ic = conn ?: return Suggestions.NONE
        if (!ic.getSelectedText(0).isNullOrEmpty()) return Suggestions.NONE
        val before = ic.getTextBeforeCursor(48, 0) ?: return Suggestions.NONE
        // Only while the cursor is at the end of a word (Samsung hides them in the middle of one).
        val after = ic.getTextAfterCursor(1, 0)?.firstOrNull()
        if (after != null && (after.isLetter() || after in '\u1000'..'\u109F')) return Suggestions.NONE
        val last = before.lastOrNull() ?: return Suggestions.NONE
        return when {
            last in '\u1000'..'\u109F' -> null          // English only: no suggestions for Burmese
            last.isLetter() || last == '\'' -> Dicts.en?.let { Suggest.english(it, before) }
            else -> null
        } ?: Suggestions.NONE
    }

    override fun onSuggestion(i: Int) {
        val ic = conn ?: return
        val s = sugg
        val word = s.words.getOrNull(i) ?: return
        pendingE = 0
        ic.beginBatchEdit()
        ic.deleteSurroundingText(s.replace, 0)
        ic.commitText(if (s.addSpace) "$word " else word, 1)
        ic.endBatchEdit()
        lastSpaceAt = 0
        kb.consumeOneShot(); refreshShift()
    }

    // ---- voice (Gemini) ----
    private fun toggleVoice() {
        if (passwordField) { toast("Voice is off in password fields"); return }
        if (voice.isRecording) { finishVoice(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("Allow microphone access first")
            startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("ask_mic", true))
            return
        }
        if (prefs.apiKey.isBlank()) { toast("Add your Gemini API key in SS Keyboard settings"); return }
        if (voice.start(onPartial = { showVoice(it) }, onLimit = { if (voice.isRecording) finishVoice() })) {
            kb.recording = true; updateSuggestions(); kb.invalidate(); toast("Listening… tap the mic to finish")
        }
        else toast("Couldn't start the microphone")
    }

    private fun showVoice(text: String) { conn?.setComposingText(MyanmarText.removeWordSpaces(text), 1) }

    private var voiceRound = 0

    private fun finishVoice() {
        kb.recording = false; kb.invalidate()
        toast("Transcribing…")
        val round = voiceRound
        voice.stop(
            onPartial = { if (round == voiceRound) showVoice(it) },
            onText = { text -> if (round == voiceRound) { conn?.apply { setComposingText(MyanmarText.removeWordSpaces(text), 1); finishComposingText() }; refreshShift() } },
            onError = { if (round == voiceRound) { conn?.apply { setComposingText("", 1); finishComposingText() }; toast(it) } })
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    // ---- panels ----
    private fun showEmoji() {
        hidePanels()
        val h = kb.height
        val p = emoji ?: EmojiPanel(this, prefs,
            onPick = { s -> conn?.commitText(s, 1) },
            onBack = { hidePanels() },
            onDelete = { sendKey(KeyEvent.KEYCODE_DEL) }).also { emoji = it }
        p.refreshRecents(); p.select("Smileys")
        root.addView(p, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h))
        kb.visibility = View.INVISIBLE
    }

    private fun showClipboard() {
        hidePanels()
        val d = resources.displayMetrics.density
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val fg = if (dark) 0xFFF2F2F7.toInt() else 0xFF1B1B1F.toInt()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), 0) }
        col.addView(TextView(this).apply {
            text = "Clipboard   ·   Back"; setTextColor(fg); textSize = 15f; setPadding(0, 0, 0, (10 * d).toInt())
            setOnClickListener { hidePanels() }
        })
        if (clips.isEmpty()) col.addView(TextView(this).apply { text = "Copied text will show up here."; setTextColor(fg); alpha = 0.6f })
        for (c in clips) col.addView(TextView(this).apply {
            text = c; maxLines = 3; setTextColor(fg); textSize = 15f
            setBackgroundColor(if (dark) 0xFF2C2C2E.toInt() else 0xFFFFFFFF.toInt())
            setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (6 * d).toInt() }
            setOnClickListener { conn?.commitText(c, 1); hidePanels() }
        })
        val sv = ScrollView(this).apply { setBackgroundColor(if (dark) 0xFF1C1C1E.toInt() else 0xFFD9DCE2.toInt()); addView(col) }
        clipPanel = sv
        root.addView(sv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kb.height))
        kb.visibility = View.INVISIBLE
    }

    private fun hidePanels() {
        emoji?.let { root.removeView(it) }
        clipPanel?.let { root.removeView(it); clipPanel = null }
        kb.visibility = View.VISIBLE
    }
}
