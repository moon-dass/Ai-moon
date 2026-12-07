package com.moon.ai

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PhoneAgent(
    private val ctx: Context,
    private val router: CommandRouter,
    private val onStatus: (String) -> Unit,
    private val onDone: (String) -> Unit
) {
    @Volatile private var cancelled = false
    @Volatile var running = false

    private var chain: List<String> = listOf("gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-3.8-flash", "gemini-3.5-flash")
    private var mi = 0
    private var thinking = true

    fun cancel() { cancelled = true }

    fun start(task: String, key: String, model: String) {
        if (running) { onDone("ஏற்கனவே ஒரு வேலை நடந்துகொண்டிருக்கிறது."); return }
        val svc = MoonAccessibilityService.instance
        if (svc == null) {
            onDone("Accessibility அனுமதி ஆன் ஆகவில்லை. Settings, Accessibility, Installed apps, MOON AI-ஐ ஆன் பண்ணு.")
            return
        }
        if (key.isBlank()) { onDone("API key இல்லை."); return }
        chain = listOf("gemini-3.5-flash-lite", model, "gemini-3.8-flash", "gemini-3.5-flash").distinct()
        mi = 0
        thinking = true
        running = true
        cancelled = false
        Thread {
            val r = try { loop(svc, task, key) } catch (e: Exception) { "பிழை: ${e.javaClass.simpleName} ${e.message ?: ""}" }
            running = false
            onDone(r)
        }.start()
    }

    private fun loop(svc: MoonAccessibilityService, task: String, key: String): String {
        val history = ArrayList<String>()
        val sigs = ArrayList<String>()
        var n = 0
        for (step in 1..30) {
            if (cancelled) return "வேலை நிறுத்தப்பட்டது."
            val bmp = shot(svc)
                ?: return "Screenshot பிழை (code ${svc.lastShotError}). இந்த app திரையைப் படம் எடுக்க அனுமதிக்கவில்லை."
            val w = bmp.width
            val h = bmp.height
            val a = ask(key, task, history.takeLast(10), encode(bmp))
            val acts = a.optJSONArray("actions") ?: JSONArray().put(a)
            val count = minOf(acts.length(), 4)
            for (k in 0 until count) {
                if (cancelled) return "வேலை நிறுத்தப்பட்டது."
                val o = acts.getJSONObject(k)
                n++
                onStatus("படி $n: ${o.optString("action")}")
                val (note, terminal) = run(svc, o, w, h)
                if (terminal != null) return terminal
                history.add("$n: $note ${o.optString("thought")}")
                sigs.add("${o.optString("action")} ${o.optInt("x")} ${o.optInt("y")} ${o.optString("text")}")
                if (k < count - 1) Thread.sleep(350)
            }
            if (sigs.size >= 4 && sigs.takeLast(4).toSet().size == 1) return "ஒரே இடத்தில் சிக்கிவிட்டேன். வேலையை முடிக்க முடியவில்லை."
            Thread.sleep(450)
        }
        return "நிறைய படிகள் ஆகியும் முடிக்க முடியவில்லை."
    }

    private fun run(svc: MoonAccessibilityService, o: JSONObject, w: Int, h: Int): Pair<String, String?> {
        val act = o.optString("action")
        val x = o.optInt("x"); val y = o.optInt("y")
        val x2 = o.optInt("x2"); val y2 = o.optInt("y2")
        val text = o.optString("text")
        fun px(v: Int) = v.coerceIn(0, 1000) / 1000f * w
        fun py(v: Int) = v.coerceIn(0, 1000) / 1000f * h
        var note = "$act ($x,$y)"
        when (act) {
            "tap" -> svc.tap(px(x), py(y))
            "long_press" -> svc.longPress(px(x), py(y))
            "swipe" -> svc.swipe(px(x), py(y), px(x2), py(y2), 350)
            "type" -> if (!svc.typeText(text)) note = "type failed (field not focused)"
            "back" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "open_app" -> { note = "open_app " + (router.handle("open " + o.optString("app")) ?: "app not found"); Thread.sleep(900) }
            "wait" -> Thread.sleep(1000)
            "done" -> return Pair(note, text.ifBlank { "வேலை முடிந்தது." })
            "fail" -> return Pair(note, "முடியவில்லை: $text")
            "confirm" -> return Pair(note, "CONFIRM: $text")
            else -> note = "unknown action"
        }
        return Pair(note, null)
    }

    private fun shot(svc: MoonAccessibilityService): Bitmap? {
        for (i in 1..3) {
            val latch = CountDownLatch(1)
            var res: Bitmap? = null
            svc.screenshot { res = it; latch.countDown() }
            latch.await(6, TimeUnit.SECONDS)
            if (res != null) return res
            if (svc.lastShotError == 3) Thread.sleep(450) else break
        }
        return null
    }

    private fun encode(bmp: Bitmap): String {
        val sw = 480
        val sh = bmp.height * sw / bmp.width
        val small = Bitmap.createScaledBitmap(bmp, sw, sh, true)
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 55, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun fail(t: String) = JSONObject().put("action", "fail").put("text", t)

    /** பதில் உடைந்திருந்தாலும் முழுமையான செயல்களை மீட்டெடுக்கும். */
    private fun parse(resp: String): JSONObject? {
        val text = try {
            val cand = JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
            val parts = cand.getJSONObject("content").getJSONArray("parts")
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (!p.optBoolean("thought")) sb.append(p.optString("text"))
            }
            sb.toString()
        } catch (e: Exception) { return null }

        try {
            val s = text.indexOf('{')
            val e = text.lastIndexOf('}')
            if (s >= 0 && e > s) return JSONObject(text.substring(s, e + 1))
        } catch (_: Exception) {}

        val arr = JSONArray()
        Regex("\\{[^{}]*\\}").findAll(text).forEach { m ->
            try {
                val o = JSONObject(m.value)
                if (o.has("action")) arr.put(o)
            } catch (_: Exception) {}
        }
        return if (arr.length() > 0) JSONObject().put("actions", arr) else null
    }

    private fun finishReason(resp: String): String = try {
        JSONObject(resp).getJSONArray("candidates").getJSONObject(0).optString("finishReason")
    } catch (e: Exception) { "?" }

    private fun buildBody(prompt: String, img: String): String {
        val gen = JSONObject()
            .put("responseMimeType", "application/json")
            .put("temperature", 0.2)
            .put("maxOutputTokens", 2048)
        if (thinking) gen.put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
        return JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray()
                .put(JSONObject().put("text", prompt))
                .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", img))))))
            .put("generationConfig", gen)
            .toString()
    }

    private fun ask(key: String, task: String, hist: List<String>, img: String): JSONObject {
        val prompt = """
You control an Android phone to complete the user's task. You are given the current screenshot.
TASK: $task
PREVIOUS STEPS: ${if (hist.isEmpty()) "none" else hist.joinToString(" | ")}
Coordinates are normalized 0-1000 (x to the right, y downward).
Reply with ONLY one JSON object:
{"actions":[{"thought":"short","action":"tap|long_press|swipe|type|back|home|open_app|wait|done|fail|confirm","x":0,"y":0,"x2":0,"y2":0,"text":"","app":""}]}
Rules:
- Be FAST. Return up to 4 actions in the list when the next steps are certain and the layout will not change between them (for example several visible buttons, or tap a field then type then tap search). If the screen will change unpredictably (loading, new page, menu opening), return only 1 action.
- Keep "thought" under 8 words.
- Use swipe for scrolling and dragging.
- For type, the text field must already be focused: tap it first in the previous action.
- To launch an app use open_app with the app name.
- When the task is finished, use done with a short summary in text.
- If impossible or stuck, use fail with the reason in text.
- Before anything irreversible or costly (payment, sending a message, deleting, publishing or uploading publicly, accepting terms), use confirm with text describing what you are about to do. Do not do it without the user's approval.
- Never enter passwords or payment details.
        """.trimIndent()

        var lastErr = "தெரியாத பிழை"
        var tries = 0
        while (tries < 8) {
            if (cancelled) return fail("நிறுத்தப்பட்டது")
            val model = chain[mi % chain.size]
            try {
                val con = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                con.requestMethod = "POST"
                con.connectTimeout = 10000
                con.readTimeout = 30000
                con.doOutput = true
                con.setRequestProperty("Content-Type", "application/json")
                con.setRequestProperty("x-goog-api-key", key)
                con.outputStream.use { it.write(buildBody(prompt, img).toByteArray()) }
                val code = con.responseCode
                val resp = (if (code in 200..299) con.inputStream else con.errorStream)?.bufferedReader()?.readText() ?: ""
                if (code in 200..299) {
                    val p = parse(resp)
                    if (p != null) return p
                    lastErr = "AI பதில் புரியவில்லை (${finishReason(resp)}): " + resp.takeLast(120)
                    tries++
                    Thread.sleep(300)
                    continue
                }
                val msg = try { JSONObject(resp).getJSONObject("error").optString("message") } catch (e: Exception) { resp }
                lastErr = "AI பிழை $code ($model): ${msg.take(120)}"
                if (code == 400 && thinking) { thinking = false; continue }
                if (code == 429 || code == 404 || code >= 500) {
                    onStatus("$model: $code, வேறு model-க்கு மாறுகிறேன்")
                    mi++
                    tries++
                    Thread.sleep(if (tries % chain.size == 0) 4000L else 300L)
                    continue
                }
                return fail(lastErr)
            } catch (e: Exception) {
                lastErr = "இணைய பிழை: ${e.javaClass.simpleName} ${e.message ?: ""}"
                tries++
                Thread.sleep(1500)
            }
        }
        return fail(lastErr)
    }
}
