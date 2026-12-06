package com.zarni.sskeyboard

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View

/** Haptic level: 0 off, 1 system keyboard tap, 2 light tick, 3 firm click. */
class Haptics(private val ctx: Context) {
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31)
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

    fun keyDown(v: View, level: Int) {
        when (level) {
            0 -> Unit
            1 -> v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            2 -> predefined(VibrationEffect.EFFECT_TICK)
            else -> predefined(VibrationEffect.EFFECT_CLICK)
        }
    }

    fun longPress(v: View, level: Int) {
        if (level == 0) return
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    private fun predefined(effect: Int) {
        vibrator?.takeIf { it.hasVibrator() }?.vibrate(VibrationEffect.createPredefined(effect))
    }
}
