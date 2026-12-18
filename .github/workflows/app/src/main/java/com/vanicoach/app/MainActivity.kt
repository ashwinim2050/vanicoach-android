package com.vanicoach.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.*
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    // TODO: Replace with your exact Render URL (no trailing slash)
    private val BACKEND_URL = "https://vanicoach.onrender.com"

    private data class CoachLang(val name: String, val micLocale: String)

    private val languages = listOf(
        CoachLang("Hindi", "hi-IN"),
        CoachLang("English", "en-IN"),
        CoachLang("French", "fr-FR"),
        CoachLang("Spanish", "es-ES")
    )
    private var langIndex = 0

    private lateinit var scrollFeed: ScrollView
    private lateinit var chatContainer: LinearLayout
    private lateinit var tvLivePreview: TextView
    private lateinit var btnLangToggle: Button
    private lateinit var switchHandsFree: Switch
    private lateinit var btnOrb: Button
    private lateinit var btnStop: Button
    private lateinit var btnReplay: Button
    private lateinit var btnNewChat: Button
    private lateinit var tvStatus: TextView
    private lateinit var etInput: EditText
    private lateinit var btnSend: Button

    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var isSpeaking = false
    private var lastTutorReply = ""
    private val sessionId = "android_" + UUID.randomUUID().toString().take(8)
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        scrollFeed = findViewById(R.id.scrollFeed)
        chatContainer = findViewById(R.id.chatContainer)
        tvLivePreview = findViewById(R.id.tvLivePreview)
        btnLangToggle = findViewById(R.id.btnLangToggle)
        switchHandsFree = findViewById(R.id.switchHandsFree)
        btnOrb = findViewById(R.id.btnOrb)
        btnStop = findViewById(R.id.btnStop)
        btnReplay = findViewById(R.id.btnReplay)
        btnNewChat = findViewById(R.id.btnNewChat)
        tvStatus = findViewById(R.id.tvStatus)
        etInput = findViewById(R.id.etInput)
        btnSend = findViewById(R.id.btnSend)

        requestMicPermissionIfNeeded()

        tts = TextToSpeech(this, this)
        setupSpeechRecognizer()
        updateLangButtonLabel()

        btnOrb.setOnClickListener {
            if (isSpeaking) {
                stopSpeaking()
                startListening()
            } else if (isListening) {
                stopListening()
            } else {
                startListening()
            }
        }

        btnStop.setOnClickListener {
            stopSpeaking()
            stopListening()
        }

        btnReplay.setOnClickListener {
            if (lastTutorReply.isNotEmpty()) speakReply(lastTutorReply)
        }

        // Tap to cycle: Hindi -> English -> French -> Spanish
        btnLangToggle.setOnClickListener {
            langIndex = (langIndex + 1) % languages.size
            updateLangButtonLabel()
            Toast.makeText(
                this,
                "Language: ${languages[langIndex].name}",
                Toast.LENGTH_SHORT
            ).show()
        }

        btnSend.setOnClickListener {
            val text = etInput.text.toString().trim()
            if (text.isNotEmpty()) {
                etInput.setText("")
                sendMessageToBackend(text)
            }
        }

        btnNewChat.setOnClickListener {
            stopSpeaking()
            stopListening()
            chatContainer.removeAllViews()
            resetBackendSession()
            val langName = languages[langIndex].name
            val welcome = "Namaste! Fresh $langName session started. Tap the orb to speak!"
            addMessageBubble(welcome, isUser = false)
            speakReply(welcome)
        }

        val welcome =
            "Namaste! I am Vani. Tap the blue orb to speak, or tap the language button to switch between Hindi, English, French, and Spanish!"
        addMessageBubble(welcome, isUser = false)
        lastTutorReply = welcome
    }

    private fun updateLangButtonLabel() {
        val selected = languages[langIndex]
        btnLangToggle.text = "🌐 ${selected.name} (${selected.micLocale})"
    }

    private fun requestMicPermissionIfNeeded() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts?.setLanguage(Locale("en", "IN"))
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.setLanguage(Locale.US)
            }
            tts?.setSpeechRate(0.95f)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    mainHandler.post { setOrbState("speaking") }
                }

                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        isSpeaking = false
                        setOrbState("idle")
                        if (switchHandsFree.isChecked) {
                            mainHandler.postDelayed({ startListening() }, 500)
                        }
                    }
                }

                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        isSpeaking = false
                        setOrbState("idle")
                    }
                }
            })
        }
    }

    private fun setupSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            tvStatus.text = "Speech recognition unavailable — use text box below"
            return
        }
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
                setOrbState("listening")
                tvLivePreview.visibility = View.VISIBLE
                tvLivePreview.text = "Listening (${languages[langIndex].micLocale})..."
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                val matches =
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (!matches.isNullOrEmpty()) {
                    tvLivePreview.text = matches[0]
                }
            }

            override fun onResults(results: Bundle?) {
                isListening = false
                tvLivePreview.visibility = View.GONE
                setOrbState("idle")
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val spoken = matches?.firstOrNull()?.trim().orEmpty()
                if (spoken.isNotEmpty()) {
                    sendMessageToBackend(spoken)
                } else {
                    tvStatus.text = "Didn't catch that — tap orb to speak again"
                }
            }

            override fun onError(error: Int) {
                isListening = false
                tvLivePreview.visibility = View.GONE
                setOrbState("idle")
                tvStatus.text = "Tap orb to speak again (code $error)"
            }

            override fun onEndOfSpeech() {
                tvStatus.text = "Processing speech..."
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
    }

    private fun startListening() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestMicPermissionIfNeeded()
            return
        }
        stopSpeaking()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languages[langIndex].micLocale)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        speechRecognizer?.startListening(intent)
    }

    private fun stopListening() {
        isListening = false
        tvLivePreview.visibility = View.GONE
        speechRecognizer?.stopListening()
        setOrbState("idle")
    }

    private fun speakReply(text: String) {
        lastTutorReply = text
        isSpeaking = true
        val params = Bundle()
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "vani_reply")
    }

    private fun stopSpeaking() {
        isSpeaking = false
        tts?.stop()
        setOrbState("idle")
    }

    private fun sendMessageToBackend(userText: String) {
        addMessageBubble(userText, isUser = true)
        setOrbState("thinking")
        val selectedLanguage = languages[langIndex].name

        executor.execute {
            try {
                val url = URL("$BACKEND_URL/chat")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 30000
                    readTimeout = 30000
                    doOutput = true
                }

                val payload = JSONObject().apply {
                    put("session_id", sessionId)
                    put("text", userText)
                    put("language", selectedLanguage)
                }

                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

                val responseText = if (conn.responseCode in 200..299) {
                    conn.inputStream.bufferedReader().readText()
                } else {
                    conn.errorStream?.bufferedReader()?.readText()
                        ?: "{\"error\":\"HTTP ${conn.responseCode}\"}"
                }

                val json = JSONObject(responseText)
                val reply = json.optString("reply", "")
                val error = json.optString("error", "")

                mainHandler.post {
                    setOrbState("idle")
                    if (reply.isNotEmpty()) {
                        addMessageBubble(reply, isUser = false)
                        speakReply(reply)
                    } else {
                        addMessageBubble("Server error: $error", isUser = false)
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    setOrbState("idle")
                    addMessageBubble("Network error: ${e.localizedMessage}", isUser = false)
                }
            }
        }
    }

    private fun resetBackendSession() {
        executor.execute {
            try {
                val conn = (URL("$BACKEND_URL/reset").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                }
                val payload = JSONObject().apply { put("session_id", sessionId) }
                conn.outputStream.use { it.write(payload.toString().toByteArray()) }
                conn.responseCode
            } catch (_: Exception) {
            }
        }
    }

    private fun setOrbState(state: String) {
        when (state) {
            "listening" -> {
                btnOrb.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#16A34A"))
                btnOrb.text = "👂"
                tvStatus.text = "Listening... Speak now"
            }
            "thinking" -> {
                btnOrb.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#0284C7"))
                btnOrb.text = "⏳"
                tvStatus.text = "Vani is thinking..."
            }
            "speaking" -> {
                btnOrb.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#7E22CE"))
                btnOrb.text = "🔊"
                tvStatus.text = "Vani is speaking..."
            }
            else -> {
                btnOrb.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#0284C7"))
                btnOrb.text = "🎙️"
                tvStatus.text = "Tap the orb to speak"
            }
        }
    }

    private fun addMessageBubble(text: String, isUser: Boolean) {
        val tv = TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 15f
            setPadding(36, 26, 36, 26)
            setBackgroundColor(Color.parseColor(if (isUser) "#0284C7" else "#1E293B"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (isUser) Gravity.END else Gravity.START
                bottomMargin = 24
            }
        }
        chatContainer.addView(tv)
        scrollFeed.post { scrollFeed.fullScroll(View.FOCUS_DOWN) }
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        tts?.shutdown()
        executor.shutdown()
        super.onDestroy()
    }
}
