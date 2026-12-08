package com.zarni.sskeyboard

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class Prefs(ctx: Context) {
    private val plain: SharedPreferences = ctx.getSharedPreferences("kb", Context.MODE_PRIVATE)

    // API key lives in encrypted storage; falls back to plain only if the keystore fails.
    private val secure: SharedPreferences = try {
        EncryptedSharedPreferences.create(
            ctx, "kb_secure",
            MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (e: Exception) { plain }

    init {
        // Seed the key compiled into a local build into encrypted storage once, so later
        // key-free updates from GitHub keep working.
        if (BuildConfig.GEMINI_KEY.isNotBlank() && secure.getString("gemini_key", "").isNullOrBlank())
            secure.edit().putString("gemini_key", BuildConfig.GEMINI_KEY).apply()
    }

    var apiKey: String
        get() = (secure.getString("gemini_key", "") ?: "").ifBlank { BuildConfig.GEMINI_KEY }
        set(v) = secure.edit().putString("gemini_key", v.trim()).apply()
    var model: String
        get() = plain.getString("model", "auto") ?: "auto"
        set(v) = plain.edit().putString("model", v.trim()).apply()
    var haptic: Int
        get() = plain.getInt("haptic", 1)
        set(v) = plain.edit().putInt("haptic", v).apply()
    var numberRow: Boolean
        get() = plain.getBoolean("number_row", true)
        set(v) = plain.edit().putBoolean("number_row", v).apply()
    var keyPreview: Boolean
        get() = plain.getBoolean("key_preview", true)
        set(v) = plain.edit().putBoolean("key_preview", v).apply()
    var autoCap: Boolean
        get() = plain.getBoolean("auto_cap", true)
        set(v) = plain.edit().putBoolean("auto_cap", v).apply()
    var doubleSpacePeriod: Boolean
        get() = plain.getBoolean("dsp", true)
        set(v) = plain.edit().putBoolean("dsp", v).apply()
    var suggestions: Boolean
        get() = plain.getBoolean("suggestions", true)
        set(v) = plain.edit().putBoolean("suggestions", v).apply()
    var burmese: Boolean
        get() = plain.getBoolean("burmese", true)
        set(v) = plain.edit().putBoolean("burmese", v).apply()
    var lang: String
        get() = plain.getString("lang", "EN") ?: "EN"
        set(v) = plain.edit().putString("lang", v).apply()
    var fontSize: Int
        get() = plain.getInt("font_size", 19)
        set(v) = plain.edit().putInt("font_size", v).apply()
    var heightPct: Int
        get() = plain.getInt("height", 100)
        set(v) = plain.edit().putInt("height", v).apply()
    /** The last text boxes the keyboard opened in (app, kind of box, keyboard shown), newest first. */
    var recentFields: List<String>
        get() = (plain.getString("recent_fields", "") ?: "").split('\n').filter { it.isNotEmpty() }
        set(v) = plain.edit().putString("recent_fields", v.take(10).joinToString("\n")).apply()
    var recents: List<String>
        get() = (plain.getString("recents", "") ?: "").split(' ').filter { it.isNotEmpty() }
        set(v) = plain.edit().putString("recents", v.take(40).joinToString(" ")).apply()
}
