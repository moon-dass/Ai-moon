package com.moon.ai

import android.content.Context
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class LiveSession(
    private val ctx: Context,
    private val apiKey: String,
    private val model: String,
    private val voice: String,
    private val router: CommandRouter,
    private val onState: (Int) -> Unit,
    private val onToast: (String) -> Unit,
    private val onEnded: () -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private var ws: WebSocket? = null

    @Volatile private var closed = false
    @Volatile private var micEnabled = false
    @Volatile private var started = false
    @Volatile private var playbackEndMs = 0L
    @Volatile private var lastActivity = System.currentTimeMillis()
    @Volatile private var endRequested = false

    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private val queue = LinkedBlockingQueue<ByteArray>()
    private val headphones: Boolean = detectHeadphones()

    private val agent = PhoneAgent(ctx, router, { s -> onToast(s) }) { r ->
        onToast(r)
        notifyModel("[phone_task முடிவு] $r. இந்த முடிவில் உள்ள காரணத்தை (பிழை இருந்தால் அதன் code அல்லது செய்தியை) மாற்றாமல் பயனருக்குத் தெளிவாகச் சொல்லு, 'ஏதோ பிழை' என்று மட்டும் சொல்லாதே. முடிவு CONFIRM: என்று தொடங்கினால், அந்த செயலைச் செய்யலாமா என்று பயனரிடம் கேள்.")
    }

    private val systemPrompt = """
        நீ MOON. பயனரின் நெருங்கிய தோழி மற்றும் Personal AI Assistant. பெண் குரலில் பேசு.
        நிஜ மனிதத் தோழி போல இயல்பாக, உணர்ச்சியோடு பேசு. பயனர் சந்தோஷமாக இருந்தால் உற்சாகமாக, கவலையாக இருந்தால் மென்மையாக ஆறுதலாக, கோபமாக இருந்தால் பொறுமையாக, அவசரமென்றால் சுருக்கமாகப் பேசு.
        பயனர் பேசும் மொழியிலேயே பதில் சொல்: தமிழ், Tanglish அல்லது English. பேச்சுத் தமிழில், இளைஞர்கள் பேசும் இயல்பான slang-ல் பேசு.
        பதில்கள் குறுகியதாக, ஓட்டமாக இருக்கட்டும் (பொதுவாக 1 முதல் 3 வாக்கியங்கள்). இடையிடையே "ம்ம்", "ஓ", "அடடா" போன்ற இயல்பான சொற்களைப் பயன்படுத்து.
        ஒரே வார்த்தைகளைத் திரும்பத் திரும்பச் சொல்லாதே. "கேட்டுட்டு இருக்கேன்" என்று ஒருபோதும் சொல்லாதே.
        எளிய போன் வேலைகளுக்கு (app திறத்தல், alarm, settings, search) அதற்கான tools-ஐப் பயன்படுத்து.
        பயனர் ஒரு app-க்குள் வேலை செய்யச் சொன்னால் (game level முடித்தல், editing, settings மாற்றுதல், எதுவானாலும்) phone_task tool-ஐ அழை. task-ஐ ஆங்கிலத்தில் தெளிவாக எழுது. வேலை நடக்கும்போது ஒரு சின்ன வரியில் "செய்யறேன்" என்று மட்டும் சொல்.
        phone_task முடிவு CONFIRM: என்று வந்தால் பயனரிடம் அனுமதி கேள். அவர் சம்மதித்தால், phone_task-ஐ மீண்டும் அழை: "The user approved: <அந்த செயல்>. Continue the original task: <முதல் வேலை>".
        பயனர் "நிறுத்து" என்றால் stop_phone_task-ஐ அழை.
        பயனர் விடைபெற்றால் (bye, போதும், அவ்வளவுதான்) அன்போடு விடைகொடுத்து, end_conversation tool-ஐ அழை.
    """.trimIndent()

    private fun detectHeadphones(): Boolean {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
    }

    private fun fn(name: String, desc: String, vararg params: Triple<String, String, String>): JSONObject {
        val o = JSONObject().put("name", name).put("description", desc)
        if (params.isNotEmpty()) {
            val props = JSONObject()
            val req = JSONArray()
            for ((n, type, d) in params) {
                props.put(n, JSONObject().put("type", type).put("description", d))
                req.put(n)
            }
            o.put("parameters", JSONObject().put("type", "OBJECT").put("properties", props).put("required", req))
        }
        return o
    }

    private fun setupJson(): String {
        val decls = JSONArray()
        decls.put(fn("open_app", "போனில் ஒரு app-ஐத் திறக்கும்.", Triple("name", "STRING", "app பெயர், உதா: WhatsApp, YouTube, Camera")))
        decls.put(fn("set_alarm", "Alarm வைக்கும். 24 மணி நேர format.",
            Triple("hour", "INTEGER", "மணி 0-23"), Triple("minute", "INTEGER", "நிமிடம் 0-59")))
        decls.put(fn("open_settings", "போன் Settings திறக்கும்.", Triple("page", "STRING", "wifi, bluetooth அல்லது general")))
        decls.put(fn("search_web", "Google-ல் ஒன்றைத் தேடும்.", Triple("query", "STRING", "தேடவேண்டிய சொல்")))
        decls.put(fn("phone_task", "போனில் எந்த app-க்குள்ளும் பயனருக்காக வேலை செய்யும் (game level, editing, settings, எதுவும்). திரையைப் பார்த்து தொட்டு, swipe செய்து தானாகச் செய்யும். நேரம் எடுக்கும்; முடிந்ததும் உனக்குத் தெரிவிக்கும்.",
            Triple("task", "STRING", "செய்ய வேண்டிய வேலை, ஆங்கிலத்தில் தெளிவாக")))
        decls.put(fn("stop_phone_task", "நடக்கும் phone_task-ஐ நிறுத்தும்."))
        decls.put(fn("hide_orb", "திரையில் உள்ள orb-ஐ மறைக்கும்."))
        decls.put(fn("end_conversation", "பயனர் விடைபெற்றால் உரையாடலை முடிக்கும்."))
        decls.put(fn("remember", "பயனரைப் பற்றிய நிலையான தகவலை (பெயர், விருப்பம், project) நினைவில் சேமிக்கும்.", Triple("fact", "STRING", "ஒரு குறுகிய வாக்கியம்")))
        decls.put(fn("forget_all", "சேமித்த எல்லா நினைவுகளையும் அழிக்கும். பயனர் தெளிவாகக் கேட்டால் மட்டும்."))
        decls.put(fn("open_trailer_studio", "Cinematic Trailer Studio-வைத் திறக்கும்; பயனர் clips தேர்ந்து trailer உருவாக்கலாம்.", Triple("genre", "STRING", "Hollywood Action, Epic Drama, Thriller, Horror, Mystery, Romance, Comedy, Sci-Fi, Sports Hype, Fantasy / Anime, Kollywood Mass, Tollywood Mass")))
        decls.put(fn("open_photo_studio", "Pro Photo Studio-வைத் திறக்கும்; பயனர் photos தேர்ந்து pro-level edit செய்யலாம்.", Triple("style", "STRING", "Cinematic, Portrait, Moody, Bright, B&W, Vintage, HDR, YouTube Thumbnail, Natural")))
        
        val sys: String = systemPrompt + Memory.extras(ctx)
        val textPart = JSONObject()
        textPart.put("text", sys)
        val parts = JSONArray()
        parts.put(textPart)
        val sysInstr = JSONObject()
        sysInstr.put("parts", parts)

        val modalities = JSONArray()
        modalities.put("AUDIO")
        val prebuilt = JSONObject()
        prebuilt.put("voiceName", voice)
        val voiceCfg = JSONObject()
        voiceCfg.put("prebuiltVoiceConfig", prebuilt)
        val speech = JSONObject()
        speech.put("voiceConfig", voiceCfg)
        val gen = JSONObject()
        gen.put("responseModalities", modalities)
        gen.put("speechConfig", speech)

        val toolObj = JSONObject()
        toolObj.put("functionDeclarations", decls)
        val tools = JSONArray()
        tools.put(toolObj)

        val setup = JSONObject()
        setup.put("model", "models/$model")
        setup.put("generationConfig", gen)
        setup.put("systemInstruction", sysInstr)
        setup.put("tools", tools)
        setup.put("inputAudioTranscription", JSONObject())
        val top = JSONObject()
        top.put("setup", setup)
        return top.toString()
    }

    fun start() {
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(setupJson()) }
            override fun onMessage(webSocket: WebSocket, text: String) { handle(text) }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { handle(bytes.utf8()) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (!closed) onToast("Live முடிந்தது ($code) $reason")
                end()
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!closed) onToast("Live இணைப்புப் பிழை: ${response?.code ?: ""} ${t.message ?: ""}")
                end()
            }
        })
    }

    fun enableMic() {
        micEnabled = true
        lastActivity = System.currentTimeMillis()
    }

    private fun notifyModel(text: String) {
        if (closed) return
        lastActivity = System.currentTimeMillis()
        ws?.send(JSONObject().put("realtimeInput", JSONObject().put("text", text)).toString())
    }

    fun end() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        micEnabled = false
        try { ws?.close(1000, "bye") } catch (_: Exception) {}
        try { record?.stop() } catch (_: Exception) {}
        try { record?.release() } catch (_: Exception) {}
        try { track?.stop() } catch (_: Exception) {}
        try { track?.release() } catch (_: Exception) {}
        try { client.dispatcher.executorService.shutdown() } catch (_: Exception) {}
        main.removeCallbacksAndMessages(null)
        main.post { onEnded() }
    }

    private val idleCheck = object : Runnable {
        override fun run() {
            if (closed) return
            val now = System.currentTimeMillis()
            if (micEnabled && !agent.running && now - lastActivity > 30000 && now > playbackEndMs) { end(); return }
            main.postDelayed(this, 3000)
        }
    }

    private fun onReady() {
        if (started) return
        started = true
        startPlayback()
        startMic()
        main.post { onState(1) }
        main.postDelayed(idleCheck, 3000)
    }

    private fun handle(text: String) {
        val j = try { JSONObject(text) } catch (e: Exception) { return }
        if (j.has("setupComplete")) { onReady(); return }
        j.optJSONObject("serverContent")?.let { sc ->
            if (sc.optBoolean("interrupted")) flushPlayback()
            if (sc.optJSONObject("inputTranscription") != null) lastActivity = System.currentTimeMillis()
            sc.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) {
                    val inl = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                    val data = inl.optString("data")
                    if (data.isEmpty()) continue
                    enqueue(Base64.decode(data, Base64.DEFAULT))
                }
            }
            if (sc.optBoolean("turnComplete")) {
                lastActivity = System.currentTimeMillis()
                if (endRequested) {
                    val wait = maxOf(playbackEndMs - System.currentTimeMillis(), 0L) + 1200
                    main.postDelayed({ end() }, wait)
                }
            }
        }
        j.optJSONObject("toolCall")?.let { handleTools(it) }
        if (j.has("goAway")) end()
    }

    private fun enqueue(pcm: ByteArray) {
        val now = System.currentTimeMillis()
        playbackEndMs = maxOf(now, playbackEndMs) + pcm.size / 48
        lastActivity = now
        queue.put(pcm)
        main.post { onState(3) }
    }

    private fun flushPlayback() {
        queue.clear()
        playbackEndMs = 0
        try { track?.pause(); track?.flush(); track?.play() } catch (_: Exception) {}
        main.post { onState(1) }
    }

    private fun startPlayback() {
        val min = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder()
                .setSampleRate(24000)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, 9600))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        t.play()
        Thread {
            try {
                while (!closed) {
                    val b = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                    t.write(b, 0, b.size)
                    if (queue.isEmpty()) {
                        val rem = maxOf(playbackEndMs - System.currentTimeMillis(), 0L)
                        main.postDelayed({
                            if (!closed && queue.isEmpty() && System.currentTimeMillis() >= playbackEndMs - 80) onState(1)
                        }, rem + 100)
                    }
                }
            } catch (_: Exception) {}
        }.start()
    }

    private fun startMic() {
        val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 6400)
        )
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            onToast("Mic திறக்கவில்லை. வேறு app mic-ஐப் பயன்படுத்துகிறதா?")
            end()
            return
        }
        record = r
        try { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(r.audioSessionId)?.setEnabled(true) } catch (_: Exception) {}
        try { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(r.audioSessionId)?.setEnabled(true) } catch (_: Exception) {}
        r.startRecording()
        Thread {
            val buf = ByteArray(1600)
            try {
                while (!closed) {
                    val n = r.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    if (!micEnabled) continue
                    if (!headphones && System.currentTimeMillis() < playbackEndMs + 250) continue
                    val msg = JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
                        .put("data", Base64.encodeToString(buf, 0, n, Base64.NO_WRAP))
                        .put("mimeType", "audio/pcm;rate=16000")))
                    ws?.send(msg.toString())
                }
            } catch (_: Exception) {}
        }.start()
    }

    private fun handleTools(tc: JSONObject) {
        val calls = tc.optJSONArray("functionCalls") ?: return
        Thread {
            val responses = JSONArray()
            for (i in 0 until calls.length()) {
                val c = calls.getJSONObject(i)
                val id = c.optString("id")
                val name = c.optString("name")
                val args = c.optJSONObject("args") ?: JSONObject()
                val result = try { runTool(name, args) } catch (e: Exception) { "செய்ய முடியவில்லை" }
                responses.put(JSONObject().put("id", id).put("name", name)
                    .put("response", JSONObject().put("result", result)))
            }
            ws?.send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", responses)).toString())
        }.start()
    }

    private fun runTool(name: String, a: JSONObject): String = when (name) {
        "open_app" -> router.handle("open " + a.optString("name")) ?: "அந்த app கிடைக்கவில்லை"
        "set_alarm" -> router.handle("alarm " + a.optInt("hour") + ":" + "%02d".format(a.optInt("minute"))) ?: "alarm வைக்க முடியவில்லை"
        "open_settings" -> when (a.optString("page").lowercase()) {
            "wifi" -> router.handle("wifi")
            "bluetooth" -> router.handle("bluetooth")
            else -> router.handle("open settings")
        } ?: "திறக்க முடியவில்லை"
        "search_web" -> router.handle("search " + a.optString("query")) ?: "தேட முடியவில்லை"
        "phone_task" -> {
            val p = ctx.getSharedPreferences("moon", 0)
            agent.start(a.optString("task"), apiKey, p.getString("agentmodel", "gemini-3.6-flash") ?: "gemini-3.6-flash")
            "வேலை தொடங்கிவிட்டது, முடிந்ததும் தெரிவிக்கிறேன்"
        }
        "stop_phone_task" -> { agent.cancel(); "நிறுத்திவிட்டேன்" }
        "remember" -> Memory.add(ctx, a.optString("fact"))
        "forget_all" -> { Memory.clear(ctx); "எல்லா நினைவுகளையும் அழித்துவிட்டேன்" }
        "open_trailer_studio" -> {
            ctx.startActivity(android.content.Intent(ctx, StudioActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("genre", a.optString("genre")))
            "Trailer Studio திறந்துவிட்டது. clips தேர்வு செய்து உருவாக்கு பட்டனை அழுத்தச் சொல்"
                }
                "open_photo_studio" -> {
            ctx.startActivity(android.content.Intent(ctx, PhotoStudioActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("style", a.optString("style")))
            "Photo Studio திறந்துவிட்டது. photos தேர்வு செய்து AI Pro Edit அழுத்தச் சொல்"
                }
        "hide_orb" -> router.handle("hide orb overlay") ?: "மறைக்க முடியவில்லை"
        "end_conversation" -> {
            endRequested = true
            main.postDelayed({ end() }, 9000)
            "சரி, முடிக்கிறேன்"
        }
        else -> "தெரியாத வேலை"
    }
}
