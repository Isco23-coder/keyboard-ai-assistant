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
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16000)
            r.setAudioEncodingBitRate(32000)  // smaller upload; plenty for speech
            r.setOutputFile(f.absolutePath)
            r.prepare(); r.start()
            recorder = r; file = f
            warmUp()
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
                val custom = prefs.model.takeUnless { it.isBlank() || it == "auto" || it == "gemini-3.5-transcribe" || it == "gemini-flash-lite-latest" }
                // Ask several models at once. Prefer the most accurate that answers quickly; never wait on a slow one.
                val models = (listOfNotNull(custom) + listOf("gemini-3.7-flash", "gemini-3-flash-preview", "gemini-3.1-flash-lite")).distinct()
                val results = java.util.concurrent.ConcurrentHashMap<Int, String>()
                val done = java.util.concurrent.atomic.AtomicInteger(0)
                val lastErr = java.util.concurrent.atomic.AtomicReference<String?>(null)
                models.forEachIndexed { i, m ->
                    thread {
                        try { val t = transcribe(audio, key, m); if (t.isNotBlank()) results[i] = t }
                        catch (e: ModelUnavailable) { }
                        catch (e: java.net.SocketTimeoutException) { }
                        catch (e: Exception) { lastErr.set(e.message) }
                        finally { done.incrementAndGet() }
                    }
                }
                val start = System.currentTimeMillis(); var firstAt = 0L
                while (true) {
                    val best = results.keys.minOrNull()
                    val now = System.currentTimeMillis()
                    if (best != null && firstAt == 0L) firstAt = now
                    if (best == 0 || (best != null && now - firstAt >= 1200) || done.get() >= models.size || now - start > 22000) break
                    Thread.sleep(40)
                }
                val text = results.keys.minOrNull()?.let { results[it] }.orEmpty()
                f.delete()
                main.post {
                    when {
                        text.isNotBlank() -> onText(text)
                        lastErr.get() != null -> onError(lastErr.get()!!)
                        else -> onError("Gemini is busy or over the free limit. Try again in a moment")
                    }
                }
            } catch (e: Exception) {
                main.post { onError(e.message ?: "Voice failed") }
            }
        }
    }

    /** Opens the TLS connection to Gemini while the user is still talking, so the upload starts at once. */
    private fun warmUp() {
        val key = prefs.apiKey.takeIf { it.isNotBlank() } ?: return
        thread {
            try {
                val c = URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1").openConnection() as HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 8000
                c.setRequestProperty("x-goog-api-key", key)
                val code = c.responseCode
                (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes() }  // read fully so the connection is reused
            } catch (_: Exception) {}
        }
    }

    private fun transcribe(audio: ByteArray, key: String, model: String): String {
        if (model !in noThinkConfig) {
            try { return transcribe(audio, key, model, true) }
            catch (e: ThinkingRejected) { noThinkConfig.add(model) }
        }
        return transcribe(audio, key, model, false)
    }

    private fun transcribe(audio: ByteArray, key: String, model: String, fast: Boolean): String {
        // Flash models "think" before answering by default, which adds seconds. Transcription needs no thinking.
        val gen = JSONObject().put("temperature", 0)
        if (fast) gen.put("thinkingConfig",
            if (model.startsWith("gemini-2")) JSONObject().put("thinkingBudget", 0)
            else JSONObject().put("thinkingLevel", "minimal"))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray()
            .put(JSONObject().put("text",
                "Transcribe this audio exactly. It is casual spoken Burmese (Myanmar), often mixed with English words about apps and design. " +
                "Write Burmese words in Myanmar Unicode script (never Zawgyi, never romanized), including loanwords pronounced the Burmese way such as ဒီဇိုင်း; " +
                "keep words clearly spoken in English in English letters. " +
                "Do not translate or paraphrase. Add natural punctuation. If there is no speech, output nothing. Output only the transcript."))
            .put(JSONObject().put("inline_data", JSONObject()
                .put("mime_type", "audio/aac")
                .put("data", Base64.encodeToString(audio, Base64.NO_WRAP)))))))
            .put("generationConfig", gen)
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 8000; conn.readTimeout = 20000
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", key)
        conn.doOutput = true
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        val resp = (if (code in 200..299) conn.inputStream else conn.errorStream).bufferedReader().use { it.readText() }
        if (code == 404 || code == 503 || code == 500 || code == 429) throw ModelUnavailable()
        if (fast && code == 400 && resp.contains("thinking", ignoreCase = true)) throw ThinkingRejected()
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

private val noThinkConfig: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
private class ThinkingRejected : RuntimeException()

class ModelUnavailable : RuntimeException("Gemini is busy or over the free limit. Try again in a moment")
