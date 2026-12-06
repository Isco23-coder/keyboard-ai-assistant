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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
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

    /**
     * Stops recording and transcribes, streaming: [onPartial] gets the text so far as soon as the
     * model starts answering, [onText] the final text. Callbacks run on the main thread.
     */
    fun stopAndTranscribe(onPartial: (String) -> Unit, onText: (String) -> Unit, onError: (String) -> Unit) {
        val f = file
        try { recorder?.stop() } catch (e: Exception) { cleanup(); onError("Recording too short"); return }
        recorder?.release(); recorder = null
        if (f == null || !f.exists() || f.length() < 800) { onError("Recording too short"); return }
        val audio = f.readBytes(); f.delete()
        transcribe(audio, "audio/aac", onPartial, onText, onError)
    }

    /** Transcribes a finished recording with the regular (non-live) API. Callbacks run on the main thread. */
    fun transcribe(audio: ByteArray, mime: String, onPartial: (String) -> Unit, onText: (String) -> Unit, onError: (String) -> Unit) {
        val key = prefs.apiKey
        if (key.isBlank()) { onError("Add your Gemini API key in SS Keyboard settings"); return }
        thread {
            try {
                val custom = prefs.model.takeUnless { it.isBlank() || it == "auto" || it == "gemini-3.5-transcribe" || it == "gemini-flash-lite-latest" }
                // Measured: 3.1 Flash-Lite answers in about a second and writes closest to what was said.
                // The others are backups: each starts only if the ones before it failed or are still silent,
                // so one voice note costs one request on the free quota.
                val models = (listOfNotNull(custom) + listOf("gemini-3.1-flash-lite", "gemini-3.5-flash-lite", "gemini-3-flash-preview")).distinct()
                val texts = ConcurrentHashMap<Int, String>()          // text so far, per model
                val finished = ConcurrentHashMap.newKeySet<Int>()       // models that completed
                val failed = ConcurrentHashMap.newKeySet<Int>()         // models that gave up
                val conns = ConcurrentHashMap<Int, HttpURLConnection>()
                val lastErr = AtomicReference<String?>(null)
                val lead = java.util.concurrent.atomic.AtomicInteger(-1)
                val t0 = System.currentTimeMillis()
                models.forEachIndexed { i, m ->
                    thread {
                        try {
                            while (lead.get() < 0 && (0 until i).any { it !in failed } && System.currentTimeMillis() - t0 < i * 3000L) Thread.sleep(30)
                            if (lead.get() >= 0 || (0 until i).any { texts.containsKey(it) }) { failed.add(i); return@thread }
                            stream(audio, mime, key, m, { conns[i] = it }) { t -> val l = lead.get(); if (l == -1 || l == i) texts[i] = t }
                            if (texts[i].isNullOrBlank()) failed.add(i) else finished.add(i)
                        }
                        catch (e: ModelUnavailable) { failed.add(i) }
                        catch (e: java.io.IOException) { failed.add(i) }
                        catch (e: Exception) { lastErr.set(e.message); failed.add(i) }
                    }
                }
                val start = System.currentTimeMillis(); var firstAt = 0L; var shown = ""
                while (System.currentTimeMillis() - start < 25000) {
                    val now = System.currentTimeMillis()
                    var leader = lead.get()
                    if (leader >= 0 && leader in failed) { texts.remove(leader); leader = -1; lead.set(-1) }
                    if (leader < 0) {
                        val ready = texts.filterValues { it.isNotBlank() }.keys.filter { it !in failed }
                        if (ready.isNotEmpty() && firstAt == 0L) firstAt = now
                        val pick = ready.minOrNull()
                        // Take the preferred model at once; a lesser one only if the preferred is late or gone.
                        val better = (0 until (pick ?: 0)).any { it !in failed }
                        if (pick != null && (!better || now - firstAt >= 700)) {
                            leader = pick; lead.set(pick)
                            conns.forEach { (j, c) -> if (j != pick) try { c.disconnect() } catch (_: Exception) {} }
                        }
                        if (pick == null && failed.size >= models.size) break
                    }
                    if (leader >= 0) {
                        val t = texts[leader].orEmpty()
                        if (leader in finished) { main.post { onText(t.trim()) }; return@thread }
                        if (t != shown) { shown = t; main.post { onPartial(t.trimStart()) } }
                    }
                    Thread.sleep(30)
                }
                conns.values.forEach { try { it.disconnect() } catch (_: Exception) {} }
                main.post { if (shown.isNotBlank()) onText(shown.trim()) else onError(lastErr.get() ?: "Gemini is busy or over the free limit. Try again in a moment") }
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

    private fun stream(audio: ByteArray, mime: String, key: String, model: String, onConn: (HttpURLConnection) -> Unit, onText: (String) -> Unit) {
        if (model !in noThinkConfig) {
            try { return stream(audio, mime, key, model, true, onConn, onText) }
            catch (e: ThinkingRejected) { noThinkConfig.add(model) }
        }
        stream(audio, mime, key, model, false, onConn, onText)
    }

    private fun stream(audio: ByteArray, mime: String, key: String, model: String, fast: Boolean, onConn: (HttpURLConnection) -> Unit, onText: (String) -> Unit) {
        // Flash models "think" before answering by default, which adds seconds. Transcription needs no thinking.
        val gen = JSONObject().put("temperature", 0)
        if (fast) gen.put("thinkingConfig",
            if (model.startsWith("gemini-2")) JSONObject().put("thinkingBudget", 0)
            else JSONObject().put("thinkingLevel", if (model.contains("lite")) "minimal" else "low"))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray()
            .put(JSONObject().put("text", PROMPT))
            .put(JSONObject().put("inline_data", JSONObject()
                .put("mime_type", mime)
                .put("data", Base64.encodeToString(audio, Base64.NO_WRAP)))))))
            .put("generationConfig", gen)
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:streamGenerateContent?alt=sse")
            .openConnection() as HttpURLConnection
        onConn(conn)
        conn.requestMethod = "POST"
        conn.connectTimeout = 8000; conn.readTimeout = 20000
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", key)
        conn.doOutput = true
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        if (code !in 200..299) {
            val resp = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 404 || code == 503 || code == 500 || code == 429) throw ModelUnavailable()
            if (fast && code == 400 && resp.contains("thinking", ignoreCase = true)) throw ThinkingRejected()
            if (code == 400 || code == 403) throw RuntimeException("Gemini rejected the request. Check your API key and model name")
            throw RuntimeException("Gemini error $code")
        }
        val sb = StringBuilder()
        conn.inputStream.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (!line.startsWith("data:")) continue
                val parts = JSONObject(line.substring(5).trim()).optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts") ?: continue
                for (i in 0 until parts.length()) {
                    val p = parts.getJSONObject(i)
                    if (!p.optBoolean("thought")) sb.append(p.optString("text"))
                }
                onText(sb.toString())
            }
        }
    }

    private fun cleanup() {
        try { recorder?.stop() } catch (_: Exception) {}
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null; file?.delete(); file = null
    }
}

private val noThinkConfig: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
private class ThinkingRejected : RuntimeException()

private const val PROMPT =
    "Transcribe this audio verbatim: write down exactly the words the speaker says, word for word, in the order said. " +
    "The speaker talks casual spoken Burmese (Myanmar), sometimes mixed with English. " +
    "Do NOT correct, improve, polish, formalize or rephrase anything. Do not fix grammar or what seem like mistakes. " +
    "Keep colloquial words and particles exactly as spoken (for example ကွာ ဟ နော် လေ ပဲ ဘူး ငါ နင် မင်း) and never swap them for formal or polite forms. " +
    "Do not add, drop, repeat, reorder or summarize words, and do not translate. " +
    "Write Burmese in Myanmar Unicode script (never Zawgyi, never romanized), including loanwords said the Burmese way such as ဒီဇိုင်း; " +
    "write words spoken in English in English letters. " +
    "Only add ၊ or ။ where the speaker clearly pauses. If there is no speech, output nothing. Output only the transcript."

class ModelUnavailable : RuntimeException("Gemini is busy or over the free limit. Try again in a moment")
