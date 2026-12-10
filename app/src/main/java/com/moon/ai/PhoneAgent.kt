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

    private class Res(val ok: Boolean, val text: String)

    private var chain: List<String> = listOf("gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-3.8-flash", "gemini-3.5-flash")
    private val cool = HashMap<String, Long>()
    private var thinking = true
    private var lastThought = ""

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
        cool.clear()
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
        val recent = ArrayList<String>()
        onStatus("திட்டம் தயாரிக்கிறேன்...")
        val plan = makePlan(key, task)
        var n = 0
        var same = 0
        var repeats = 0
        var lastSig = 0L
        var haveSig = false
        for (step in 1..60) {
            if (cancelled) return "வேலை நிறுத்தப்பட்டது."
            val bmp = shot(svc)
                ?: return "Screenshot பிழை (code ${svc.lastShotError}). இந்த app திரையைப் படம் எடுக்க அனுமதிக்கவில்லை."
            val w = bmp.width
            val h = bmp.height

            val sg = sig(bmp)
            if (haveSig && java.lang.Long.bitCount(sg xor lastSig) <= 2) same++ else same = 0
            lastSig = sg
            haveSig = true
            if (same >= 6) return "இங்கே சிக்கிவிட்டேன், திரை மாறவில்லை. கடைசி யோசனை: $lastThought"
            if (same == 4) {
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                history.add("auto: pressed BACK to recover")
                Thread.sleep(800)
                continue
            }
            var hint = ""
            if (same >= 2) hint = "The screen did NOT change after your last actions ($same times). Do NOT repeat them. Choose a different visible element (use tap_text with its label), scroll, or go back."

            val elements = svc.describeScreen(w, h)
            val a = ask(key, task, plan, history.takeLast(12), elements, hint, encode(bmp))
            val acts = a.optJSONArray("actions") ?: JSONArray().put(a)
            val count = minOf(acts.length(), 4)
            for (k in 0 until count) {
                if (cancelled) return "வேலை நிறுத்தப்பட்டது."
                val o = acts.getJSONObject(k)
                n++
                lastThought = o.optString("thought")
                onStatus("படி $n: ${o.optString("action")} ${o.optString("text").take(20)}")
                val (note, terminal) = perform(svc, o, w, h)
                if (terminal != null) return terminal
                history.add("$n: $note | $lastThought")
                recent.add("${o.optString("action")} ${o.optInt("x")} ${o.optInt("y")} ${o.optString("text")}")
                if (k < count - 1) Thread.sleep(300)
            }
            if (recent.size >= 6 && recent.takeLast(6).toSet().size <= 2) {
                repeats++
                history.add("WARNING: you keep repeating the same actions. Change strategy.")
                recent.clear()
                if (repeats >= 3) return "ஒரே செயல்களைத் திரும்பத் திரும்பச் செய்கிறேன், வேறு வழி தெரியவில்லை. கடைசி யோசனை: $lastThought"
            }
            Thread.sleep(400)
        }
        return "60 படிகளில் முடிக்க முடியவில்லை."
    }

    private fun perform(svc: MoonAccessibilityService, o: JSONObject, w: Int, h: Int): Pair<String, String?> {
        val act = o.optString("action")
        val x = o.optInt("x"); val y = o.optInt("y")
        val x2 = o.optInt("x2"); val y2 = o.optInt("y2")
        val text = o.optString("text")
        fun px(v: Int) = v.coerceIn(0, 1000) / 1000f * w
        fun py(v: Int) = v.coerceIn(0, 1000) / 1000f * h
        var note = "$act ($x,$y)"
        when (act) {
            "tap" -> svc.tap(px(x), py(y))
            "tap_text" -> {
                note = "tap_text '$text'"
                if (!svc.clickText(text)) {
                    if (x != 0 || y != 0) svc.tap(px(x), py(y)) else note += " (not found)"
                }
            }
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

    private fun sig(b: Bitmap): Long {
        val s = Bitmap.createScaledBitmap(b, 8, 8, true)
        val px = IntArray(64)
        s.getPixels(px, 0, 8, 0, 0, 8, 8)
        val lum = px.map { ((it shr 16 and 0xFF) + (it shr 8 and 0xFF) + (it and 0xFF)) / 3 }
        val avg = lum.average()
        var bits = 0L
        for (i in 0 until 64) if (lum[i] > avg) bits = bits or (1L shl i)
        return bits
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

    private fun textOf(resp: String): String = try {
        val cand = JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
        val parts = cand.getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            if (!p.optBoolean("thought")) sb.append(p.optString("text"))
        }
        sb.toString()
    } catch (e: Exception) { "" }

    private fun parse(resp: String): JSONObject? {
        val text = textOf(resp)
        if (text.isEmpty()) return null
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

    private fun body(prompt: String, img: String?, json: Boolean): String {
        val temp: Double = if (json) 0.2 else 0.8
        val maxTok: Int = if (json) 2048 else 1200
        val gen = JSONObject()
            .put("temperature", temp)
            .put("maxOutputTokens", maxTok)
        if (json) gen.put("responseMimeType", "application/json")
        if (thinking) gen.put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (img != null) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", img)))
        return JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", gen)
            .toString()
    }

    private fun pickModel(): String? {
        val now = System.currentTimeMillis()
        return chain.firstOrNull { (cool[it] ?: 0L) <= now }
    }

    /** model சுழற்சி, limit காத்திருப்பு எல்லாம் இங்கே. */
    private fun call(key: String, prompt: String, img: String?, json: Boolean): Res {
        var waited = 0L
        var tries = 0
        var last = "தெரியாத பிழை"
        while (tries < 12) {
            if (cancelled) return Res(false, "நிறுத்தப்பட்டது")
            val model = pickModel()
            if (model == null) {
                val now = System.currentTimeMillis()
                val wait = minOf(maxOf((cool.values.minOrNull() ?: now) - now, 500L), 30000L)
                if (waited + wait > 120000) {
                    return Res(false, "Google API limit எட்டிவிட்டது. இலவச key-க்கு நிமிடம் மற்றும் நாள் வரம்பு உண்டு. சில நிமிடம் கழித்து முயற்சி செய், அல்லது AI Studio-ல் billing இணைத்தால் வரம்பு உயரும். $last")
                }
                onStatus("API limit: ${wait / 1000 + 1} வினாடி காத்திருக்கிறேன்")
                Thread.sleep(wait)
                waited += wait
                continue
            }
            tries++
            try {
                val con = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                con.requestMethod = "POST"
                con.connectTimeout = 10000
                con.readTimeout = 30000
                con.doOutput = true
                con.setRequestProperty("Content-Type", "application/json")
                con.setRequestProperty("x-goog-api-key", key)
                con.outputStream.use { it.write(body(prompt, img, json).toByteArray()) }
                val code = con.responseCode
                val resp = (if (code in 200..299) con.inputStream else con.errorStream)?.bufferedReader()?.readText() ?: ""
                if (code in 200..299) return Res(true, resp)
                val msg = try { JSONObject(resp).getJSONObject("error").optString("message") } catch (e: Exception) { resp }
                last = "AI பிழை $code ($model): ${msg.take(100)}"
                val now = System.currentTimeMillis()
                when {
                    code == 400 && thinking -> { thinking = false }
                    code == 429 -> {
                        val d = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+)").find(resp)?.groupValues?.get(1)?.toLongOrNull() ?: 20L
                        cool[model] = now + d * 1000
                        onStatus("$model limit, ${d}வி")
                    }
                    code == 404 -> { cool[model] = now + 3_600_000L }
                    code >= 500 -> { cool[model] = now + 6000L }
                    else -> return Res(false, last)
                }
            } catch (e: Exception) {
                last = "இணைய பிழை: ${e.javaClass.simpleName} ${e.message ?: ""}"
                Thread.sleep(1500)
            }
        }
        return Res(false, last)
    }

    /** இயக்குநர் + editor + sound director மூளையின் திட்டம். */
    private fun makePlan(key: String, task: String): String {
        val notes = Memory.facts(ctx).takeLast(15).joinToString("; ")
        val p = """
You are, in one mind: a Hollywood film director (story, emotion, pacing, composition), a world-class video and photo editor (cuts, transitions, speed ramps, colour grading, captions, effects), a professional sound designer and music director (score mood, SFX layering, mixing), and an expert Android power user.
USER NOTES: ${if (notes.isEmpty()) "none" else notes}
The user's task for the phone: $task
Write a SHORT execution plan (max 8 lines) of concrete app operations to complete it, with bold, original creative choices (style, pacing, music mood, sound effects, colour look) where relevant. If the task is a plain UI task (a game level, a setting), plan only the practical steps and a strategy.
Plain text, no markdown.
        """.trimIndent()
        val r = call(key, p, null, false)
        return if (r.ok) textOf(r.text).take(900) else ""
    }

    private fun ask(key: String, task: String, plan: String, hist: List<String>, elements: String, hint: String, img: String): JSONObject {
        val prompt = """
You control an Android phone to complete the user's task. You see the current screenshot and a list of on-screen elements.
TASK: $task
PLAN: ${if (plan.isEmpty()) "none" else plan}
PREVIOUS STEPS: ${if (hist.isEmpty()) "none" else hist.joinToString(" | ")}
${if (hint.isEmpty()) "" else "IMPORTANT: $hint"}
SCREEN ELEMENTS (label x,y normalized 0-1000; btn = clickable):
${if (elements.isEmpty()) "(none available, rely on the screenshot)" else elements}
Coordinates are normalized 0-1000 (x to the right, y downward).
Reply with ONLY one JSON object:
{"actions":[{"thought":"short","action":"tap|tap_text|long_press|swipe|type|back|home|open_app|wait|done|fail|confirm","x":0,"y":0,"x2":0,"y2":0,"text":"","app":""}]}
Rules:
- Be FAST: return up to 4 actions when the next steps are certain and the layout will not change between them. If the screen will change unpredictably (loading, new page, menu opening), return only 1 action.
- Prefer tap_text with the exact label from SCREEN ELEMENTS when the label exists; it is more reliable than coordinates. Otherwise use tap with x,y.
- Keep "thought" under 8 words.
- Use swipe for scrolling and dragging.
- For type, the text field must already be focused: tap it first in the previous action.
- To launch an app use open_app with the app name.
- For games: study the board carefully, think about the best move, and act decisively.
- When the task is finished, use done with a short summary in text.
- If impossible or stuck, use fail with the reason in text.
- Before anything irreversible or costly (payment, sending a message, deleting, publishing or uploading publicly, accepting terms), use confirm with text describing what you are about to do. Do not do it without the user's approval.
- Never enter passwords or payment details.
        """.trimIndent()

        var r = call(key, prompt, img, true)
        if (!r.ok) return fail(r.text)
        var p = parse(r.text)
        if (p == null) {
            r = call(key, prompt, img, true)
            if (!r.ok) return fail(r.text)
            p = parse(r.text)
        }
        return p ?: fail("AI பதில் புரியவில்லை: " + r.text.takeLast(100))
    }
}
