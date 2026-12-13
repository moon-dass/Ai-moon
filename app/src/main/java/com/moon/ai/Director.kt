package com.moon.ai

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class ClipInfo(val uri: Uri, val durMs: Long, val frames: List<Pair<Long, String>>)

sealed class Item
class Card(val text: String, val durMs: Long, val hit: Boolean, val title: Boolean = false) : Item()
class Shot(
    val clip: Int, val startMs: Long, val durMs: Long, val speed: Float,
    val zoom: Boolean, val hit: Boolean, val flash: Boolean
) : Item()

class Plan(
    val title: String, val grade: String, val mood: String, val bpm: Int,
    val items: List<Item>, val source: String
)

fun Item.outMs(): Long = when (this) {
    is Card -> durMs
    is Shot -> (durMs / speed).toLong()
}

fun Plan.totalMs(): Long {
    var t = 0L
    for (x in items) {
        if (x is Shot && x.flash) t += Director.FLASH_MS
        t += x.outMs()
    }
    return t
}

object Director {
    const val FLASH_MS = 120L

    val genres = listOf(
        "Hollywood Action", "Epic Drama", "Thriller", "Horror", "Mystery", "Romance",
        "Comedy", "Sci-Fi", "Sports Hype", "Fantasy / Anime", "Kollywood Mass", "Tollywood Mass"
    )

    private class G(val mood: String, val grade: String, val bpm: Int, val lines: List<String>, val title: String)

    private fun g(genre: String): G = when (genre) {
        "Hollywood Action" -> G("epic", "teal_orange", 120, listOf("THEY SAID IT WAS IMPOSSIBLE", "ONE MAN. ONE MISSION.", "NOTHING WILL STOP HIM"), "UNSTOPPABLE")
        "Epic Drama" -> G("emotional", "warm", 80, listOf("EVERY LEGEND HAS A BEGINNING", "SOME BATTLES ARE FOUGHT WITHIN", "THIS IS THE MOMENT"), "RISE")
        "Thriller" -> G("tense", "cold", 110, listOf("TRUST NO ONE", "EVERYONE HAS A SECRET", "THE CLOCK IS TICKING"), "NO ESCAPE")
        "Horror" -> G("horror", "horror", 70, listOf("IT'S WATCHING", "DON'T LOOK BEHIND YOU", "YOU CAN'T HIDE"), "NIGHTFALL")
        "Mystery" -> G("mystery", "noir", 90, listOf("SOMETHING IS WRONG", "THE TRUTH IS BURIED", "WHO CAN YOU TRUST"), "UNSEEN")
        "Romance" -> G("uplifting", "warm", 85, listOf("SOME MEETINGS CHANGE EVERYTHING", "LOVE FINDS A WAY", "THIS IS FOREVER"), "FOREVER")
        "Comedy" -> G("comedy", "vivid", 120, listOf("THIS WEEKEND", "WHAT COULD GO WRONG", "EVERYTHING"), "CHAOS")
        "Sci-Fi" -> G("scifi", "cold", 100, listOf("THE FUTURE HAS ARRIVED", "HUMANITY IS RUNNING OUT OF TIME", "ONE SIGNAL CHANGES EVERYTHING"), "BEYOND")
        "Sports Hype" -> G("hype", "vivid", 128, listOf("EVERY CHAMPION WAS ONCE A BEGINNER", "PAIN IS TEMPORARY", "GLORY IS FOREVER"), "NEVER QUIT")
        "Fantasy / Anime" -> G("epic", "vivid", 100, listOf("A WORLD BEYOND IMAGINATION", "THE POWER AWAKENS", "THE FINAL BATTLE BEGINS"), "AWAKENING")
        "Kollywood Mass" -> G("hype", "teal_orange", 130, listOf("மாஸ் ஆரம்பம்", "எதிரிகளே எச்சரிக்கை", "இனி இவன் ஆட்டம்"), "மாஸ்")
        else -> G("hype", "teal_orange", 130, listOf("MASS BEGINS", "DANGER AHEAD", "THE RULER ARRIVES"), "RULER")
    }

