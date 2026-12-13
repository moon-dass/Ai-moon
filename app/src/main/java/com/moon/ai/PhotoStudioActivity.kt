package com.moon.ai

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class PhotoStudioActivity : Activity() {

    private val photos = ArrayList<Uri>()
    private val saved = ArrayList<Uri>()
    private val h = Handler(Looper.getMainLooper())
    private val exec = Executors.newSingleThreadExecutor()
    private var previewSrc: Bitmap? = null
    private var previewEdit: Bitmap? = null
    private var recipe: Recipe? = null
    private var firstAuto = 0f
    private var token = 0
    private var showingOriginal = false

    private lateinit var img: ImageView
    private lateinit var status: TextView
    private lateinit var info: TextView
    private lateinit var styleSp: Spinner
    private lateinit var aspSp: Spinner
    private lateinit var qSp: Spinner
    private lateinit var note: EditText
    private lateinit var sameLook: CheckBox
    private lateinit var aiBtn: Button
    private lateinit var saveBtn: Button
    private lateinit var shareBtn: Button
    private val seeks = ArrayList<SeekBar>()
    private val aspVals = listOf("original", "AI", "1:1", "4:5", "9:16", "16:9", "3:4")

    private fun spinner(items: List<String>, sel: Int): Spinner {
        val sp = Spinner(this)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        sp.setSelection(sel)
        return sp
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val d = resources.displayMetrics.density
        val pad = (18 * d).toInt()
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(pad, pad, pad, pad)

        fun label(t: String) {
            val tv = TextView(this)
            tv.text = t
            tv.setPadding(0, pad / 2, 0, 0)
            root.addView(tv)
        }

        val head = TextView(this)
        head.text = "📸 MOON Pro Photo Studio"
        head.textSize = 24f
        head.gravity = Gravity.CENTER
        root.addView(head)

        val pick = Button(this)
        pick.text = "🖼 Photos தேர்வு (பல தேர்வு செய்யலாம்)"
        pick.isAllCaps = false
        pick.setOnClickListener {
            val i = Intent(Intent.ACTION_GET_CONTENT)
            i.type = "image/*"
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            startActivityForResult(i, 21)
        }
        root.addView(pick)
        info = TextView(this)
        info.text = "எதுவும் தேர்வாகவில்லை"
        root.addView(info)

        label("Style")
        val s0 = intent.getStringExtra("style")?.lowercase().orEmpty()
        val si = PhotoEngine.styles.indexOfFirst { s0.isNotEmpty() && it.lowercase().contains(s0) }
        styleSp = spinner(PhotoEngine.styles, maxOf(si, 0))
        root.addView(styleSp)
        label("Crop / வடிவம்")
        aspSp = spinner(listOf("Original", "AI தேர்வு", "1:1 Square", "4:5 Instagram", "9:16 Story", "16:9 YouTube Thumbnail", "3:4"), 0)
        root.addView(aspSp)
        label("தரம் (சேமிக்கும்போது)")
        qSp = spinner(listOf("1600px (வேகம்)", "2400px (HD)", "3200px (அதிகம்)"), 1)
        root.addView(qSp)
        label("உன் விருப்பம் (விருப்பம்): உதா. skin tone இயற்கையாக, sky நீலமாக")
        note = EditText(this)
        note.hint = "குறிப்பு"
        root.addView(note)
        sameLook = CheckBox(this)
        sameLook.text = "எல்லா photos-க்கும் ஒரே look (பல photos இருந்தால்)"
        sameLook.isChecked = true
        root.addView(sameLook)

        aiBtn = Button(this)
        aiBtn.text = "✨ AI Pro Edit"
        aiBtn.isAllCaps = false
        aiBtn.setOnClickListener { aiEdit() }
        root.addView(aiBtn)
        status = TextView(this)
        root.addView(status)

        img = ImageView(this)
        img.scaleType = ImageView.ScaleType.FIT_CENTER
        root.addView(img, LinearLayout.LayoutParams(-1, (380 * d).toInt()))

        val ba = Button(this)
        ba.text = "👁 Before / After"
        ba.isAllCaps = false
        ba.setOnClickListener {
            showingOriginal = !showingOriginal
            img.setImageBitmap(if (showingOriginal) previewSrc else (previewEdit ?: previewSrc))
        }
        root.addView(ba)

        label("நீயே fine-tune செய்:")
        val names = listOf("Exposure", "Contrast", "Saturation", "Warmth", "Sharpen", "Vignette")
        val rr = Runnable { rerender() }
        for (n in names) {
            val tv = TextView(this)
            tv.text = n
            root.addView(tv)
            val sb = SeekBar(this)
            sb.max = 200
            sb.progress = 100
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) { h.removeCallbacks(rr); h.postDelayed(rr, 120) }
                }
                override fun onStartTrackingTouch(b: SeekBar?) {}
                override fun onStopTrackingTouch(b: SeekBar?) {}
            })
            seeks.add(sb)
            root.addView(sb)
        }

        saveBtn = Button(this)
        saveBtn.text = "💾 முழுத் தரத்தில் சேமி"
        saveBtn.isAllCaps = false
        saveBtn.setOnClickListener { saveAll() }
        root.addView(saveBtn)
        shareBtn = Button(this)
        shareBtn.text = "📤 Share"
        shareBtn.visibility = View.GONE
        shareBtn.setOnClickListener {
            if (saved.isEmpty()) return@setOnClickListener
            val i = Intent(Intent.ACTION_SEND_MULTIPLE)
            i.type = "image/jpeg"
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(saved))
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, "Share"))
        }
        root.addView(shareBtn)

        val sv = ScrollView(this)
        sv.addView(root)
        setContentView(sv)
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != 21 || res != RESULT_OK || data == null) return
        photos.clear()
        val cd = data.clipData
        if (cd != null) {
            for (i in 0 until cd.itemCount) photos.add(cd.getItemAt(i).uri)
        } else {
            data.data?.let { photos.add(it) }
        }
        info.text = "${photos.size} photos தேர்வானது"
        recipe = null
        resetSliders()
        status.text = "ஏற்றுகிறேன்..."
        Thread {
            val b = try { PhotoEngine.decode(this, photos[0], 1000) } catch (e: Throwable) { null }
            h.post {
                if (b == null) { status.text = "Photo-வைப் படிக்க முடியவில்லை"; return@post }
                previewSrc = b
                previewEdit = null
                firstAuto = PhotoEngine.autoExposure(b)
                showingOriginal = false
                img.setImageBitmap(b)
                status.text = "தயார். ✨ AI Pro Edit அழுத்து."
            }
        }.start()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()
    private fun post(m: String) { h.post { status.text = m } }

    private fun busy(on: Boolean) {
        aiBtn.isEnabled = !on
        saveBtn.isEnabled = !on
    }

    private fun resetSliders() { for (s in seeks) s.progress = 100 }

    private fun keyAndModels(): Pair<String, List<String>> {
        val p = getSharedPreferences("moon", 0)
        val key = (p.getString("apikey", "") ?: "").ifBlank { BuildConfig.DEFAULT_KEY }
        val model = p.getString("agentmodel", "gemini-3.6-flash") ?: "gemini-3.6-flash"
        return Pair(key, listOf(model, "gemini-3.8-flash", "gemini-3.5-flash").distinct())
    }

    private fun b64(b: Bitmap): String {
        val bo = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 85, bo)
        return Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)
    }

    private fun finalRecipe(): Recipe {
        val r = (recipe ?: Recipe()).copy()
        fun dl(i: Int) = (seeks[i].progress - 100) / 100f
        r.exposure = (r.exposure + dl(0)).coerceIn(-2f, 2f)
        r.contrast = (r.contrast + dl(1)).coerceIn(-1f, 1f)
        r.saturation = (r.saturation + dl(2)).coerceIn(-1f, 1f)
        r.temperature = (r.temperature + dl(3)).coerceIn(-1f, 1f)
        r.sharpen = (r.sharpen + dl(4) * 0.5f).coerceIn(0f, 1f)
        r.vignette = (r.vignette + dl(5) * 0.5f).coerceIn(0f, 1f)
        return r
    }

    private fun rerender() {
        val src = previewSrc ?: return
        if (recipe == null) return
        val r = finalRecipe()
        val t = ++token
        exec.execute {
            if (t != token) return@execute
            val out = try { PhotoEngine.render(src, r) } catch (e: Throwable) { null }
            h.post {
                if (t == token && out != null) {
                    previewEdit = out
                    if (!showingOriginal) img.setImageBitmap(out)
                }
            }
        }
    }

    private fun aiEdit() {
        val src = previewSrc
        if (src == null) { toast("முதலில் photo தேர்வு செய்"); return }
        busy(true)
        val style = PhotoEngine.styles[styleSp.selectedItemPosition]
        val asp = aspVals[aspSp.selectedItemPosition]
        val nt = note.text.toString().trim()
        val (key, models) = keyAndModels()
        Thread {
            val r = PhotoDirector.recipe(key, models, style, asp, nt, b64(src), firstAuto) { post(it) }
            h.post {
                recipe = r
                resetSliders()
                status.text = "✅ ${r.look}: ${r.analysis}"
                showingOriginal = false
                busy(false)
                rerender()
            }
        }.start()
    }

    private fun saveJpeg(b: Bitmap): Uri? {
        val v = ContentValues()
        v.put(MediaStore.Images.Media.DISPLAY_NAME, "moon_${System.nanoTime()}.jpg")
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MoonAI")
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return null
        contentResolver.openOutputStream(uri)?.use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        return uri
    }

    private fun saveAll() {
        val base = recipe
        if (base == null) { toast("முதலில் ✨ AI Pro Edit செய்"); return }
        val maxSide = listOf(1600, 2400, 3200)[qSp.selectedItemPosition]
        val r0 = finalRecipe()
        val same = sameLook.isChecked
        val style = PhotoEngine.styles[styleSp.selectedItemPosition]
        val asp = aspVals[aspSp.selectedItemPosition]
        val nt = note.text.toString().trim()
        val (key, models) = keyAndModels()
        busy(true)
        saved.clear()
        shareBtn.visibility = View.GONE
        Thread {
            for ((i, u) in photos.withIndex()) {
                try {
                    post("Photo ${i + 1}/${photos.size} edit நடக்கிறது...")
                    val bmp = PhotoEngine.decode(this, u, maxSide) ?: continue
                    val r: Recipe
                    if (i == 0) {
                        r = r0
                    } else if (same) {
                        r = r0.copy()
                        r.exposure = (r0.exposure + (PhotoEngine.autoExposure(bmp) - firstAuto) * 0.8f).coerceIn(-2f, 2f)
                    } else {
                        val small = Bitmap.createScaledBitmap(bmp, 1000, maxOf(1, 1000 * bmp.height / bmp.width), true)
                        r = PhotoDirector.recipe(key, models, style, asp, nt, b64(small), PhotoEngine.autoExposure(bmp)) { post(it) }
                    }
                    val out = PhotoEngine.render(bmp, r)
                    val su = saveJpeg(out)
                    if (su != null) saved.add(su)
                } catch (e: OutOfMemoryError) {
                    post("நினைவகம் போதவில்லை. தரத்தைக் குறைத்து முயற்சி செய்.")
                } catch (e: Exception) {
                    post("பிழை: ${e.javaClass.simpleName} ${e.message ?: ""}")
                }
            }
            h.post {
                busy(false)
                status.text = if (saved.isEmpty()) "சேமிக்க முடியவில்லை" else "✅ ${saved.size} photos சேமிக்கப்பட்டன → Gallery → Pictures → MoonAI"
                if (saved.isNotEmpty()) shareBtn.visibility = View.VISIBLE
            }
        }.start()
    }

    override fun onDestroy() {
        exec.shutdownNow()
        super.onDestroy()
    }
}
