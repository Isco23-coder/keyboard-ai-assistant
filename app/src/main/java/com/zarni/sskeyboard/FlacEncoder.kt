package com.zarni.sskeyboard

import java.io.ByteArrayOutputStream

/**
 * Lossless FLAC encoder for a voice clip (16-bit mono PCM). The decoded audio is bit-for-bit the
 * same as the input, so Gemini hears exactly what it would from WAV, in roughly half the bytes.
 * Uses fixed linear predictors and partitioned Rice coding, which is plenty for speech.
 */
object FlacEncoder {
    private const val BLOCK = 4096

    fun encode(pcm: ByteArray, rate: Int = VoiceClip.RATE): ByteArray {
        val n = pcm.size / 2
        val samples = IntArray(n) { (pcm[it * 2 + 1].toInt() shl 8) or (pcm[it * 2].toInt() and 0xFF) }
        val out = ByteArrayOutputStream(pcm.size / 2 + 64)
        out.write("fLaC".toByteArray())
        val info = Bits()
        info.put(1, 1); info.put(0, 7); info.put(34, 24)        // last metadata block, STREAMINFO, 34 bytes
        info.put(BLOCK, 16); info.put(BLOCK, 16)                  // min and max block size (last block may be shorter)
        info.put(0, 24); info.put(0, 24)                          // frame sizes unknown
        info.put(rate, 20); info.put(0, 3); info.put(15, 5)       // mono, 16 bits per sample
        info.putLong(n.toLong(), 36)
        repeat(16) { info.put(0, 8) }                             // MD5 not computed (allowed)
        out.write(info.bytes())
        var start = 0; var frame = 0
        while (start < n) {
            val len = minOf(BLOCK, n - start)
            out.write(frame(samples, start, len, frame++, rate))
            start += len
        }
        return out.toByteArray()
    }

    private fun frame(s: IntArray, start: Int, len: Int, index: Int, rate: Int): ByteArray {
        val b = Bits()
        b.put(0x3FFE, 14); b.put(0, 1); b.put(0, 1)               // sync, reserved, fixed block size
        b.put(7, 4)                                               // block size: 16-bit value at end of header
        b.put(when (rate) { 8000 -> 4; 16000 -> 5; 22050 -> 6; 24000 -> 7; 32000 -> 8; 44100 -> 9; 48000 -> 10; else -> 0 }, 4)
        b.put(0, 4); b.put(4, 3); b.put(0, 1)                     // mono, 16 bits, reserved
        utf8(b, index)
        b.put(len - 1, 16)
        b.put(crc8(b.bytes()), 8)
        subframe(b, s, start, len)
        b.alignToByte()
        val body = b.bytes()
        val crc = crc16(body)
        return body + byteArrayOf((crc shr 8).toByte(), crc.toByte())
    }

    private fun subframe(b: Bits, s: IntArray, start: Int, len: Int) {
        // Pick the fixed predictor order (0..4) with the smallest residual.
        var bestOrder = 0; var bestRes: IntArray? = null; var bestSum = Long.MAX_VALUE
        for (order in 0..minOf(4, len - 1)) {
            val r = residual(s, start, len, order)
            val sum = r.sumOf { kotlin.math.abs(it.toLong()) }
            if (sum < bestSum) { bestSum = sum; bestOrder = order; bestRes = r }
        }
        if (len <= 4 || bestRes == null) {                         // tiny block: store as is
            b.put(0, 1); b.put(1, 6); b.put(0, 1)
            for (i in 0 until len) b.putSigned(s[start + i], 16)
            return
        }
        b.put(0, 1); b.put(8 or bestOrder, 6); b.put(0, 1)        // FIXED subframe of this order
        for (i in 0 until bestOrder) b.putSigned(s[start + i], 16)
        rice(b, bestRes, len, bestOrder)
    }

    private fun residual(s: IntArray, st: Int, len: Int, order: Int) = IntArray(len - order) { j ->
        val i = st + j + order
        when (order) {
            0 -> s[i]
            1 -> s[i] - s[i - 1]
            2 -> s[i] - 2 * s[i - 1] + s[i - 2]
            3 -> s[i] - 3 * s[i - 1] + 3 * s[i - 2] - s[i - 3]
            else -> s[i] - 4 * s[i - 1] + 6 * s[i - 2] - 4 * s[i - 3] + s[i - 4]
        }
    }

