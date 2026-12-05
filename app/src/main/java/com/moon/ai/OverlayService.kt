package com.moon.ai

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.*
import android.speech.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.*
import android.widget.Toast
import java.util.Locale
import kotlin.math.abs

class OverlayService : Service(), RecognitionListener, TextToSpeech.OnInitListener {

    private enum class Mode { WAKE, COMMAND, BUSY }

    private lateinit var wm: WindowManager
    private lateinit var orb: OrbView
    private lateinit var lp: WindowManager.LayoutParams
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var mode = Mode.WAKE
    private val h = Handler(Looper.getMainLooper())
    private lateinit var router: CommandRouter
    private lateinit var brain: AiBrain
    private var afterSpeak: () -> Unit = {}
    private var destroyed = false
    private var cmdLang = "ta-IN"
    private var cmdRetries = 0

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val ch = "moon_ai"
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(NotificationChannel(ch, "MOON AI", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, ch)
            .setContentTitle("MOON AI இயங்குகிறது")
            .setContentText("\"Hey Moon\" என்று சொல்லுங்கள்")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        if (Build.VERSION.SDK_INT >= 30) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(1, n)

        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        brain = AiBrain(this)
        router = CommandRouter(this) { vis -> h.post { setOrbVisible(vis) } }
        addOrb()
        tts = TextToSpeech(this, this)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun addOrb() {
        orb = OrbView(this)
        val size = dp(72)
        lp = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(16); y = dp(200) }

        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        orb.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - sx) > 12 || abs(e.rawY - sy) > 12) moved = true
                    if (moved) { lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt(); wm.updateViewLayout(orb, lp) }
                }
                MotionEvent.ACTION_UP -> if (!moved) activate()
            }
            true
        }
        wm.addView(orb, lp)
    }

    private fun setOrbVisible(v: Boolean) {
        orb.visibility = if (v) View.VISIBLE else View.GONE
    }

    override fun onInit(status: Int) {
        val t = tts ?: return
        if (status == TextToSpeech.SUCCESS) {
            val r = t.setLanguage(Locale("ta", "IN"))
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                Toast.makeText(this, "Tamil voice இல்லை, English voice பயன்படுத்துகிறேன்", Toast.LENGTH_LONG).show()
                t.setLanguage(Locale("en", "IN"))
            }
            t.setPitch(1.15f)
            t.setSpeechRate(1.0f)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { h.post { orb.state = 3 } }
                override fun onDone(id: String?) { h.post { orb.state = 0; h.postDelayed({ afterSpeak() }, 600) } }
                @Deprecated("deprecated") override fun onError(id: String?) { h.post { orb.state = 0; h.postDelayed({ afterSpeak() }, 600) } }
            })
            ttsReady = true
        } else {
            Toast.makeText(this, "Text-to-speech தொடங்கவில்லை", Toast.LENGTH_LONG).show()
        }
        listen(Mode.WAKE)
    }

    private fun speak(text: String, next: () -> Unit) {
        afterSpeak = next
        if (!ttsReady) { next(); return }
        recognizer?.cancel()
        val res = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "moon")
        if (res != TextToSpeech.SUCCESS) {
            Toast.makeText(this, "குரல் வெளியீடு தோல்வி", Toast.LENGTH_LONG).show()
            next()
        }
    }

        private fun ensureRecognizer() {
        if (recognizer == null) {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                Toast.makeText(this, "Speech recognition இந்த போனில் இல்லை", Toast.LENGTH_LONG).show()
                return
            }
            val google = android.content.ComponentName(
                "com.google.android.googlequicksearchbox",
                "com.google.android.voicesearch.serviceapi.GoogleRecognitionService"
            )
            recognizer = try {
                SpeechRecognizer.createSpeechRecognizer(this, google)
            } catch (e: Exception) {
                SpeechRecognizer.createSpeechRecognizer(this)
            }
            recognizer?.setRecognitionListener(this)
        }
     }
        
    private fun listen(m: Mode) {
        if (destroyed) return
        mode = m
        ensureRecognizer()
        val r = recognizer ?: return
        orb.state = if (m == Mode.COMMAND) 1 else 0
        if (m == Mode.COMMAND) Toast.makeText(this, "இப்போ சொல்லு... ($cmdLang)", Toast.LENGTH_SHORT).show()
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (m == Mode.COMMAND) cmdLang else "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        try { r.cancel(); r.startListening(i) } catch (e: Exception) { restartLater(800, m) }
    }

    private fun restartLater(ms: Long, m: Mode = Mode.WAKE) {
        h.postDelayed({ if (mode != Mode.BUSY) listen(m) }, ms)
    }

    private fun containsWake(list: List<String>?): Boolean = list?.any { s ->
        val l = s.lowercase(Locale.ROOT)
        l.contains("moon") || l.contains("mun") || l.contains("mood") || l.contains("moo ") ||
        l.contains("மூன்") || l.contains("மூண்") || l.contains("மூன") ||
        ((l.contains("hey") || l.contains("hay") || l.contains("ஹே") || l.contains("ஏய்")) &&
            (l.contains("mo") || l.contains("mu") || l.contains("மூ")))
    } == true

    private fun activate() {
        setOrbVisible(true)
        mode = Mode.BUSY
        cmdRetries = 0
        recognizer?.cancel()
        speak("சொல்லு, கேட்டுட்டு இருக்கேன்.") { listen(Mode.COMMAND) }
    }

    override fun onPartialResults(b: Bundle?) {
        val list = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        if (mode == Mode.WAKE && containsWake(list)) activate()
        else if (mode == Mode.COMMAND && !list.isNullOrEmpty())
            Toast.makeText(this, "கேட்கிறேன்: " + list[0], Toast.LENGTH_SHORT).show()
    }

    override fun onResults(b: Bundle?) {
        val list = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        when (mode) {
            Mode.WAKE -> if (containsWake(list)) activate() else restartLater(150)
            Mode.COMMAND -> {
                val text = list?.firstOrNull()?.trim().orEmpty()
                Toast.makeText(this, "கேட்டது: $text", Toast.LENGTH_LONG).show()
                if (text.isEmpty()) onCommandFailed() else handleCommand(text)
            }
            Mode.BUSY -> {}
        }
    }

    private fun onCommandFailed() {
        cmdRetries++
        if (cmdRetries >= 3) {
            Toast.makeText(this, "புரியல. திரும்ப Hey Moon சொல்லு.", Toast.LENGTH_LONG).show()
            cmdRetries = 0
            restartLater(300, Mode.WAKE)
        } else {
            restartLater(500, Mode.COMMAND)
        }
    }

    override fun onError(error: Int) {
        if (mode == Mode.BUSY) return
        if (mode == Mode.COMMAND) {
            Toast.makeText(this, "Mic பிழை: $error", Toast.LENGTH_LONG).show()
            if (error == 12 || error == 13) {
                cmdLang = "en-IN"
                Toast.makeText(this, "Tamil recognition இல்லை, English-க்கு மாறுகிறேன்", Toast.LENGTH_LONG).show()
            }
            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) {
                recognizer?.destroy(); recognizer = null
            }
            onCommandFailed()
            return
        }
        if (error != 6 && error != 7) Toast.makeText(this, "Speech error: $error", Toast.LENGTH_SHORT).show()
        when (error) {
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> {
                recognizer?.destroy(); recognizer = null; restartLater(600)
            }
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { stopSelf() }
            else -> restartLater(if (error == SpeechRecognizer.ERROR_NETWORK) 2500 else 250)
        }
    }

    private fun handleCommand(text: String) {
        mode = Mode.BUSY
        orb.state = 2
        Thread {
            val reply = try { router.handle(text) ?: brain.ask(text) } catch (e: Exception) { "ஏதோ பிழை ஆயிடுச்சு." }
            h.post { speak(reply) { listen(Mode.WAKE) } }
        }.start()
    }

        override fun onReadyForSpeech(p: Bundle?) {
        if (mode == Mode.COMMAND) Toast.makeText(this, "🎤 mic தயார், பேசு", Toast.LENGTH_SHORT).show()
    }
    override fun onBeginningOfSpeech() {
        if (mode == Mode.COMMAND) Toast.makeText(this, "🗣 குரல் கேட்டது", Toast.LENGTH_SHORT).show()
    }
    override fun onRmsChanged(v: Float) {}
    override fun onBufferReceived(b: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onEvent(t: Int, b: Bundle?) {}

    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    override fun onDestroy() {
        destroyed = true
        h.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        tts?.shutdown()
        try { wm.removeView(orb) } catch (_: Exception) {}
        super.onDestroy()
    }
}
