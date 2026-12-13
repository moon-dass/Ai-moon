package com.moon.ai

import android.graphics.Color
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray

object PhotoDirector {

    private fun f(o: JSONObject, k: String, lo: Float, hi: Float): Float =
        o.optDouble(k, 0.0).toFloat().coerceIn(lo, hi)

    private fun col(s: String, def: Int): Int = try { Color.parseColor(s) } catch (e: Exception) { def }

    fun recipe(
        key: String, models: List<String>, style: String, aspect: String, note: String,
        jpegB64: String, auto: Float, status: (String) -> Unit
    ): Recipe {
        val fb = PhotoEngine.preset(style)
        fb.exposure = (fb.exposure + auto).coerceIn(-2f, 2f)
        if (aspect != "original" && aspect != "AI") fb.crop = aspect
        if (aspect == "original") fb.crop = "original"
        if (key.isBlank()) {
            fb.analysis = "AI இல்லாமல் தானாக மேம்படுத்தினேன் (API key இல்லை)."
            return fb
        }
        return try {
            ask(key, models, style, aspect, note, jpegB64, status)
        } catch (e: Exception) {
            fb.analysis = "AI கிடைக்கவில்லை (${(e.message ?: "பிழை").take(50)}), தானாக மேம்படுத்தினேன்."
            fb
        }
    }

    private fun ask(
        key: String, models: List<String>, style: String, aspect: String, note: String,
        b64: String, status: (String) -> Unit
    ): Recipe {
        val prompt = """
You are a world-class professional photo retoucher and colorist (Lightroom and Capture One level) with a director's eye.
Analyze the photo: subject, lighting, white balance, exposure problems, colour palette, mood and composition. Then craft an edit recipe that makes it look professionally finished.
Requested look: $style
Aspect/crop request: $aspect
User note: ${if (note.isBlank()) "none" else note}
Parameter ranges: exposure -2..2 (stops); contrast, highlights, shadows, whites, blacks -1..1; temperature -1..1 (negative = cooler); tint -1..1; saturation -1..1; vibrance -1..1; clarity -1..1 (negative softens skin); sharpen 0..1; vignette 0..1; grain 0..1; glow 0..1; toneStrength 0..1 with shadowTint and highlightTint as #RRGGBB colour-grading tints.
Be tasteful and never over-process. Protect skin tones. Fix problems first, then add the look.
crop is one of original, 1:1, 4:5, 9:16, 16:9, 3:4. If the aspect request is "AI", choose the best crop for the composition and give cropX and cropY (0..1, the focus position of the crop window). Otherwise use exactly the requested aspect. straighten in degrees (-10..10) only if the horizon is visibly tilted.
"look" is a short name for the style you created. "analysis" is 1-2 short Tamil sentences telling the user what you did.
Reply with ONLY JSON:
{"look":"","analysis":"","exposure":0,"contrast":0,"highlights":0,"shadows":0,"whites":0,"blacks":0,"temperature":0,"tint":0,"saturation":0,"vibrance":0,"clarity":0,"sharpen":0,"vignette":0,"grain":0,"glow":0,"toneStrength":0,"shadowTint":"#1F5F6B","highlightTint":"#FFA040","crop":"original","cropX":0.5,"cropY":0.5,"straighten":0}
        """.trimIndent()

        val parts = JSONArray()
        val tp = JSONObject()
        tp.put("text", prompt)
        parts.put(tp)
        val data = JSONObject()
        data.put("mimeType", "image/jpeg")
        data.put("data", b64)
        val img = JSONObject()
        img.put("inlineData", data)
        parts.put(img)
        val temp: Double = 0.4
        val maxTok: Int = 1500
        val gen = JSONObject()
        gen.put("responseMimeType", "application/json")
        gen.put("temperature", temp)
        gen.put("maxOutputTokens", maxTok)
        val content = JSONObject()
        content.put("role", "user")
        content.put("parts", parts)
        val contents = JSONArray()
        contents.put(content)
        val bodyObj = JSONObject()
        bodyObj.put("contents", contents)
        bodyObj.put("generationConfig", gen)
        val body = bodyObj.toString()

        var last = "தெரியாத பிழை"
        var mi = 0
        for (attempt in 1..6) {
            val model = models[mi % models.size]
            status("Pro retoucher ($model) ஆய்வு செய்கிறார்...")
            try {
                val con = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                con.requestMethod = "POST"
                con.connectTimeout = 15000
                con.readTimeout = 60000
                con.doOutput = true
                con.setRequestProperty("Content-Type", "application/json")
                con.setRequestProperty("x-goog-api-key", key)
                con.outputStream.use { it.write(body.toByteArray()) }
                val code = con.responseCode
                val resp = (if (code in 200..299) con.inputStream else con.errorStream)?.bufferedReader()?.readText() ?: ""
                if (code in 200..299) {
                    val r = parse(resp, aspect)
                    if (r != null) return r
                    last = "AI பதில் புரியவில்லை"
                    mi++
                    continue
                }
                last = "AI பிழை $code"
                if (code == 429 || code == 404 || code >= 500) {
                    mi++
                    Thread.sleep(2500)
                    continue
                }
                break
            } catch (e: java.io.IOException) {
                last = "இணைய பிழை"
                Thread.sleep(1500)
            } catch (e: Exception) {
                last = e.message ?: "பிழை"
                break
            }
        }
        throw Exception(last)
    }

    private fun parse(resp: String, aspect: String): Recipe? {
        val text: String = try {
            val parts = JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts")
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (!p.optBoolean("thought")) sb.append(p.optString("text"))
            }
            sb.toString()
        } catch (e: Exception) { return null }
        val s = text.indexOf('{')
        val e = text.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        val o = try { JSONObject(text.substring(s, e + 1)) } catch (ex: Exception) { return null }
        val r = Recipe()
        r.look = o.optString("look")
        r.analysis = o.optString("analysis")
        r.exposure = f(o, "exposure", -2f, 2f)
        r.contrast = f(o, "contrast", -1f, 1f)
        r.highlights = f(o, "highlights", -1f, 1f)
        r.shadows = f(o, "shadows", -1f, 1f)
        r.whites = f(o, "whites", -1f, 1f)
        r.blacks = f(o, "blacks", -1f, 1f)
        r.temperature = f(o, "temperature", -1f, 1f)
        r.tint = f(o, "tint", -1f, 1f)
        r.saturation = f(o, "saturation", -1f, 1f)
        r.vibrance = f(o, "vibrance", -1f, 1f)
        r.clarity = f(o, "clarity", -1f, 1f)
        r.sharpen = f(o, "sharpen", 0f, 1f)
        r.vignette = f(o, "vignette", 0f, 1f)
        r.grain = f(o, "grain", 0f, 1f)
        r.glow = f(o, "glow", 0f, 1f)
        r.toneStrength = f(o, "toneStrength", 0f, 1f)
        r.shadowTint = col(o.optString("shadowTint"), r.shadowTint)
        r.highlightTint = col(o.optString("highlightTint"), r.highlightTint)
        r.straighten = f(o, "straighten", -10f, 10f)
        r.cropX = o.optDouble("cropX", 0.5).toFloat().coerceIn(0f, 1f)
        r.cropY = o.optDouble("cropY", 0.5).toFloat().coerceIn(0f, 1f)
        val c = o.optString("crop", "original")
        r.crop = when {
            aspect == "AI" -> if (c in listOf("original", "1:1", "4:5", "9:16", "16:9", "3:4")) c else "original"
            else -> aspect
        }
        return r
    }
}
