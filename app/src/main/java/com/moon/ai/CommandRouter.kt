package com.moon.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import java.util.Locale

class CommandRouter(private val ctx: Context, private val setOrbVisible: (Boolean) -> Unit) {

    private val aliases = mapOf(
        "வாட்ஸ்அப்" to "whatsapp", "வாட்ஸ் அப்" to "whatsapp", "யூடியூப்" to "youtube",
        "கேமரா" to "camera", "கேலரி" to "gallery", "குரோம்" to "chrome", "கூகுள் மேப்" to "maps",
        "மேப்ஸ்" to "maps", "இன்ஸ்டாகிராம்" to "instagram", "டெலிகிராம்" to "telegram",
        "போன்" to "phone", "செட்டிங்ஸ்" to "settings", "கேலண்டர்" to "calendar", "கடிகாரம்" to "clock"
    )
    private val openWords = listOf("open", "ஓபன்", "திற", "திறந்து", "ஓப்பன்", "launch", "start")

    fun handle(raw: String): String? {
        val t = raw.lowercase(Locale.ROOT).trim()

        if (listOf("hide", "மறை", "மறைத்து").any { t.contains(it) } &&
            (t.contains("orb") || t.contains("overlay") || t.contains("மூன்"))) {
            setOrbVisible(false); return "சரி, மறைச்சுட்டேன். Hey Moon சொன்னா வருவேன்."
        }
        if (t.contains("alarm") || t.contains("அலாரம்")) return setAlarm(t)
        if (t.contains("settings") || t.contains("செட்டிங்ஸ்")) {
            if (openWords.any { t.contains(it) }) { launch(Intent(Settings.ACTION_SETTINGS)); return "Settings திறந்தேன்." }
        }
        if (t.contains("wifi") || t.contains("வைஃபை")) {
            launch(Intent(Settings.ACTION_WIFI_SETTINGS)); return "Wi-Fi settings திறக்கிறேன்."
        }
        if (t.contains("bluetooth") || t.contains("ப்ளூடூத்")) {
            launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); return "Bluetooth settings திறக்கிறேன்."
        }
        if (t.startsWith("search ") || t.contains("தேடு")) {
            val q = t.replace("search", "").replace("google-ல்", "").replace("தேடு", "").trim()
            if (q.isNotEmpty()) {
                launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))))
                return "$q தேடுறேன்."
            }
        }
        if (openWords.any { t.contains(it) }) return openApp(t)
        return null
    }

    private fun launch(i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    private fun openApp(t: String): String? {
        var text = t
        for ((ta, en) in aliases) text = text.replace(ta, en)
        val pm = ctx.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(main, 0)
        val match = apps.filter { text.contains(it.loadLabel(pm).toString().lowercase(Locale.ROOT)) }
            .maxByOrNull { it.loadLabel(pm).length } ?: return null
        val li = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return null
        launch(li)
        return "${match.loadLabel(pm)} திறக்கிறேன்."
    }

    private fun setAlarm(t: String): String {
        val m = Regex("(\\d{1,2})(?:[:.](\\d{2}))?").find(t) ?: return "எந்த நேரத்துக்கு alarm வைக்கணும்? நேரத்தையும் சொல்லு."
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].ifEmpty { "0" }.toInt()
        val pm = listOf("pm", "மாலை", "இரவு", "பிற்பகல்").any { t.contains(it) }
        val am = listOf("am", "காலை", "அதிகாலை").any { t.contains(it) }
        if (pm && h < 12) h += 12
        if (am && h == 12) h = 0
        if (h > 23 || min > 59) return "அந்த நேரம் சரியில்லை, திரும்பச் சொல்லு."
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, min)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "MOON AI").putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        return try { launch(i); "சரி, %02d:%02d-க்கு alarm வச்சுட்டேன்.".format(h, min) }
        catch (e: Exception) { "Alarm வைக்க முடியல." }
    }
}
