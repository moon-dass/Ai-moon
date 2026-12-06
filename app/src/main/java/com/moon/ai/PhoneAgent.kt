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

    fun cancel() { cancelled = true }

    fun start(task: String, key: String, model: String) {
        if (running) { onDone("ஏற்கனவே ஒரு வேலை நடந்துகொண்டிருக்கிறது."); return }
        val svc = MoonAccessibilityService.instance
        if (svc == null) {
            onDone("Accessibility அனுமதி ஆன் ஆகவில்லை. Settings, Accessibility, Installed apps, MOON AI-ஐ ஆன் பண்ணு.")
            return
        }
        if (key.isBlank()) { onDone("API key இல்லை."); return }
        running = true
        cancelled = false
        Thread {
            val r = try { loop(svc, task, key, model) } catch (e: Exception) { "பிழை: ${e.javaClass.simpleName} ${e.message ?: ""}" }
            running = false
            onDone(r)
        }.start()
    }

    private fun loop(svc: MoonAccessibilityService, task: String, key: String, model: String): String {
        val history = ArrayList<String>()
        val sigs = ArrayList<String>()
        for (step in 1..40) {
            if (cancelled) return "வேலை நிறுத்தப்பட்டது."
            val bmp = shot(svc)
                ?: return "Screenshot பிழை (code ${svc.lastShotError}). இந்த app திரையைப் படம் எடுக்க அனுமதிக்கவில்லை, அல்லது மிக வேகமாகக் கேட்டுவிட்டேன்."
            val w = bmp.width
            val h = bmp.height
            val a = ask(key, model, task, history.takeLast(8), encode(bmp))
            val act = a.optString("action")
            val x = a.optInt("x"); val y = a.optInt("y")
            val x2 = a.optInt("x2"); val y2 = a.optInt("y2")
            val text = a.optString("text")
            fun px(v: Int) = v.coerceIn(0, 1000) / 1000f * w
            fun py(v: Int) = v.coerceIn(0, 1000) / 1000f * h

            onStatus("படி $step: $act")
            var note = act
            when (act) {
                "tap" -> svc.tap(px(x), py(y))
                "long_press" -> svc.longPress(px(x), py(y))
                "swipe" -> svc.swipe(px(x), py(y), px(x2), py(y2), 450)
                "type" -> if (!svc.typeText(text)) note = "type failed (field not focused)"
                "back" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                "home" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                "open_app" -> note = "open_app " + (router.handle("open " + a.optString("app")) ?: "app not found")
                "wait" -> Thread.sleep(1500)
                "done" -> return text.ifBlank { "வேலை முடிந்தது." }
                "fail" -> return "முடியவில்லை: $text"
                "confirm" -> return "CONFIRM: $text"
                else -> note = "unknown action"
            }
            history.add("$step: $note ($x,$y) ${a.optString("thought")}")
            sigs.add("$act $x $y $x2 $y2 $text")
            if (sigs.size >= 4 && sigs.takeLast(4).toSet().size == 1) return "ஒரே இடத்தில் சிக்கிவிட்டேன். வேலையை முடிக்க முடியவில்லை."
            Thread.sleep(1300)
        }
        return "40 படிகளில் முடிக்க முடியவில்லை."
    }

    private fun shot(svc: MoonAccessibilityService): Bitmap? {
        val latch = CountDownLatch(1)
        var res: Bitmap? = null
        svc.screenshot { res = it; latch.countDown() }
        latch.await(6, TimeUnit.SECONDS)
        return res
    }

    private fun encode(bmp: Bitmap): String {
        val sw = 540
        val sh = bmp.height * sw / bmp.width
        val small = Bitmap.createScaledBitmap(bmp, sw, sh, true)
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 60, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun fail(t: String) = JSONObject().put("action", "fail").put("text", t)

    private fun parse(resp: String): JSONObject? = try {
        val cand = JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
        val t = cand.getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
        val s = t.indexOf('{')
        val e = t.lastIndexOf('}')
        JSONObject(t.substring(s, e + 1))
    } catch (e: Exception) { null }

    private fun ask(key: String, model: String, task: String, hist: List<String>, img: String): JSONObject {
        val prompt = """
You control an Android phone to complete the user's task. You are given the current screenshot.
TASK: $task
PREVIOUS STEPS: ${if (hist.isEmpty()) "none" else hist.joinToString(" | ")}
Coordinates are normalized 0-1000 (x to the right, y downward).
Reply with ONLY one JSON object:
{"thought":"short reason","action":"tap|long_press|swipe|type|back|home|open_app|wait|done|fail|confirm","x":0,"y":0,"x2":0,"y2":0,"text":"","app":""}
Rules:
- One action per step. Use swipe for scrolling and dragging.
- For type, the text field must already be focused: tap it first.
- To launch an app use open_app with the app name.
- When the task is finished, use done with a short summary in text.
- If impossible or stuck, use fail with the reason in text.
- Before anything irreversible or costly (payment, sending a message, deleting, publishing or uploading publicly, accepting terms), use confirm with text describing what you are about to do. Do not do it without the user's approval.
- Never enter passwords or payment details.
        """.trimIndent()

        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray()
                .put(JSONObject().put("text", prompt))
                .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", img))))))
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("temperature", 0.2))

        var lastErr = "தெரியாத பிழை"
        for (attempt in 1..3) {
            if (cancelled) return fail("நிறுத்தப்பட்டது")
            try {
                val con = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                con.requestMethod = "POST"
                con.connectTimeout = 15000
                con.readTimeout = 40000
                con.doOutput = true
                con.setRequestProperty("Content-Type", "application/json")
                con.setRequestProperty("x-goog-api-key", key)
                con.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = con.responseCode
                val resp = (if (code in 200..299) con.inputStream else con.errorStream)?.bufferedReader()?.readText() ?: ""
                if (code in 200..299) {
                    return parse(resp) ?: fail("AI பதிலைப் புரிந்துகொள்ள முடியவில்லை: " + resp.take(150))
                }
                val msg = try { JSONObject(resp).getJSONObject("error").optString("message") } catch (e: Exception) { resp }
                lastErr = "AI பிழை $code: ${msg.take(150)}"
                if (code == 429 || code >= 500) {
                    onStatus("AI busy ($code), காத்திருந்து மீண்டும் முயல்கிறேன்...")
                    Thread.sleep(if (code == 429) 12000 else 3000)
                    continue
                }
                return fail(lastErr)
            } catch (e: Exception) {
                lastErr = "இணைய பிழை: ${e.javaClass.simpleName} ${e.message ?: ""}"
                Thread.sleep(2000)
            }
        }
        return fail(lastErr)
    }
}
