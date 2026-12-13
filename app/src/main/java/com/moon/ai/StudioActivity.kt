package com.moon.ai

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs

class StudioActivity : Activity() {

    private val clips = ArrayList<Uri>()
    private var music: Uri? = null
    private val h = Handler(Looper.getMainLooper())
    private var transformer: Transformer? = null
    private val holder = ProgressHolder()
    private var resultUri: Uri? = null

    private lateinit var status: TextView
    private lateinit var bar: ProgressBar
    private lateinit var clipsInfo: TextView
    private lateinit var musicInfo: TextView
    private lateinit var genreSp: Spinner
    private lateinit var lenSp: Spinner
    private lateinit var fmtSp: Spinner
    private lateinit var qSp: Spinner
    private lateinit var note: EditText
    private lateinit var createBtn: Button
    private lateinit var resultRow: LinearLayout

    private fun spinner(items: List<String>, sel: Int): Spinner {
        val sp = Spinner(this)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        sp.setSelection(sel)
        return sp
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val pad = (18 * resources.displayMetrics.density).toInt()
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
        head.text = "🎬 MOON Trailer Studio"
        head.textSize = 24f
        head.gravity = Gravity.CENTER
        root.addView(head)

        label("1. Clips (பல video-க்களைத் தேர்வு செய்யலாம்)")
        val pickClips = Button(this)
        pickClips.text = "🎞 Clips தேர்வு"
        pickClips.isAllCaps = false
        pickClips.setOnClickListener {
            val i = Intent(Intent.ACTION_GET_CONTENT)
            i.type = "video/*"
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            startActivityForResult(i, 11)
        }
        root.addView(pickClips)
        clipsInfo = TextView(this)
        clipsInfo.text = "எதுவும் தேர்வாகவில்லை"
        root.addView(clipsInfo)

        label("2. இசை (விருப்பம்; இல்லையென்றால் MOON தானே இசை உருவாக்கும்)")
        val pickMusic = Button(this)
        pickMusic.text = "🎵 இசை தேர்வு"
        pickMusic.isAllCaps = false
        pickMusic.setOnClickListener {
            val i = Intent(Intent.ACTION_GET_CONTENT)
            i.type = "audio/*"
            i.addCategory(Intent.CATEGORY_OPENABLE)
            startActivityForResult(i, 12)
        }
        root.addView(pickMusic)
        musicInfo = TextView(this)
        musicInfo.text = "MOON இசை பயன்படும்"
        root.addView(musicInfo)

        label("3. Genre")
        val g0 = intent.getStringExtra("genre")?.lowercase().orEmpty()
        val gi = Director.genres.indexOfFirst {
            g0.isNotEmpty() && (it.lowercase().contains(g0) || g0.contains(it.lowercase().substringBefore(' ')))
        }
        genreSp = spinner(Director.genres, maxOf(gi, 0))
        root.addView(genreSp)

        label("4. உன் விருப்பம் (விருப்பம்): உதா. dark, superhero, slow-mo நிறைய")
        note = EditText(this)
        note.hint = "style குறிப்பு"
        root.addView(note)

        label("5. நீளம் / வடிவம் / தரம்")
        lenSp = spinner(listOf("15 வினாடி", "30 வினாடி", "45 வினாடி", "60 வினாடி"), 1)
        fmtSp = spinner(listOf("9:16 Shorts / Reels", "16:9 YouTube", "1:1 Square"), 0)
        qSp = spinner(listOf("540p (வேகம்)", "720p", "1080p (மெதுவாக)"), 0)
        root.addView(lenSp)
        root.addView(fmtSp)
        root.addView(qSp)

        createBtn = Button(this)
        createBtn.text = "🎬 Trailer உருவாக்கு"
        createBtn.isAllCaps = false
        createBtn.setOnClickListener { create() }
        root.addView(createBtn)

        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        bar.max = 100
        root.addView(bar)
        status = TextView(this)
        status.text = ""
        root.addView(status)

        resultRow = LinearLayout(this)
        resultRow.orientation = LinearLayout.HORIZONTAL
        resultRow.visibility = View.GONE
        val play = Button(this)
        play.text = "▶ பார்"
        play.setOnClickListener {
            val u = resultUri
            if (u != null) {
                val i = Intent(Intent.ACTION_VIEW)
                i.setDataAndType(u, "video/mp4")
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(i)
            }
        }
        val share = Button(this)
        share.text = "📤 Share"
        share.setOnClickListener {
            val u = resultUri
            if (u != null) {
                val i = Intent(Intent.ACTION_SEND)
                i.type = "video/mp4"
                i.putExtra(Intent.EXTRA_STREAM, u)
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(i, "Share"))
            }
        }
        resultRow.addView(play, LinearLayout.LayoutParams(0, -2, 1f))
        resultRow.addView(share, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(resultRow)

        val sv = ScrollView(this)
        sv.addView(root)
        setContentView(sv)
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK || data == null) return
        if (req == 11) {
            clips.clear()
            val cd = data.clipData
            if (cd != null) {
                for (i in 0 until cd.itemCount) clips.add(cd.getItemAt(i).uri)
            } else {
                data.data?.let { clips.add(it) }
            }
            clipsInfo.text = "${clips.size} clips தேர்வானது"
        } else if (req == 12) {
            music = data.data
            musicInfo.text = "உங்கள் இசை தேர்வானது"
        }
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()
    private fun post(m: String) { h.post { status.text = m } }
    private fun fail(m: String) { h.post { busy(false); status.text = m } }

