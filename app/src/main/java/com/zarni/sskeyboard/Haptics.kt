package com.zarni.sskeyboard

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View

/**
 * Key vibration: 0 off, 1 light, 2 medium, 3 strong.
 *
 * The keyboard drives the vibration motor itself, like Samsung Keyboard and Gboard. It used to ask
 * the system for its "keyboard tap" feedback, which many phones (Xiaomi in particular) keep off, so
 * there was no vibration at all.
 */
class Haptics(ctx: Context) {
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31)
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

    private fun buzz(ms: Long, amplitude: Int) {
        val v = vibrator?.takeIf { it.hasVibrator() } ?: return
        val amp = if (v.hasAmplitudeControl()) amplitude else VibrationEffect.DEFAULT_AMPLITUDE
        try { v.vibrate(VibrationEffect.createOneShot(ms, amp)) } catch (_: Exception) {}
    }

    @Suppress("UNUSED_PARAMETER")
    fun keyDown(view: View, level: Int) {
        when (level) {
            0 -> Unit
            1 -> buzz(12, 70)
            2 -> buzz(18, 140)
            else -> buzz(25, 255)
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun longPress(view: View, level: Int) {
        if (level == 0) return
        buzz(30, 200)
    }
}
