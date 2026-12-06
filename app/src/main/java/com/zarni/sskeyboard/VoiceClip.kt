package com.zarni.sskeyboard

import java.io.ByteArrayOutputStream

/** Checks and clean-up for a voice recording (raw 16-bit, 16 kHz, mono, little-endian PCM). */
object VoiceClip {
    const val RATE = 16000
    const val SILENCE_PEAK = 350
    const val MIN_BYTES = RATE * 2 * 6 / 10   // 0.6 s
    const val MAX_BYTES = RATE * 2 * 20       // 20 s

    class Leveled(val pcm: ByteArray, val peak: Int)

    /** Returns null if the clip is silent; otherwise the clip turned up so its peak is at 70% of full scale. */
    fun level(pcm: ByteArray): Leveled? {
        val samples = pcm.size / 2
        fun at(i: Int) = ((pcm[i * 2 + 1].toInt() shl 8) or (pcm[i * 2].toInt() and 0xFF)).toShort().toInt()
        var peak = 0
        for (i in 0 until samples) { val v = kotlin.math.abs(at(i)); if (v > peak) peak = v }
        if (peak < SILENCE_PEAK) return null
        val gain = (0.7 * 32767 / peak).coerceIn(1.0, 30.0)
        if (gain < 1.15) return Leveled(pcm, peak)
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val v = Math.round(at(i) * gain).toInt().coerceIn(-32768, 32767)
            out[i * 2] = v.toByte(); out[i * 2 + 1] = (v shr 8).toByte()
        }
        return Leveled(out, peak)
    }

    private val repeated = Regex("(.{2,}?)\\1{3,}")

    /** True if the model got stuck repeating itself, which happens on noise or unclear audio. */
    fun looksLikeLoop(text: String): Boolean {
        val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        var run = 1
        for (i in 1 until words.size) {
            run = if (words[i] == words[i - 1]) run + 1 else 1
            if (run >= 3) return true
        }
        return repeated.containsMatchIn(words.joinToString(""))
    }

    /** True if the text has letters that are neither Burmese nor English, a sign the model misheard. */
    fun foreignScript(text: String): Boolean = text.any { c ->
        (Character.isLetter(c) || Character.getType(c) == Character.NON_SPACING_MARK.toInt() || Character.getType(c) == Character.COMBINING_SPACING_MARK.toInt()) &&
            c !in '\u1000'..'\u109F' && c !in '\uAA60'..'\uAA7F' && c !in '\uA9E0'..'\uA9FF' &&
            c !in 'a'..'z' && c !in 'A'..'Z'
    }

    fun wav(pcm: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(pcm.size + 44)
        fun i32(v: Int) { out.write(v); out.write(v shr 8); out.write(v shr 16); out.write(v shr 24) }
        fun i16(v: Int) { out.write(v); out.write(v shr 8) }
        out.write("RIFF".toByteArray()); i32(36 + pcm.size); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); i32(16); i16(1); i16(1); i32(RATE); i32(RATE * 2); i16(2); i16(16)
        out.write("data".toByteArray()); i32(pcm.size); out.write(pcm)
        return out.toByteArray()
    }
}
