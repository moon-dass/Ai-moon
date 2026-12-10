package com.moon.ai

import android.app.*
import android.content.ComponentName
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

    private enum class Mode { WAKE, BUSY }

    private lateinit var wm: WindowManager
    private lateinit var orb: OrbView
    private lateinit var lp: WindowManager.LayoutParams
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var mode = Mode.WAKE
    private val h = Handler(Looper.getMainLooper())
    private lateinit var router: CommandRouter
    private var afterSpeak: () -> Unit = {}
    private var destroyed = false
    private var live: LiveSession? = null
    private var sessionId = 0
    private var lastAck = -1

    private val acks = listOf(
        "சொல்லு சொல்லு", "ம்ம், இதோ", "ஆமா, சொல்லுங்க", "ஹாய், சொல்லு",
        "இங்கதான் இருக்கேன்", "சொல்லு, என்ன விஷயம்?", "ம்ம்... சொல்லு", "ரெடி, சொல்லு", "ஹே, சொல்லு"
    )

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

    // ---------- TTS (ack வார்த்தைகளுக்கு மட்டும்) ----------
    override fun onInit(status: Int) {
        val t = tts ?: return
        if (status == TextToSpeech.SUCCESS) {
            val r = t.setLanguage(Locale("ta", "IN"))
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) t.setLanguage(Locale("en", "IN"))
            t.setPitch(1.15f)
            t.setSpeechRate(1.05f)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { h.post { orb.state = 3 } }
                override fun onDone(id: String?) { h.post { orb.state = 0; h.postDelayed({ afterSpeak() }, 250) } }
                @Deprecated("deprecated") override fun onError(id: String?) { h.post { orb.state = 0; afterSpeak() } }
            })
            ttsReady = true
        }
        listenWake()
    }

    private fun speak(text: String, next: () -> Unit) {
        afterSpeak = next
        if (!ttsReady) { next(); return }
        recognizer?.cancel()
        val res = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "moon")
        if (res != TextToSpeech.SUCCESS) next()
    }

    private fun nextAck(): String {
        var i: Int
        do { i = acks.indices.random() } while (i == lastAck && acks.size > 1)
        lastAck = i
        return acks[i]
    }

    // ---------- Wake word ----------
    private fun ensureRecognizer() {
        if (recognizer == null) {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) return
            val google = ComponentName(
                "com.google.android.googlequicksearchbox",
                "com.google.android.voicesearch.serviceapi.GoogleRecognitionService"
            )
            recognizer = try { SpeechRecognizer.createSpeechRecognizer(this, google) }
            catch (e: Exception) { SpeechRecognizer.createSpeechRecognizer(this) }
            recognizer?.setRecognitionListener(this)
        }
    }

    private fun listenWake() {
        if (destroyed || live != null) return
        mode = Mode.WAKE
        ensureRecognizer()
        val r = recognizer ?: return
        orb.state = 0
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        try { r.cancel(); r.startListening(i) } catch (e: Exception) { restartLater(800) }
    }

    private fun restartLater(ms: Long) {
        h.postDelayed({ if (mode == Mode.WAKE && live == null) listenWake() }, ms)
    }

    private fun containsWake(list: List<String>?): Boolean = list?.any { s ->
        val l = s.lowercase(Locale.ROOT)
        l.contains("moon") || l.contains("mun") || l.contains("mood") || l.contains("moo ") ||
        l.contains("மூன்") || l.contains("மூண்") || l.contains("மூன") ||
        ((l.contains("hey") || l.contains("hay") || l.contains("ஹே") || l.contains("ஏய்")) &&
            (l.contains("mo") || l.contains("mu") || l.contains("மூ")))
    } == true

    override fun onPartialResults(b: Bundle?) {
        if (mode == Mode.WAKE && containsWake(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION))) activate()
    }

    override fun onResults(b: Bundle?) {
        if (mode != Mode.WAKE) return
        if (containsWake(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION))) activate() else restartLater(150)
    }

    override fun onError(error: Int) {
        if (mode != Mode.WAKE) return
        when (error) {
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> {
                recognizer?.destroy(); recognizer = null; restartLater(600)
            }
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> stopSelf()
            else -> restartLater(if (error == SpeechRecognizer.ERROR_NETWORK) 2500 else 250)
        }
    }

    // ---------- Live உரையாடல் ----------
    private fun activate() {
        if (live != null) { live?.end(); return }
        setOrbVisible(true)
        mode = Mode.BUSY
        h.post { recognizer?.destroy(); recognizer = null }

        val p = getSharedPreferences("moon", 0)
                val key = (p.getString("apikey", "") ?: "").ifBlank { BuildConfig.DEFAULT_KEY }
        if (key.isBlank()) {
            speak("முதலில் app-ல் API key சேர்க்கணும்.") { mode = Mode.WAKE; listenWake() }
            return
        }
        val myId = ++sessionId
        val s = LiveSession(
            this, key,
            p.getString("livemodel", "gemini-3.8-live") ?: "gemini-3.8-live",
            p.getString("voice", "Aoede") ?: "Aoede",
            router,
            onState = { st -> h.post { orb.state = st } },
            onToast = { m -> h.post { Toast.makeText(this, m, Toast.LENGTH_LONG).show() } },
            onEnded = {
                h.post {
                    if (sessionId == myId) {
                        live = null
                        orb.state = 0
                        mode = Mode.WAKE
                        h.postDelayed({ listenWake() }, 900)
                    }
                }
            }
        )
        live = s
        s.start()
        speak(nextAck()) { s.enableMic(); orb.state = 1 }
    }

    override fun onReadyForSpeech(p: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(v: Float) {}
    override fun onBufferReceived(b: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onEvent(t: Int, b: Bundle?) {}

    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    override fun onDestroy() {
        destroyed = true
        h.removeCallbacksAndMessages(null)
        live?.end()
        recognizer?.destroy()
        tts?.shutdown()
        try { wm.removeView(orb) } catch (_: Exception) {}
        super.onDestroy()
    }
}
