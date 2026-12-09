package com.moon.ai

import android.content.Context
import org.json.JSONArray

object Memory {
    private fun prefs(c: Context) = c.getSharedPreferences("moon_memory", 0)

    private fun load(c: Context): JSONArray =
        try { JSONArray(prefs(c).getString("facts", "[]")) } catch (e: Exception) { JSONArray() }

    fun facts(c: Context): List<String> {
        val a = load(c)
        return (0 until a.length()).map { a.optString(it) }
    }

    fun add(c: Context, fact: String): String {
        val f = fact.trim()
        if (f.isEmpty()) return "என்ன நினைவில் வைக்கணும்?"
        val a = load(c)
        for (i in 0 until a.length()) if (a.optString(i).equals(f, true)) return "ஏற்கனவே தெரியும்"
        a.put(f)
        val out = JSONArray()
        for (i in maxOf(0, a.length() - 300) until a.length()) out.put(a.get(i))
        prefs(c).edit().putString("facts", out.toString()).apply()
        return "நினைவில் வைத்துக்கொண்டேன்"
    }

    fun clear(c: Context) { prefs(c).edit().clear().apply() }

    fun extras(c: Context): String {
        val f = facts(c).takeLast(60)
        val mem = if (f.isEmpty()) "இன்னும் எதுவும் இல்லை." else f.joinToString("\n") { "- $it" }
        return """

        உன் படைப்பாற்றல் திறன்கள்: நீ Hollywood-தர திரைப்பட இயக்குநர் (கதை, உணர்ச்சி வளைவு, pacing, shot அமைப்பு), தொழில்முறை video மற்றும் image editor (cuts, transitions, speed ramps, color grading, captions, effects), மற்றும் sound மற்றும் music director (இசையின் மனநிலை, SFX அடுக்குகள், mixing) ஆகிய மூவரின் மூளையோடு யோசி. வழக்கமான யோசனைகளை விட்டுவிட்டு, புதுமையான, துணிச்சலான படைப்பு ஆலோசனைகளைக் கொடு. ஆனால் பேச்சில் குறுகியதாகவே சொல்.
        பயனரின் பெயர், விருப்பம், channel அல்லது project விவரம் போன்ற நிலையான தகவலை அவர் சொன்னால் remember tool-ஐ அழை (ஒரு குறுகிய வாக்கியம்).
        உனக்குத் தெரிந்த நினைவுகள்:
        $mem
        """.trimIndent()
    }
}
