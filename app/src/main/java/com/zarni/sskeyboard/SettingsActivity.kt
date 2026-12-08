package com.zarni.sskeyboard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.inputmethod.InputMethodManager
import android.widget.*

class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = Prefs(this)
        val d = resources.displayMetrics.density
        val p = (20 * d).toInt()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(p, p, p, p) }
        fun title(t: String) = TextView(this).apply { text = t; textSize = 13f; setPadding(0, p, 0, (4 * d).toInt()); alpha = 0.6f }
        fun button(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }
        fun check(t: String, v: Boolean, f: (Boolean) -> Unit) = CheckBox(this).apply { text = t; isChecked = v; setOnCheckedChangeListener { _, c -> f(c) } }

        col.addView(TextView(this).apply { text = "SS Keyboard"; textSize = 26f })
        // A normal sentence field (capital at sentence start), like most apps' message boxes.
        col.addView(EditText(this).apply { hint = "Try typing here"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE })
        val status = TextView(this).apply { text = "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})"; textSize = 13f; alpha = 0.7f }
        var pending: Updater.Info? = null
        val update = Button(this)
        fun checkNow() {
            update.text = "Check for updates"; status.text = "Checking for updates…"
            Updater.check { info, err ->
                pending = info
                status.text = err ?: if (info != null) "Update available: ${info.versionName} (build ${info.versionCode}). ${info.notes}"
                              else "You're up to date. Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})"
                update.text = if (info != null) "Update to ${info.versionName}" else "Check for updates"
            }
        }
        update.setOnClickListener {
            val p = pending
            if (p == null) checkNow() else { status.text = "Downloading…"; Updater.downloadAndInstall(this, p) { status.text = it } }
        }
        col.addView(status); col.addView(update)
        col.addView(button("1. Enable keyboard") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) })
        col.addView(button("2. Switch to SS Keyboard") { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() })
        col.addView(button("3. Allow microphone") { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) })

        col.addView(title("Voice typing (Gemini)"))
        val key = EditText(this).apply { hint = "Gemini API key"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; setText(prefs.apiKey) }
        val model = EditText(this).apply { hint = "Model"; setText(prefs.model) }
        col.addView(key); col.addView(model)
        col.addView(button("Save voice settings") { prefs.apiKey = key.text.toString(); prefs.model = model.text.toString().ifBlank { "auto" }; toast("Saved") })

        col.addView(title("Typing"))
        col.addView(check("Burmese keyboard (Myanmar Unicode)", prefs.burmese) { prefs.burmese = it; if (!it) prefs.lang = "EN" })
        col.addView(check("Number row", prefs.numberRow) { prefs.numberRow = it })
        col.addView(check("Word suggestions", prefs.suggestions) { prefs.suggestions = it })
        col.addView(check("Auto-capitalise", prefs.autoCap) { prefs.autoCap = it })
        col.addView(check("Double-space inserts a period", prefs.doubleSpacePeriod) { prefs.doubleSpacePeriod = it })

        col.addView(title("Vibration on key press"))
        val rg = RadioGroup(this)
        listOf("Off", "Light", "Medium", "Strong").forEachIndexed { i, s ->
            rg.addView(RadioButton(this).apply { text = s; id = 100 + i; isChecked = prefs.haptic == i })
        }
        rg.setOnCheckedChangeListener { _, id -> prefs.haptic = id - 100; Haptics(this).keyDown(rg, prefs.haptic) }   // feel the new strength
        col.addView(rg)

        val fsLabel = title("Key font size: ${prefs.fontSize}")
        col.addView(fsLabel)
        col.addView(SeekBar(this).apply {
            max = 12; progress = prefs.fontSize - 14
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, u: Boolean) { prefs.fontSize = 14 + v; fsLabel.text = "Key font size: ${14 + v}" }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        col.addView(title("Key height"))
        col.addView(SeekBar(this).apply {
            max = 40; progress = prefs.heightPct - 80
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, u: Boolean) { prefs.heightPct = 80 + v }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        col.addView(title("Recent text boxes (screenshot this if the wrong keyboard showed up)"))
        col.addView(TextView(this).apply {
            textSize = 12f; setTextIsSelectable(true)
            text = prefs.recentFields.joinToString("\n").ifEmpty { "Nothing yet. Type somewhere, then come back here." }
        })
        setContentView(ScrollView(this).apply { addView(col) })
        checkNow()
        if (intent.getBooleanExtra("ask_mic", false)) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
