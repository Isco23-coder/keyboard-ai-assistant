package com.zarni.sskeyboard

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View

/**
 * Key vibration: 0 off, 1 light, 2 medium, 3 strong.
 *
 * The keyboard drives the vibration motor itself, like Samsung Keyboard and Gboard. Two things made
 * the motor stay still before:
 *  - a plain vibrate() from a short buzz counts as "touch" vibration, which is muted when the phone's
 *    "Touch feedback" switch is off, and Android also drops it when it thinks the keyboard's process
 *    is in the background. Marking it as hardware feedback (what physical buttons use) avoids both.
 *  - 12 ms at a third of full strength is too short and too weak for many motors to move at all.
 */
class Haptics(ctx: Context) {
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31)
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

    private fun buzz(ms: Long, amplitude: Int) {
        val v = vibrator?.takeIf { it.hasVibrator() } ?: return
        val amp = if (v.hasAmplitudeControl()) amplitude else VibrationEffect.DEFAULT_AMPLITUDE
        val effect = VibrationEffect.createOneShot(ms, amp)
        try {
            if (Build.VERSION.SDK_INT >= 33)
                v.vibrate(effect, VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_HARDWARE_FEEDBACK).build())
            else
                @Suppress("DEPRECATION")
                v.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        } catch (_: Exception) {
            try { v.vibrate(effect) } catch (_: Exception) {}
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun keyDown(view: View, level: Int) {
        when (level) {
            0 -> Unit
            1 -> buzz(LIGHT_MS, 120)
            2 -> buzz(28, 190)
            else -> buzz(40, 255)
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun longPress(view: View, level: Int) {
        if (level == 0) return
        buzz(45, 230)
    }

    companion object { const val LIGHT_MS = 20L }
}
