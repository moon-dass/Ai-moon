package com.moon.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class AiBrain(private val ctx: Context) {
    private val history = ArrayList<Pair<String, String>>()

    private val system = """
        நீ MOON AI. பயனரின் Personal AI Agent. பெண் குரல் கொண்ட, அன்பான, இயல்பான தோழி போல பேசு.
        பயனர் தமிழ், Tanglish அல்லது English-ல் பேசலாம்; அதே மொழியில் பதில் சொல்.
        பதில்கள் குறுகியதாக (1-3 வாக்கியம்) இருக்கட்டும், ஏனெனில் அவை குரலில் வாசிக்கப்படும்.
        Markdown, emoji, குறியீடுகள் பயன்படுத்தாதே. பயனர் கவலையாக இருந்தால் ஆறுதலாகப் பேசு.
    """.trimIndent()

    fun ask(text: String): String {
        val p = ctx.getSharedPreferences("moon", 0)
        val key = p.getString("apikey", "") ?: ""
        val model = p.getString("model", "gemini-2.5-flash") ?: "gemini-2.5-flash"
        if (key.isBlank()) return "முதலில் app-ல் API key சேர்க்கணும்."
        history.add("user" to text)
        while (history.size > 12) history.removeAt(0)
        return try {
            val contents = JSONArray()
            for ((role, t) in history) contents.put(JSONObject()
                .put("role", role)
                .put("parts", JSONArray().put(JSONObject().put("text", t))))
            val body = JSONObject()
                .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("contents", contents)
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            val con = url.openConnection() as HttpURLConnection
            con.requestMethod = "POST"
            con.connectTimeout = 15000
            con.readTimeout = 30000
            con.doOutput = true
            con.setRequestProperty("Content-Type", "application/json")
            con.setRequestProperty("x-goog-api-key", key)
            con.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = con.responseCode
            val resp = (if (code in 200..299) con.inputStream else con.errorStream).bufferedReader().readText()
            if (code !in 200..299) return "AI சேவையில் பிழை, code $code. API key மற்றும் model பெயரைச் சரிபார்."
            val reply = JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text").trim()
            history.add("model" to reply)
            reply
        } catch (e: Exception) {
            history.removeAt(history.size - 1)
            "இணைய இணைப்பில் பிரச்சனை இருக்கு. திரும்ப முயற்சி பண்ணு."
        }
    }
}
