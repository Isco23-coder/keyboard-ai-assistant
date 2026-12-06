package com.zarni.sskeyboard

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Records audio only while the user has tapped the mic, sends it to a free Gemini Flash
 * model for transcription, and returns plain text. Nothing else is ever sent.
 */
class GeminiVoice(private val ctx: Context, private val prefs: Prefs) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private val main = Handler(Looper.getMainLooper())
    val isRecording get() = recorder != null

    fun start(): Boolean {
        if (recorder != null) return true
        return try {
            val f = File(ctx.cacheDir, "voice.aac").also { it.delete() }
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            r.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(16000)
            r.setAudioEncodingBitRate(64000)
            r.setOutputFile(f.absolutePath)
            r.prepare(); r.start()
            recorder = r; file = f
            true
        } catch (e: Exception) { cleanup(); false }
    }

    fun cancel() { cleanup() }

    /** Stops recording and transcribes. Callbacks run on the main thread. */
    fun stopAndTranscribe(onText: (String) -> Unit, onError: (String) -> Unit) {
        val f = file
        try { recorder?.stop() } catch (e: Exception) { cleanup(); onError("Recording too short"); return }
        recorder?.release(); recorder = null
        if (f == null || !f.exists() || f.length() < 800) { onError("Recording too short"); return }
        val key = prefs.apiKey
        if (key.isBlank()) { onError("Add your Gemini API key in SS Keyboard settings"); return }
        thread {
            try {
                val audio = f.readBytes()
                var text = ""; var err: Exception? = null
                val custom = prefs.model.takeUnless { it.isBlank() || it == "auto" || it == "gemini-3.5-transcribe" || it == "gemini-flash-lite-latest" }
                val chain = listOfNotNull(custom) + listOf("gemini-3.7-flash", "gemini-3.6-flash", "gemini-flash-latest", "gemini-3-flash-preview", "gemini-flash-lite-latest")
                for (m in chain.distinct()) {
                    try { text = transcribe(audio, key, m); err = null; break }
                    catch (e: ModelUnavailable) { err = e }
                    catch (e: java.net.SocketTimeoutException) { err = ModelUnavailable() }
                }
                err?.let { throw it }
                f.delete()
                main.post { if (text.isBlank()) onError("Didn't catch that") else onText(text) }
            } catch (e: Exception) {
                main.post { onError(e.message ?: "Voice failed") }
            }
        }
    }

    private fun transcribe(audio: ByteArray, key: String, model: String): String {
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray()
            .put(JSONObject().put("text",
                "Transcribe this audio exactly. It is casual spoken Burmese (Myanmar), often mixed with English words about apps and design. " +
                "Write Burmese words in Myanmar Unicode script (never Zawgyi, never romanized), including loanwords pronounced the Burmese way such as ဒီဇိုင်း; " +
                "keep words clearly spoken in English in English letters. " +
                "Do not translate or paraphrase. Add natural punctuation. If there is no speech, output nothing. Output only the transcript."))
            .put(JSONObject().put("inline_data", JSONObject()
                .put("mime_type", "audio/aac")
                .put("data", Base64.encodeToString(audio, Base64.NO_WRAP)))))))
            .put("generationConfig", JSONObject().put("temperature", 0))
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 10000; conn.readTimeout = 25000
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", key)
        conn.doOutput = true
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        val resp = (if (code in 200..299) conn.inputStream else conn.errorStream).bufferedReader().use { it.readText() }
        if (code == 404 || code == 503 || code == 500 || code == 429) throw ModelUnavailable()
        if (code == 400 || code == 403) throw RuntimeException("Gemini rejected the request. Check your API key and model name")
        if (code !in 200..299) throw RuntimeException("Gemini error $code")
        val parts = JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        return buildString { for (i in 0 until parts.length()) append(parts.getJSONObject(i).optString("text")) }.trim()
    }

    private fun cleanup() {
        try { recorder?.stop() } catch (_: Exception) {}
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null; file?.delete(); file = null
    }
}

class ModelUnavailable : RuntimeException("Gemini is busy or over the free limit. Try again in a moment")
