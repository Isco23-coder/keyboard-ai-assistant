package com.zarni.sskeyboard

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import java.io.ByteArrayOutputStream

/**
 * Compresses a voice clip (16-bit mono PCM) to AAC-LC in an ADTS stream, about five times smaller
 * than WAV, so it uploads faster. Tested: Gemini transcribes 48 kbps AAC as accurately as WAV.
 */
object AacEncoder {
    private const val MIME = "audio/mp4a-latm"

    /** Returns the ADTS bytes, or null if this phone can't encode (the caller then sends WAV). */
    fun encode(pcm: ByteArray, rate: Int = VoiceClip.RATE, bitrate: Int = 48000): ByteArray? {
        val codec = try { MediaCodec.createEncoderByType(MIME) } catch (e: Exception) { return null }
        return try {
            val fmt = MediaFormat.createAudioFormat(MIME, rate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val out = ByteArrayOutputStream(pcm.size / 4)
            val info = MediaCodec.BufferInfo()
            var pos = 0
            var inputDone = false
            val deadline = System.currentTimeMillis() + 5000
            while (System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(5000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        buf.clear()
                        val n = minOf(buf.remaining() and 1.inv(), pcm.size - pos)
                        buf.put(pcm, pos, n)
                        val us = pos / 2 * 1_000_000L / rate
                        pos += n
                        inputDone = pos >= pcm.size
                        codec.queueInputBuffer(i, 0, n, us, if (inputDone) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5000)
                if (o >= 0) {
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val b = codec.getOutputBuffer(o)!!
                        b.position(info.offset); b.limit(info.offset + info.size)
                        val frame = ByteArray(info.size).also { b.get(it) }
                        out.write(adtsHeader(info.size, rate)); out.write(frame)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return out.toByteArray().takeIf { it.size > 100 }
                }
            }
            null
        } catch (e: Exception) { null }
        finally { try { codec.stop() } catch (_: Exception) {}; codec.release() }
    }

    private val rates = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

    /** 7-byte ADTS header for one AAC-LC mono frame of [size] bytes. */
    fun adtsHeader(size: Int, rate: Int): ByteArray {
        val len = size + 7
        val freq = rates.indexOf(rate).also { require(it >= 0) }
        val ch = 1
        return byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(),
            ((1 shl 6) or (freq shl 2) or (ch shr 2)).toByte(),          // profile LC, sample rate, channels
            (((ch and 3) shl 6) or (len shr 11)).toByte(),
            ((len shr 3) and 0xFF).toByte(),
            (((len and 7) shl 5) or 0x1F).toByte(),
            0xFC.toByte())
    }
}
