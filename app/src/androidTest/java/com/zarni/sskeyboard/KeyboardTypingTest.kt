package com.zarni.sskeyboard

import android.content.Context
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Types on the real keyboard on an Android device or emulator: taps each key where the keyboard
 * actually drew it and reads back what the text field got.
 */
class KeyboardTypingTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val dev = UiDevice.getInstance(inst)
    private val ctx: Context = inst.targetContext
    private val ime = "${ctx.packageName}/.KeyboardService"
    private val slow = 60_000L   // software emulators are slow

    @Before fun setUp() {
        ctx.getSharedPreferences("kb", 0).edit().clear().putString("lang", "EN").putInt("haptic", 0).commit()
        dev.executeShellCommand("ime enable $ime")
        dev.executeShellCommand("ime set $ime")
        ctx.startActivity(Intent(ctx, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertNotNull("settings screen did not open", dev.wait(Until.findObject(By.text("Try typing here")), slow))
        dev.findObject(By.text("Try typing here")).click()
        assertNotNull("keyboard did not appear", dev.wait(Until.findObject(By.desc("SS Keyboard")), slow))
        dev.waitForIdle()
    }

    /** Taps the key with this label (or code) at the spot the keyboard drew it. */
    private fun tap(label: String? = null, code: Int? = null) {
        var x = 0; var y = 0
        inst.runOnMainSync {
            val v = KeyboardService.running!!.keyboardView; val loc = IntArray(2); v.getLocationOnScreen(loc)
            val k = v.rows.flatten().first { if (code != null) it.code == code else it.label == label }
            x = loc[0] + ((k.l + k.r) / 2).toInt(); y = loc[1] + ((k.t + k.b) / 2).toInt()
        }
        dev.click(x, y); dev.waitForIdle(); Thread.sleep(300)
    }

    private fun fieldText(): String? = dev.findObjects(By.clazz("android.widget.EditText")).firstOrNull { it.isFocused }?.text

    @Test fun typesEnglishWithAutoCapitals() {
        tap("H"); tap("i"); tap("."); tap(code = Codes.SPACE); tap("O"); tap("k")
        dev.takeScreenshot(java.io.File(ctx.getExternalFilesDir(null), "english.png"))
        assertEquals("Hi. Ok", fieldText())
    }

    @Test fun globeFromSymbolsThenBurmese() {
        tap(code = Codes.SYM); tap(code = Codes.LANG)
        tap("ေ"); tap("က"); tap("ာ"); tap("င"); tap("်"); tap("း")
        dev.takeScreenshot(java.io.File(ctx.getExternalFilesDir(null), "burmese.png"))
        assertEquals("ကောင်း", fieldText())
        tap(code = Codes.LANG)   // back to English for the next test
    }
}
