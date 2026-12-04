package com.moon.ai

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val p = getSharedPreferences("moon", 0)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        fun btn(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label; isAllCaps = false; setOnClickListener { onClick() }
            root.addView(this, LinearLayout.LayoutParams(-1, -2))
        }

        root.addView(TextView(this).apply { text = "🌙 MOON AI"; textSize = 28f; gravity = Gravity.CENTER })
        root.addView(TextView(this).apply { text = "படி 1: அனுமதிகள் கொடுக்கவும்"; textSize = 16f; setPadding(0, pad, 0, 0) })

        btn("1. Microphone அனுமதி") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        btn("2. Overlay (Display over other apps) அனுமதி") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        btn("3. Battery optimization நிறுத்து") {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName))
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            else Toast.makeText(this, "ஏற்கனவே அனுமதி உள்ளது", Toast.LENGTH_SHORT).show()
        }

        root.addView(TextView(this).apply { text = "படி 2: AI API Key (Google AI Studio-ல் இலவசமாகப் பெறலாம்)"; setPadding(0, pad, 0, 0) })
        val key = EditText(this).apply { hint = "Gemini API key"; setText(p.getString("apikey", "")); setSingleLine() }
        root.addView(key)
        val model = EditText(this).apply { hint = "Model"; setText(p.getString("model", "gemini-2.5-flash")); setSingleLine() }
        root.addView(model)
        val auto = CheckBox(this).apply { text = "Phone restart ஆனதும் தானாகத் தொடங்கு"; isChecked = p.getBoolean("autostart", false) }
        root.addView(auto)
        btn("சேமி") {
            p.edit().putString("apikey", key.text.toString().trim())
                .putString("model", model.text.toString().trim().ifEmpty { "gemini-2.5-flash" })
                .putBoolean("autostart", auto.isChecked).apply()
            Toast.makeText(this, "சேமிக்கப்பட்டது", Toast.LENGTH_SHORT).show()
        }

        root.addView(TextView(this).apply { text = "படி 3: தொடங்கு"; setPadding(0, pad, 0, 0) })
        btn("▶ MOON AI தொடங்கு") {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                Toast.makeText(this, "முதலில் Microphone அனுமதி கொடு", Toast.LENGTH_LONG).show()
            else if (!Settings.canDrawOverlays(this))
                Toast.makeText(this, "முதலில் Overlay அனுமதி கொடு", Toast.LENGTH_LONG).show()
            else {
                startForegroundService(Intent(this, OverlayService::class.java))
                Toast.makeText(this, "MOON AI தொடங்கியது. \"Hey Moon\" சொல்லு!", Toast.LENGTH_LONG).show()
            }
        }
        btn("■ நிறுத்து") { stopService(Intent(this, OverlayService::class.java)) }

        setContentView(ScrollView(this).apply { addView(root) })
    }
}