    private fun busy(on: Boolean) {
        createBtn.isEnabled = !on
        if (on) { resultRow.visibility = View.GONE; bar.progress = 0 }
    }

    private fun create() {
        if (clips.isEmpty()) { toast("முதலில் clips தேர்வு செய்"); return }
        val genre = Director.genres[genreSp.selectedItemPosition]
        val targetSec = listOf(15, 30, 45, 60)[lenSp.selectedItemPosition]
        val noteText = note.text.toString().trim()
        val fmt = fmtSp.selectedItemPosition
        val sd = listOf(540, 720, 1080)[qSp.selectedItemPosition]
        val w = if (fmt == 0) sd else if (fmt == 1) sd * 16 / 9 else sd
        val hgt = if (fmt == 0) sd * 16 / 9 else sd
        val ww = w and -2
        val hh = hgt and -2
        busy(true)
        val p = getSharedPreferences("moon", 0)
        val key = (p.getString("apikey", "") ?: "").ifBlank { BuildConfig.DEFAULT_KEY }
        val model = p.getString("agentmodel", "gemini-3.6-flash") ?: "gemini-3.6-flash"
        val hasMusic = music != null
        Thread {
            try {
                post("clips ஆய்வு செய்கிறேன்...")
                val infos = analyze()
                if (infos.isEmpty()) { fail("clips-ஐப் படிக்க முடியவில்லை"); return@Thread }
                val models = listOf(model, "gemini-3.8-flash", "gemini-3.5-flash").distinct()
                val plan = Director.plan(key, models, genre, noteText, targetSec, infos) { post(it) }
                val totalMs = plan.totalMs()
                post("இசை மற்றும் sound effects உருவாக்குகிறேன்... (${plan.source})")
                val wav = SoundDesigner.render(plan, totalMs - 150, File(cacheDir, "moon_score.wav"), !hasMusic)
                h.post { export(plan, infos, wav, ww, hh, totalMs, false) }
            } catch (e: Exception) {
                fail("பிழை: ${e.javaClass.simpleName} ${e.message ?: ""}")
            }
        }.start()
    }