    fun plan(
        key: String, models: List<String>, genre: String, note: String, targetSec: Int,
        clips: List<ClipInfo>, status: (String) -> Unit
    ): Plan {
        if (key.isBlank()) return fallback(genre, targetSec, clips, "API key இல்லை")
        return try {
            ask(key, models, genre, note, targetSec, clips, status)
        } catch (e: Exception) {
            fallback(genre, targetSec, clips, (e.message ?: "பிழை").take(80))
        }
    }

    private fun fallback(genre: String, targetSec: Int, clips: List<ClipInfo>, why: String): Plan {
        val gi = g(genre)
        val items = ArrayList<Item>()
        val cardMs = 1800L
        var shotsMs = targetSec * 1000L - (cardMs * 4 + 600)
        if (shotsMs < 4000) shotsMs = 4000
        val fracs = listOf(0.1f, 0.55f, 0.3f, 0.8f, 0.2f, 0.65f, 0.4f, 0.9f)
        var pick = 0

        fun shot(len: Long, speed: Float, zoom: Boolean): Shot {
            val ci = pick % clips.size
            val c = clips[ci]
            val l = minOf(len, maxOf(c.durMs - 100, 300L))
            val fr = fracs[(pick / clips.size + ci) % fracs.size]
            val start = ((c.durMs - l) * fr).toLong().coerceAtLeast(0L)
            pick++
            return Shot(ci, start, l, speed, zoom, false, false)
        }

        fun block(ms: Long, len: Long, slowFirst: Boolean) {
            var acc = 0L
            var first = true
            while (acc < ms) {
                val sp = if (first && slowFirst) 0.5f else 1f
                val s = shot(len, sp, pick % 3 == 2)
                items.add(s)
                acc += s.outMs()
                first = false
            }
        }

        items.add(Card(gi.lines[0], cardMs, false))
        block(shotsMs * 25 / 100, 2200, true)
        items.add(Card(gi.lines[1], cardMs, true))
        block(shotsMs * 35 / 100, 1500, false)
        items.add(Card(gi.lines[2], cardMs, false))
        block(shotsMs * 40 / 100, 900, false)
        items.add(Card("", 600, false))
        items.add(Card(gi.title, 2600, true, true))
        return Plan(gi.title, gi.grade, gi.mood, gi.bpm, items, "auto ($why)")
    }

