package com.zarni.sskeyboard

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Voice typing that transcribes while the user is still talking: the microphone audio goes to
 * Gemini's live transcription model as it is recorded, so the text is ready about half a second
 * after the user stops. If the live connection fails, the recording is sent to the regular API.
 * Audio is only recorded and sent between the two taps on the mic.
 */
class GeminiLive(private val prefs: Prefs, private val batch: GeminiVoice) {
    private val main = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder().pingInterval(15, TimeUnit.SECONDS).build()

    private var rec: AudioRecord? = null
    @Volatile private var recording = false
    @Volatile private var session: Session? = null
    val isRecording get() = recording

    private class Session {
        var ws: WebSocket? = null
        @Volatile var ready = false          // setup acknowledged
        @Volatile var broken = false         // connection failed; use the fallback
        @Volatile var ended = false          // user tapped stop
        @Volatile var speechStarts = 0
        @Volatile var turnsDone = 0
        @Volatile var turnClosed = false    // this phrase already counted as done
        @Volatile var interim = ""          // live guess for the phrase being spoken
        @Volatile var loud = false           // heard something above the silence level; until then nothing is sent
        val text = StringBuilder()
        val pending = ArrayList<ByteArray>() // audio not sent yet (before setup, or before anything was heard)
        val pcm = ByteArrayOutputStream()    // the whole recording, for the fallback
        var finish: (() -> Unit)? = null
    }