    private fun analyze(): List<ClipInfo> {
        val out = ArrayList<ClipInfo>()
        val per = (24 / maxOf(clips.size, 1)).coerceIn(1, 4)
        for (u in clips) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(this, u)
                val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                if (d < 1000) continue
                val fr = ArrayList<Pair<Long, String>>()
                for (k in 0 until per) {
                    val t = d * (2 * k + 1) / (2 * per)
                    val b = r.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                    val sw = 320
                    val sh = maxOf(b.height * sw / b.width, 1)
                    val small = Bitmap.createScaledBitmap(b, sw, sh, true)
                    val bo = ByteArrayOutputStream()
                    small.compress(Bitmap.CompressFormat.JPEG, 55, bo)
                    fr.add(Pair(t, Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)))
                }
                out.add(ClipInfo(u, d, fr))
            } catch (e: Exception) {
            } finally {
                try { r.release() } catch (_: Exception) {}
            }
        }
        return out
    }

    private fun gradeEffects(g: String): List<Effect> {
        val l = ArrayList<Effect>()
        when (g) {
            "teal_orange" -> {
                l.add(RgbAdjustment.Builder().setRedScale(1.08f).setGreenScale(1.0f).setBlueScale(0.95f).build())
                l.add(Contrast(0.18f))
            }
            "noir" -> {
                l.add(RgbFilter.createGrayscaleFilter())
                l.add(Contrast(0.3f))
            }
            "cold" -> {
                l.add(RgbAdjustment.Builder().setRedScale(0.92f).setGreenScale(1.0f).setBlueScale(1.12f).build())
                l.add(Contrast(0.12f))
            }
            "warm" -> {
                l.add(RgbAdjustment.Builder().setRedScale(1.1f).setGreenScale(1.0f).setBlueScale(0.9f).build())
                l.add(Contrast(0.08f))
            }
            "vivid" -> l.add(Contrast(0.2f))
            "horror" -> {
                l.add(RgbAdjustment.Builder().setRedScale(0.95f).setGreenScale(1.0f).setBlueScale(0.95f).build())
                l.add(Contrast(0.25f))
                l.add(Brightness(-0.12f))
            }
        }
        return l
    }

    private fun imageItem(u: Uri, ms: Long, scale: Effect): EditedMediaItem {
        val mi = MediaItem.Builder().setUri(u).setImageDurationMs(ms).build()
        val fx = ArrayList<Effect>()
        fx.add(scale)
        return EditedMediaItem.Builder(mi)
            .setDurationUs(ms * 1000)
            .setFrameRate(30)
            .setEffects(Effects(ArrayList<AudioProcessor>(), fx))
            .build()
    }

    private fun videoItem(u: Uri, s: Shot, grade: String, scale: Effect, safe: Boolean): EditedMediaItem {
        val cc = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(s.startMs)
            .setEndPositionMs(s.startMs + s.durMs)
            .build()
        val mi = MediaItem.Builder().setUri(u).setClippingConfiguration(cc).build()
        val fx = ArrayList<Effect>()
        fx.add(scale)
        if (!safe) {
            if (s.zoom) fx.add(ScaleAndRotateTransformation.Builder().setScale(1.18f, 1.18f).build())
            fx.addAll(gradeEffects(grade))
            if (abs(s.speed - 1f) > 0.02f) fx.add(SpeedChangeEffect(s.speed))
        }
        return EditedMediaItem.Builder(mi)
            .setRemoveAudio(true)
            .setFrameRate(30)
            .setEffects(Effects(ArrayList<AudioProcessor>(), fx))
            .build()
    }

    private fun export(plan: Plan, infos: List<ClipInfo>, wav: File, w: Int, hgt: Int, totalMs: Long, safe: Boolean) {
        status.text = "Render நடக்கிறது... (சில நிமிடங்கள் ஆகலாம்)" + if (safe) " [safe mode]" else ""
        try {
            val scale = Presentation.createForWidthAndHeight(w, hgt, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
            val items = ArrayList<EditedMediaItem>()
            var idx = 0
            for (x in plan.items) {
                idx++
                when (x) {
                    is Card -> {
                        val u = Cards.make(this, x.text, w, hgt, x.title, false, "card_$idx")
                        items.add(imageItem(u, x.durMs, scale))
                    }
                    is Shot -> {
                        if (x.flash && !safe) {
                            val fu = Cards.make(this, "", w, hgt, false, true, "flash_$idx")
                            items.add(imageItem(fu, Director.FLASH_MS, scale))
                        }
                        items.add(videoItem(infos[x.clip].uri, x, plan.grade, scale, safe))
                    }
                }
            }
            val videoSeq = EditedMediaItemSequence(items)
            val scoreItems = ArrayList<EditedMediaItem>()
            scoreItems.add(EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(wav))).build())
            val audioSeq = EditedMediaItemSequence(scoreItems)
            val m = music
            val comp = if (m != null) {
                val cc = MediaItem.ClippingConfiguration.Builder()
                    .setEndPositionMs(maxOf(totalMs - 300, 1000L)).build()
                val mi = MediaItem.Builder().setUri(m).setClippingConfiguration(cc).build()
                val mItems = ArrayList<EditedMediaItem>()
                mItems.add(EditedMediaItem.Builder(mi).setRemoveVideo(true).build())
                Composition.Builder(videoSeq, audioSeq, EditedMediaItemSequence(mItems)).build()
            } else {
                Composition.Builder(videoSeq, audioSeq).build()
            }
            val out = File(cacheDir, "moon_trailer_${System.currentTimeMillis()}.mp4")
            val t = Transformer.Builder(this)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        finishOk(out)
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        transformer = null
                        if (!safe) {
                            status.text = "Effects-ல் சிக்கல் (${exportException.errorCodeName}). Safe mode-ல் மீண்டும் முயல்கிறேன்..."
                            export(plan, infos, wav, w, hgt, totalMs, true)
                        } else {
                            busy(false)
                            status.text = "Render பிழை: ${exportException.errorCodeName} ${exportException.message ?: ""}"
                        }
                    }
                })
                .build()
            transformer = t
            t.start(comp, out.absolutePath)
            poll()
        } catch (e: Exception) {
            busy(false)
            status.text = "Render தொடங்கவில்லை: ${e.javaClass.simpleName} ${e.message ?: ""}"
        }
    }

    private fun poll() {
        val t = transformer ?: return
        val st = t.getProgress(holder)
        if (st == Transformer.PROGRESS_STATE_AVAILABLE) {
            bar.progress = holder.progress
            status.text = "Render ${holder.progress}%"
        }
        h.postDelayed({ if (transformer === t) poll() }, 500)
    }

    private fun finishOk(f: File) {
        transformer = null
        bar.progress = 100
        status.text = "சேமிக்கிறேன்..."
        Thread {
            val u = try { saveToGallery(f) } catch (e: Exception) { null }
            h.post {
                busy(false)
                if (u != null) {
                    resultUri = u
                    status.text = "✅ தயார்! Gallery → Movies → MoonAI"
                    resultRow.visibility = View.VISIBLE
                } else {
                    status.text = "Render முடிந்தது, ஆனால் gallery-ல் சேமிக்க முடியவில்லை: ${f.absolutePath}"
                }
            }
        }.start()
    }

    private fun saveToGallery(f: File): Uri? {
        val v = ContentValues()
        v.put(MediaStore.Video.Media.DISPLAY_NAME, f.name)
        v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/MoonAI")
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v) ?: return null
        contentResolver.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } }
        return uri
    }

    override fun onDestroy() {
        try { transformer?.cancel() } catch (_: Exception) {}
        transformer = null
        super.onDestroy()
    }
}