    private fun ask(
        key: String, models: List<String>, genre: String, note: String, targetSec: Int,
        clips: List<ClipInfo>, status: (String) -> Unit
    ): Plan {
        val list = StringBuilder()
        for ((i, c) in clips.withIndex()) list.append("Clip $i: ${c.durMs / 1000.0} seconds\n")
        val prompt = """
You are, in one mind: a Hollywood trailer director, an elite trailer editor and a trailer sound designer.
Create the edit decision list for a $targetSec-second "$genre" trailer from the user's clips.
User style note: ${if (note.isBlank()) "none" else note}
CLIPS:
$list
The images that follow are sample frames from the clips, each labelled with clip index and time. Study them: understand characters, places, mood and action, then craft a gripping trailer: a hook, rising tension, a big climax montage and an end title.
Rules:
- Short punchy shots (0.6 to 3.0 seconds), faster cuts in the climax. start + dur must stay inside the clip duration.
- Insert short text cards (max 6 words) between beats; the last card is the title.
- hit=true where a big sound impact should land (climax beats and the title card). flash=true for a white flash before a shot.
- speed 0.4-0.6 for slow-motion hero moments, 1.0 normal, up to 2.0 fast. zoom=true for a punch-in.
- Total output length (shot dur / speed plus card dur) should be about $targetSec seconds.
- grade is one of: teal_orange, noir, cold, warm, vivid, horror, none
- mood is one of: epic, dark, tense, emotional, mystery, uplifting, scifi, horror, comedy, hype
- bpm is an integer from 70 to 150.
Reply with ONLY JSON:
{"title":"","grade":"","mood":"","bpm":100,"items":[{"type":"card","text":"","dur":2.0,"hit":false},{"type":"shot","clip":0,"start":0.0,"dur":1.5,"speed":1.0,"zoom":false,"hit":false,"flash":false}]}
        """.trimIndent()

        val parts = JSONArray()
        val tp = JSONObject()
        tp.put("text", prompt)
        parts.put(tp)
        for ((i, c) in clips.withIndex()) {
            for ((t, b64) in c.frames) {
                val secs = "%.1f".format(t / 1000.0)
                val lab = JSONObject()
                lab.put("text", "Clip $i at ${secs}s:")
                parts.put(lab)
                val data = JSONObject()
                data.put("mimeType", "image/jpeg")
                data.put("data", b64)
                val img = JSONObject()
                img.put("inlineData", data)
                parts.put(img)
            }
        }
        val temp: Double = 0.9
        val maxTok: Int = 4096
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
            status("இயக்குநர் ($model) திட்டமிடுகிறார்...")
            try {
                val con = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                con.requestMethod = "POST"
                con.connectTimeout = 15000
                con.readTimeout = 90000
                con.doOutput = true
                con.setRequestProperty("Content-Type", "application/json")
                con.setRequestProperty("x-goog-api-key", key)
                con.outputStream.use { it.write(body.toByteArray()) }
                val code = con.responseCode
                val resp = (if (code in 200..299) con.inputStream else con.errorStream)?.bufferedReader()?.readText() ?: ""
                if (code in 200..299) {
                    val p = parsePlan(resp, clips, genre)
                    if (p != null) return p
                    last = "AI திட்டம் புரியவில்லை"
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

    private fun parsePlan(resp: String, clips: List<ClipInfo>, genre: String): Plan? {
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
        val j = try { JSONObject(text.substring(s, e + 1)) } catch (ex: Exception) { return null }
        val arr = j.optJSONArray("items") ?: return null
        val gi = g(genre)
        val items = ArrayList<Item>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("type") == "card") {
                val d = (o.optDouble("dur", 2.0) * 1000).toLong().coerceIn(500L, 4500L)
                items.add(Card(o.optString("text").take(60), d, o.optBoolean("hit"), false))
            } else {
                val ci = o.optInt("clip", 0)
                if (ci !in clips.indices) continue
                val c = clips[ci]
                val speed = o.optDouble("speed", 1.0).toFloat().coerceIn(0.25f, 3f)
                var dur = (o.optDouble("dur", 1.5) * 1000).toLong().coerceIn(300L, 6000L)
                var start = (o.optDouble("start", 0.0) * 1000).toLong().coerceAtLeast(0L)
                if (start > c.durMs - 400) start = maxOf(0L, c.durMs - 400)
                if (start + dur > c.durMs) dur = c.durMs - start
                if (dur < 250) continue
                items.add(Shot(ci, start, dur, speed, o.optBoolean("zoom"), o.optBoolean("hit"), o.optBoolean("flash")))
            }
        }
        if (items.count { it is Shot } < 3) return null
        val title = j.optString("title", "").ifBlank { gi.title }
        val li = items.indexOfLast { it is Card }
        if (li >= 0) {
            val c = items[li] as Card
            items[li] = Card(c.text, maxOf(c.durMs, 2200L), true, true)
        } else {
            items.add(Card(title, 2600L, true, true))
        }
        val moods = setOf("epic", "dark", "tense", "emotional", "mystery", "uplifting", "scifi", "horror", "comedy", "hype")
        val grades = setOf("teal_orange", "noir", "cold", "warm", "vivid", "horror", "none")
        val mood = j.optString("mood").let { if (it in moods) it else gi.mood }
        val grade = j.optString("grade").let { if (it in grades) it else gi.grade }
        val bpm = j.optInt("bpm", gi.bpm).coerceIn(60, 160)
        return Plan(title, grade, mood, bpm, items, "AI")
    }
}