    /**
     * Starts recording raw 16-bit 16 kHz mono PCM with the phone's noise removal and auto-gain off.
     * [onPartial] gets the text so far whenever a spoken phrase is transcribed; [onLimit] is called
     * when the 20-second cap is reached.
     */
    @SuppressLint("MissingPermission")
    fun start(onPartial: (String) -> Unit, onLimit: () -> Unit): Boolean {
        if (recording) return true
        val key = prefs.apiKey
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 4)).also { it.startRecording() }
        } catch (e: Exception) { return false }
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); return false }
        try { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(r.audioSessionId)?.enabled = false } catch (_: Exception) {}
        try { if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(r.audioSessionId)?.enabled = false } catch (_: Exception) {}
        val s = Session()
        session = s; rec = r; recording = true
        // The live model wrote garbled Burmese on real phone speech, so it is off: the whole clip goes
        // to the regular API with the prompt instead, which transcribes Burmese correctly.
        if (USE_LIVE) connect(s, key, onPartial) else s.broken = true
        thread(name = "ss-mic") {
            val buf = ByteArray(CHUNK)
            while (recording) {
                val n = r.read(buf, 0, buf.size)
                if (n <= 0) continue
                val chunk = buf.copyOf(n)
                if (s.pcm.size() + n > VoiceClip.MAX_BYTES) { main.post { if (session === s && recording) onLimit() }; break }
                synchronized(s) {
                    s.pcm.write(chunk)
                    if (!s.broken) s.pending.add(chunk)
                    if (!s.loud && VoiceClip.level(chunk) != null) s.loud = true
                    flush(s)
                }
            }
            r.release()
        }
        return true
    }

    private fun connect(s: Session, key: String, onPartial: (String) -> Unit) {
        val req = Request.Builder().url(URL).header("x-goog-api-key", key).build()
        s.ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                val setup = JSONObject()
                    .put("model", "models/$LIVE_MODEL")
                    .put("generationConfig", JSONObject().put("responseModalities", org.json.JSONArray().put("TEXT")))
                    .put("inputAudioTranscription", JSONObject())
                ws.send(JSONObject().put("setup", setup).toString())
            }
            override fun onMessage(ws: WebSocket, text: String) {
                val m = try { JSONObject(text) } catch (e: Exception) { return }
                if (m.has("setupComplete")) {
                    synchronized(s) {
                        s.ready = true
                        flush(s)
                        if (s.ended && s.loud) sendEnd(s)
                    }
                }
                when (m.optJSONObject("voiceActivity")?.optString("type")) {
                    "ACTIVITY_START" -> { s.speechStarts++; s.turnClosed = false }
                }
                val sc = m.optJSONObject("serverContent") ?: return
                val guess = sc.optJSONObject("interimInputTranscription")?.optString("text").orEmpty()
                val t = sc.optJSONObject("inputTranscription")?.optString("text").orEmpty()
                if (guess.isNotEmpty() || t.isNotEmpty()) {
                    val now = synchronized(s.text) {
                        if (t.isNotEmpty()) { join(s.text, t); s.interim = "" } else s.interim = guess
                        if (s.interim.isEmpty()) s.text.toString() else join(StringBuilder(s.text), s.interim).toString()
                    }
                    main.post { if (session === s && !s.ended) onPartial(now.trim()) }
                }
                if ((sc.optBoolean("generationComplete") || sc.optBoolean("turnComplete")) && !s.turnClosed) {
                    s.turnClosed = true; s.turnsDone++; maybeFinish(s)
                }
            }
            // The server sends its JSON in binary frames.
            override fun onMessage(ws: WebSocket, bytes: okio.ByteString) = onMessage(ws, bytes.utf8())
            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) { s.broken = true; maybeFinish(s) }
            override fun onClosed(ws: WebSocket, code: Int, reason: String) { s.broken = true; maybeFinish(s) }
        })
    }

    private fun join(sb: StringBuilder, t: String): StringBuilder {
        if (sb.isNotEmpty() && !sb.endsWith(" ") && !t.startsWith(" ")) sb.append(' ')
        return sb.append(t)
    }

    /** Sends waiting audio once the connection is ready and the clip is not silent. Call holding the session lock. */
    private fun flush(s: Session) {
        if (!s.ready || s.broken || !s.loud) return
        for (c in s.pending) send(s, c)
        s.pending.clear()
    }

    private fun send(s: Session, chunk: ByteArray) {
        s.ws?.send(JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
            .put("data", Base64.encodeToString(chunk, Base64.NO_WRAP))
            .put("mimeType", "audio/pcm;rate=$RATE"))).toString())
    }

    private fun sendEnd(s: Session) {
        s.ws?.send(JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", true)).toString())
    }

    /** Done once the user has stopped and every phrase the server heard has been transcribed. */
    private fun maybeFinish(s: Session) {
        if (!s.ended) return
        if (s.broken || !s.loud || (s.ready && s.speechStarts > 0 && s.turnsDone >= s.speechStarts)) s.finish?.invoke()
    }

    fun cancel() {
        val s = session
        stopMic()
        session = null
        s?.ws?.cancel()
    }

    private fun stopMic() {
        recording = false
        rec?.let { try { it.stop() } catch (_: Exception) {} }  // the mic thread releases it
        rec = null
    }

    /** Stops recording and delivers the final text. Callbacks run on the main thread. */
    fun stop(onPartial: (String) -> Unit, onText: (String) -> Unit, onError: (String) -> Unit) {
        val s = session ?: return
        stopMic()
        val heard: (String) -> Unit = { t ->
            if (t.isBlank() || VoiceClip.looksLikeLoop(t)) onError(DID_NOT_HEAR) else onText(t.trim())
        }
        var done = false
        val finish = {
            main.post {
                if (!done && session === s) {
                    done = true; session = null
                    val text = synchronized(s.text) { s.text.toString().trim() }
                    s.ws?.close(1000, null)
                    val pcm = s.pcm.toByteArray()
                    val leveled = if (pcm.size < VoiceClip.MIN_BYTES) null else VoiceClip.level(pcm)
                    when {
                        pcm.size < VoiceClip.MIN_BYTES -> onError("Too short. Hold on a moment longer")
                        leveled == null -> onError(DID_NOT_HEAR)                 // silence: send nothing
                        text.isNotEmpty() && !VoiceClip.looksLikeLoop(text) && !VoiceClip.foreignScript(text) -> onText(text)
                        // Lossless FLAC: Gemini gets exactly the same audio as WAV, about a third smaller.
                        // (Lossy AAC made Gemini change words on the user's phone.)
                        else -> thread {
                            val flac = try { FlacEncoder.encode(leveled.pcm) } catch (e: Exception) { null }
                            main.post {
                                if (flac != null) batch.transcribe(flac, "audio/flac", onPartial, heard, onError)
                                else batch.transcribe(VoiceClip.wav(leveled.pcm), "audio/wav", onPartial, heard, onError)
                            }
                        }
                    }
                }
            }
            Unit
        }
        synchronized(s) {
            s.ended = true
            s.finish = finish
            if (s.ready && !s.broken && s.loud) sendEnd(s)
        }
        maybeFinish(s)
        // If the server heard no speech, or is slow to answer, don't make the user wait long.
        main.postDelayed({ if (s.speechStarts == 0) finish() }, 1500)
        main.postDelayed({ finish() }, 6000)
    }

    companion object {
        const val RATE = VoiceClip.RATE
        const val DID_NOT_HEAR = "Didn't catch that. Try again"
        const val CHUNK = 3200  // 100 ms of 16-bit mono audio
        const val USE_LIVE = false
        const val LIVE_MODEL = "gemini-3.5-transcribe-live"
        const val URL = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    }
}
