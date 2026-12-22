package dev.skywalker.dash

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.SpeechService
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import org.vosk.android.RecognitionListener as VoskListener

enum class AState { OFF, LOADING, WAITING_WAKE, IDLE, LISTENING, THINKING, SPEAKING, ERROR }

/**
 * Wake word ("Hey Dash") runs offline with Vosk.
 * After the wake word: Android speech-to-text -> Gemini -> text-to-speech.
 */
class Assistant(
    private val activity: ComponentActivity,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
) {
    companion object {
        private const val MODEL_NAME = "vosk-model-small-en-us-0.15"
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"
        private const val GRAMMAR = "[\"hey dash\", \"dash\", \"[unk]\"]"
        private val FALLBACK_MODELS = listOf("gemini-flash-lite-latest", "gemini-2.5-flash", "gemini-2.5-flash-lite")
    }

    var state by mutableStateOf(AState.OFF)
        private set
    var status by mutableStateOf("")
        private set
    var heard by mutableStateOf("")
        private set
    var answer by mutableStateOf("")
        private set

    /** Short weather summary the UI keeps updated, passed to Gemini as context. */
    var weatherContext: String = ""

    /** Hooks so music can pause while Dash listens and talks. */
    var onVoiceStart: () -> Unit = {}
    var onVoiceEnd: () -> Unit = {}

    /** Local commands (timers, alarms). Returns a reply, or null to ask Gemini. */
    var commandHandler: (String) -> String? = { null }

    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder().callTimeout(45, TimeUnit.SECONDS).build()

    private var model: Model? = null
    private var loading = false
    private var wakeService: SpeechService? = null
    private var wakeRecognizer: Recognizer? = null
    private var stt: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var active = false
    private var tone: ToneGenerator? = null

    private val clearRunnable = Runnable {
        if (state == AState.WAITING_WAKE || state == AState.IDLE) {
            heard = ""; answer = ""
        }
    }

    fun init() {
        tts = TextToSpeech(activity) { st ->
            if (st == TextToSpeech.SUCCESS) {
                tts?.language = Locale("en", "IN")
                ttsReady = true
            }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { main.post { afterAnswer() } }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { main.post { afterAnswer() } }
        })
        try { tone = ToneGenerator(AudioManager.STREAM_MUSIC, 70) } catch (_: Exception) {}
    }

    private fun hasMic() = ContextCompat.checkSelfPermission(
        activity, Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED

    /** Called when the screen is visible. */
    fun start() {
        active = true
        if (!hasMic()) {
            state = AState.OFF
            status = "Microphone permission needed"
            return
        }
        if (state == AState.LISTENING || state == AState.THINKING || state == AState.SPEAKING) return
        if (!prefs.wakeWordEnabled) {
            stopWake()
            state = AState.IDLE
            status = ""
            return
        }
        if (model == null) loadModel() else startWake()
    }

    /** Called when the screen is hidden. */
    fun stop() {
        active = false
        stopWake()
        stt?.cancel()
        tts?.stop()
        if (!loading) state = AState.OFF
    }

    fun restart() { stop(); start() }

    fun destroy() {
        stop()
        stt?.destroy(); stt = null
        tts?.shutdown(); tts = null
        tone?.release(); tone = null
        model?.close(); model = null
    }

    // ---------- Wake word ----------

    private fun modelDir() = File(activity.filesDir, "vosk/$MODEL_NAME")

    private fun loadModel() {
        if (loading) return
        loading = true
        state = AState.LOADING
        status = "Loading voice…"
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (!File(modelDir(), ".ok").exists()) downloadModel()
                    model = Model(modelDir().absolutePath)
                }
                status = ""
                loading = false
                if (active) startWake() else state = AState.OFF
            } catch (e: Exception) {
                loading = false
                state = AState.ERROR
                status = "Voice setup failed: ${e.message ?: "unknown"} (tap the clock to talk)"
            }
        }
    }

    private fun downloadModel() {
        val root = File(activity.filesDir, "vosk")
        root.deleteRecursively()
        root.mkdirs()
        val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
        client.newCall(Request.Builder().url(MODEL_URL).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("download HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("empty download")
            val total = body.contentLength()
            var read = 0L
            var lastPct = -1
            val counting = object : FilterInputStream(body.byteStream()) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    val n = super.read(b, off, len)
                    if (n > 0 && total > 0) {
                        read += n
                        val pct = (read * 100 / total).toInt()
                        if (pct != lastPct) {
                            lastPct = pct
                            main.post { status = "Downloading voice model… $pct%" }
                        }
                    }
                    return n
                }
            }
            val rootPath = root.canonicalPath
            ZipInputStream(BufferedInputStream(counting)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val out = File(root, entry.name)
                    if (!out.canonicalPath.startsWith(rootPath)) throw IOException("bad zip entry")
                    if (entry.isDirectory) out.mkdirs() else {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { zip.copyTo(it) }
                    }
                    entry = zip.nextEntry
                }
            }
        }
        File(modelDir(), ".ok").writeText("ok")
    }

    private fun startWake() {
        val m = model ?: return
        if (!active || !prefs.wakeWordEnabled) return
        stopWake()
        try {
            val rec = Recognizer(m, 16000f, GRAMMAR)
            wakeRecognizer = rec
            wakeService = SpeechService(rec, 16000f).also { it.startListening(wakeListener) }
            state = AState.WAITING_WAKE
            status = ""
        } catch (e: Exception) {
            state = AState.ERROR
            status = "Mic busy: ${e.message ?: "unknown"}"
        }
    }

    private fun stopWake() {
        try { wakeService?.stop() } catch (_: Exception) {}
        try { wakeService?.shutdown() } catch (_: Exception) {}
        wakeService = null
        try { wakeRecognizer?.close() } catch (_: Exception) {}
        wakeRecognizer = null
    }

    private val wakeListener = object : VoskListener {
        override fun onPartialResult(hypothesis: String?) {}
        override fun onResult(hypothesis: String?) { checkWake(hypothesis) }
        override fun onFinalResult(hypothesis: String?) { checkWake(hypothesis) }
        override fun onError(exception: Exception?) {
            status = "Wake word error: ${exception?.message ?: ""}"
        }
        override fun onTimeout() {}
    }

    private fun checkWake(json: String?) {
        val text = try { JSONObject(json ?: "{}").optString("text") } catch (_: Exception) { "" }
        if (text.split(" ").contains("dash")) onWake()
    }

    private fun onWake() {
        if (state != AState.WAITING_WAKE) return
        stopWake()
        beginQuestion()
    }

    /** Tap-to-talk, also used after the wake word. */
    fun askByTap() {
        if (state == AState.LISTENING || state == AState.THINKING) return
        if (!hasMic()) { status = "Microphone permission needed"; return }
        tts?.stop()
        stopWake()
        beginQuestion()
    }

    private fun beginQuestion() {
        main.removeCallbacks(clearRunnable)
        heard = ""; answer = ""
        state = AState.LISTENING
        try { onVoiceStart() } catch (_: Exception) {}
        try { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 150) } catch (_: Exception) {}
        main.postDelayed({ listenForQuestion() }, 350)
    }

    // ---------- Question ----------

    private fun listenForQuestion() {
        if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
            finishWith("Speech recognition isn't available on this phone.")
            return
        }
        stt?.destroy()
        stt = SpeechRecognizer.createSpeechRecognizer(activity).apply {
            setRecognitionListener(object : android.speech.RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onPartialResults(partialResults: Bundle?) {
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { heard = it }
                }
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    if (text.isBlank()) finishWith("I didn't catch that.")
                    else { heard = text; ask(text) }
                }
                override fun onError(error: Int) {
                    if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                        finishWith("I didn't catch that.")
                    else finishWith("Speech error ($error). Try again.")
                }
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            })
        }
    }

    private fun ask(q: String) {
        val local = try { commandHandler(q) } catch (_: Exception) { null }
        if (local != null) {
            speak(local)
            return
        }
        val key = prefs.geminiKey
        if (key.isBlank()) {
            speak("Please add your Gemini API key in Dash settings first.")
            return
        }
        state = AState.THINKING
        scope.launch {
            val reply = withContext(Dispatchers.IO) {
                // Try the chosen model first, then lighter fallbacks if Google is busy.
                val models = (listOf(prefs.geminiModel) + FALLBACK_MODELS).distinct()
                var lastError = ""
                var result: String? = null
                for (m in models) {
                    try {
                        result = gemini(q, key, m)
                        break
                    } catch (e: Exception) {
                        lastError = e.message ?: ""
                        val msg = lastError.lowercase()
                        val tryNext = msg.contains("demand") || msg.contains("overloaded") ||
                            msg.contains("unavailable") || msg.contains("not found") ||
                            msg.contains("quota") || msg.contains("503") || msg.contains("429")
                        if (!tryNext) break
                    }
                }
                result ?: "Sorry, I couldn't reach Gemini. $lastError"
            }
            if (active) speak(reply.ifBlank { "I don't have an answer for that." })
        }
    }

    private fun gemini(q: String, key: String, modelName: String): String {
        val now = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, h:mm a", Locale.ENGLISH))
        val sys = "You are Dash, a friendly voice assistant on a desk display in ${prefs.placeName}, India. " +
            "It is now $now. $weatherContext " +
            "Answer in one to three short spoken sentences. No markdown, lists or emojis."
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
            .put("contents", JSONArray().put(
                JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", q))),
            ))
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent"
        val req = Request.Builder()
            .url(url)
            .header("x-goog-api-key", key)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val s = http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) {
                val msg = try { JSONObject(text).getJSONObject("error").getString("message") } catch (_: Exception) { "HTTP ${r.code}" }
                throw IOException(msg)
            }
            text
        }
        val parts = JSONObject(s).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        return (0 until parts.length())
            .joinToString(" ") { parts.getJSONObject(it).optString("text") }
            .replace("*", "").replace("#", "").trim()
    }

    private fun speak(text: String) {
        answer = text
        state = AState.SPEAKING
        if (ttsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "dash-${System.currentTimeMillis()}")
        } else {
            main.postDelayed({ afterAnswer() }, 5000)
        }
    }

    private fun finishWith(msg: String) {
        answer = msg
        state = AState.SPEAKING
        main.postDelayed({ afterAnswer() }, 2500)
    }

    private fun afterAnswer() {
        if (state != AState.SPEAKING) return
        state = AState.IDLE
        try { onVoiceEnd() } catch (_: Exception) {}
        if (active && prefs.wakeWordEnabled && model != null) startWake()
        main.removeCallbacks(clearRunnable)
        main.postDelayed(clearRunnable, 15000)
    }
}
