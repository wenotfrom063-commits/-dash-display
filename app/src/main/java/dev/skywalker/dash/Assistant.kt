package dev.skywalker.dash

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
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
 * Wake word ("Hey Flash") runs offline with Vosk.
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
        private const val GRAMMAR = "[\"hey flash\", \"flash\", \"[unk]\"]"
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

    // Conversation memory: alternating user/model turns, cleared after a quiet spell.
    private val history = mutableListOf<Pair<String, String>>()
    private var lastExchange = 0L
    private var followUp = false          // true = listening for a follow-up without the wake word
    private var endConversation = false
    private var offerFollowUp = false     // set after a real Gemini answer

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
                DebugLog.add("Voice model: ${e.message}")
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
            DebugLog.add("Wake word mic: ${e.message}")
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
        if (text.split(" ").contains("flash")) onWake()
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
        followUp = false
        endConversation = false
        main.removeCallbacks(clearRunnable)
        heard = ""; answer = ""
        state = AState.LISTENING
        try { onVoiceStart() } catch (_: Exception) {}
        try { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 150) } catch (_: Exception) {}
        main.postDelayed({ listenForQuestion() }, 700)
    }

    // ---------- Question ----------

    private var sttAttempt = 0
    private var useOnDevice = false

    private fun listenForQuestion() {
        sttAttempt = 0
        startStt()
    }

    /**
     * Speech-to-text. Error 11 ("server disconnected") and friends usually mean Google's speech
     * service dropped the connection, often right after the wake-word listener released the mic.
     * We retry automatically, alternating between Google's normal and on-device recognizers.
     */
    private fun startStt() {
        if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
            finishWith("Speech recognition isn't available on this phone.")
            return
        }
        try { stt?.destroy() } catch (_: Exception) {}
        stt = null
        val onDevice = useOnDevice && Build.VERSION.SDK_INT >= 31 &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(activity)
        stt = try {
            if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(activity)
            else SpeechRecognizer.createSpeechRecognizer(activity)
        } catch (_: Exception) {
            SpeechRecognizer.createSpeechRecognizer(activity)
        }
        stt?.apply {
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
                    if (text.isBlank()) { if (followUp) quietEnd() else finishWith("I didn't catch that.") }
                    else { heard = text; ask(text) }
                }
                override fun onError(error: Int) {
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            if (followUp) quietEnd() else finishWith("I didn't catch that.")
                        // 11 server disconnected, 4 server, 5 client, 8 busy, 3 audio, 12/13 language
                        11, 4, 5, 8, 3, 12, 13 -> retryStt(error)
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                            useOnDevice = true
                            retryStt(error)
                        }
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            finishWith("I need microphone permission. Open settings, then App permissions.")
                        else -> retryStt(error)
                    }
                }
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, activity.packageName)
            })
        }
    }

    private fun retryStt(error: Int) {
        sttAttempt++
        DebugLog.add("Speech error $error (attempt $sttAttempt, ${if (useOnDevice) "on-device" else "Google"})")
        if (sttAttempt > 3) {
            if (followUp) quietEnd()
            else finishWith("My speech recognition keeps dropping (error $error). Check that the Google app is up to date.")
            return
        }
        // Switch recognizer type and give the mic a moment before trying again.
        useOnDevice = !useOnDevice
        main.postDelayed({
            if (state == AState.LISTENING) startStt()
        }, 400L + 300L * sttAttempt)
    }

    private fun ask(q: String) {
        val lower = q.lowercase().trim()
        if (followUp && Regex("^(no|nope|nothing|that's all|that's it|thanks|thank you|stop|never mind|bye|ok|okay)( thanks| thank you| flash)?[.!]?$").matches(lower)) {
            endConversation = true
            speak(if (lower.startsWith("thank")) "You're welcome!" else "Okay.")
            return
        }
        if (System.currentTimeMillis() - lastExchange > 3 * 60_000L) history.clear()
        offerFollowUp = false
        val local = try { commandHandler(q) } catch (_: Exception) { null }
        if (local != null) {
            speak(local)
            return
        }
        val key = prefs.geminiKey
        if (key.isBlank()) {
            speak("Please add your Gemini API key in Flash settings first.")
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
            history += "user" to q
            history += "model" to reply
            while (history.size > 16) history.removeAt(0)
            lastExchange = System.currentTimeMillis()
            offerFollowUp = !reply.startsWith("Sorry, I couldn't reach Gemini")
            if (reply.startsWith("Sorry, I couldn't reach Gemini")) DebugLog.add("Gemini: $reply")
            if (active) speak(reply.ifBlank { "I don't have an answer for that." })
            else quietEnd()
        }
    }

    private fun gemini(q: String, key: String, modelName: String): String = try {
        geminiCall(q, key, modelName, withSearch = true)
    } catch (e: IOException) {
        // Some models/keys don't allow Google Search grounding: retry plain.
        val m = (e.message ?: "").lowercase()
        if (m.contains("search") || m.contains("tool") || m.contains("grounding")) geminiCall(q, key, modelName, withSearch = false)
        else throw e
    }

    private fun geminiCall(q: String, key: String, modelName: String, withSearch: Boolean): String {
        val now = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, h:mm a", Locale.ENGLISH))
        val sys = "You are Flash, a friendly, witty voice assistant on a desk display in ${prefs.placeName}, India. " +
            "It is now $now. $weatherContext " +
            "You are having a spoken conversation: remember what was said earlier and answer follow-up questions naturally. " +
            "Keep answers conversational and usually two to four sentences; go longer only if asked for detail. " +
            "Use Google Search for anything current like news, scores, prices or events. " +
            "Your reply is read aloud, so never use markdown, lists, symbols, emojis or URLs."
        val contents = JSONArray()
        for ((role, text) in history) {
            contents.put(JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text))))
        }
        contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", q))))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
            .put("contents", contents)
        if (withSearch) body.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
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
            .replace("*", "").replace("#", "").replace(Regex("\\s+"), " ").trim()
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
        // Keep the conversation going: listen for a follow-up without needing "Hey Flash".
        if (active && !endConversation && offerFollowUp && hasMic()) {
            offerFollowUp = false
            followUp = true
            state = AState.LISTENING
            heard = ""
            try { tone?.startTone(ToneGenerator.TONE_PROP_ACK, 100) } catch (_: Exception) {}
            main.postDelayed({ if (state == AState.LISTENING) listenForQuestion() }, 300)
            return
        }
        quietEnd()
    }

    /** Conversation over: go back to waiting for "Hey Flash". */
    private fun quietEnd() {
        followUp = false
        offerFollowUp = false
        endConversation = false
        state = AState.IDLE
        try { onVoiceEnd() } catch (_: Exception) {}
        if (active && prefs.wakeWordEnabled && model != null) startWake()
        main.removeCallbacks(clearRunnable)
        main.postDelayed(clearRunnable, 15000)
    }
}