    /** Residual coding method 0 (4-bit Rice parameters), choosing the best partition order. */
    private fun rice(b: Bits, r: IntArray, len: Int, order: Int) {
        val u = LongArray(r.size) { val v = r[it].toLong(); (v shl 1) xor (v shr 63) }
        var best: Pair<Int, IntArray>? = null; var bestBits = Long.MAX_VALUE
        for (p in 0..6) {
            if (len % (1 shl p) != 0 || (len shr p) <= order) break
            val parts = 1 shl p
            val ks = IntArray(parts)
            var total = 0L
            var idx = 0
            for (k in 0 until parts) {
                val count = (len shr p) - if (k == 0) order else 0
                var bestK = 0; var bestKBits = Long.MAX_VALUE
                for (param in 0..14) {
                    var bits = count.toLong() * (param + 1)
                    for (j in idx until idx + count) bits += u[j] shr param
                    if (bits < bestKBits) { bestKBits = bits; bestK = param }
                }
                ks[k] = bestK; total += bestKBits + 4; idx += count
            }
            if (total < bestBits) { bestBits = total; best = p to ks }
        }
        val (p, ks) = best!!
        b.put(0, 2); b.put(p, 4)
        var idx = 0
        for (k in ks.indices) {
            val count = (len shr p) - if (k == 0) order else 0
            val param = ks[k]
            b.put(param, 4)
            for (j in idx until idx + count) {
                val v = u[j]
                b.unary(v shr param)
                if (param > 0) b.put((v and ((1L shl param) - 1)).toInt(), param)
            }
            idx += count
        }
    }

    private fun utf8(b: Bits, v: Int) {
        when {
            v < 0x80 -> b.put(v, 8)
            v < 0x800 -> { b.put(0xC0 or (v shr 6), 8); b.put(0x80 or (v and 0x3F), 8) }
            v < 0x10000 -> { b.put(0xE0 or (v shr 12), 8); b.put(0x80 or ((v shr 6) and 0x3F), 8); b.put(0x80 or (v and 0x3F), 8) }
            else -> { b.put(0xF0 or (v shr 18), 8); b.put(0x80 or ((v shr 12) and 0x3F), 8); b.put(0x80 or ((v shr 6) and 0x3F), 8); b.put(0x80 or (v and 0x3F), 8) }
        }
    }

    private fun crc8(d: ByteArray): Int {
        var c = 0
        for (x in d) { c = c xor (x.toInt() and 0xFF); repeat(8) { c = if (c and 0x80 != 0) ((c shl 1) xor 0x07) and 0xFF else (c shl 1) and 0xFF } }
        return c
    }

    private fun crc16(d: ByteArray): Int {
        var c = 0
        for (x in d) { c = c xor ((x.toInt() and 0xFF) shl 8); repeat(8) { c = if (c and 0x8000 != 0) ((c shl 1) xor 0x8005) and 0xFFFF else (c shl 1) and 0xFFFF } }
        return c
    }

    /** MSB-first bit writer. */
    private class Bits {
        private val out = ByteArrayOutputStream()
        private var acc = 0L
        private var count = 0
        fun put(v: Int, bits: Int) = putLong(v.toLong(), bits)
        fun putSigned(v: Int, bits: Int) = putLong(v.toLong() and ((1L shl bits) - 1), bits)
        fun putLong(v: Long, bits: Int) {
            for (i in bits - 1 downTo 0) {
                acc = (acc shl 1) or ((v shr i) and 1L); count++
                if (count == 8) { out.write(acc.toInt()); acc = 0; count = 0 }
            }
        }
        fun unary(zeros: Long) {
            var z = zeros
            while (count != 0 && z > 0) { putLong(0, 1); z-- }
            while (z >= 8) { out.write(0); z -= 8 }
            if (z > 0) putLong(0, z.toInt())
            putLong(1, 1)
        }
        fun alignToByte() { while (count != 0) putLong(0, 1) }
        fun bytes(): ByteArray { val c = count; val a = acc; val o = out.toByteArray(); return if (c == 0) o else o + byteArrayOf((a shl (8 - c)).toByte()) }
    }
}
