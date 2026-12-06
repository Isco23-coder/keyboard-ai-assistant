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

class KeyboardTypingTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val dev = UiDevice.getInstance(inst)
    private val ctx: Context = inst.targetContext
    private val ime = "${ctx.packageName}/.KeyboardService"

    @Before fun setUp() {
        dev.executeShellCommand("ime enable $ime")
        dev.executeShellCommand("ime set $ime")
        ctx.startActivity(Intent(ctx, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        dev.wait(Until.hasObject(By.text("Try typing here")), 8000)
    }

    @Test fun keyboardShowsAndTypesLetters() {
        val field = dev.findObject(By.text("Try typing here"))
        field.click()
        val kb = dev.wait(Until.findObject(By.desc("SS Keyboard")), 8000)
        assertNotNull("keyboard did not appear", kb)
        val b = kb.visibleBounds
        val d = ctx.resources.displayMetrics.density
        val rowH = 50 * d
        val qwertyY = (b.top + 44 * d + rowH * 1.5f).toInt()   // toolbar + number row + half a row
        fun colX(i: Int) = (b.left + b.width() * (0.03f + 0.094f * i + 0.047f)).toInt()
        dev.click(colX(0), qwertyY)  // q
        dev.click(colX(1), qwertyY)  // w
        dev.waitForIdle()
        val all = dev.findObjects(By.clazz("android.widget.EditText")).map { it.text + "|" + it.isFocused }
        val typed = dev.findObjects(By.clazz("android.widget.EditText")).firstOrNull { it.isFocused }?.text
        assertEquals("qw (edits=$all, kb=$b)", "qw", typed)
    }
}
