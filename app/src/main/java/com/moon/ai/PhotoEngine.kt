package com.moon.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class Recipe(
    var exposure: Float = 0f, var contrast: Float = 0f, var highlights: Float = 0f, var shadows: Float = 0f,
    var whites: Float = 0f, var blacks: Float = 0f, var temperature: Float = 0f, var tint: Float = 0f,
    var saturation: Float = 0f, var vibrance: Float = 0f, var clarity: Float = 0f, var sharpen: Float = 0f,
    var vignette: Float = 0f, var grain: Float = 0f, var glow: Float = 0f, var toneStrength: Float = 0f,
    var shadowTint: Int = 0xFF1F5F6B.toInt(), var highlightTint: Int = 0xFFFFA040.toInt(),
    var crop: String = "original", var cropX: Float = 0.5f, var cropY: Float = 0.5f, var straighten: Float = 0f,
    var look: String = "", var analysis: String = ""
)

object PhotoEngine {

    val styles = listOf(
        "Auto Pro (AI தீர்மானிக்கும்)", "Cinematic Teal-Orange", "Portrait Glow", "Moody Dark",
        "Bright & Airy", "B&W Drama", "Vintage Film", "HDR Punch", "YouTube Thumbnail Pop", "Natural Clean"
    )

    fun preset(style: String): Recipe = when {
        style.startsWith("Cinematic") -> Recipe(
            contrast = 0.25f, highlights = -0.2f, shadows = 0.15f, saturation = 0.05f, vibrance = 0.2f,
            clarity = 0.2f, sharpen = 0.3f, vignette = 0.3f, grain = 0.08f, toneStrength = 0.6f,
            temperature = 0.05f, look = "Cinematic"
        )
        style.startsWith("Portrait") -> Recipe(
            exposure = 0.15f, contrast = 0.05f, highlights = -0.2f, shadows = 0.25f, vibrance = 0.15f,
            clarity = -0.25f, glow = 0.35f, sharpen = 0.25f, temperature = 0.08f, vignette = 0.15f, look = "Portrait Glow"
        )
        style.startsWith("Moody") -> Recipe(
            exposure = -0.25f, contrast = 0.3f, highlights = -0.3f, shadows = -0.1f, blacks = -0.2f,
            saturation = -0.15f, clarity = 0.3f, vignette = 0.5f, grain = 0.1f, toneStrength = 0.35f, look = "Moody"
        )
        style.startsWith("Bright") -> Recipe(
            exposure = 0.35f, contrast = -0.1f, highlights = -0.2f, shadows = 0.4f, whites = 0.2f, blacks = 0.15f,
            saturation = -0.05f, vibrance = 0.2f, temperature = 0.05f, clarity = -0.05f, glow = 0.15f, look = "Bright & Airy"
        )
        style.startsWith("B&W") -> Recipe(
            saturation = -1f, contrast = 0.35f, clarity = 0.45f, sharpen = 0.4f, vignette = 0.4f,
            grain = 0.15f, blacks = -0.2f, whites = 0.15f, look = "B&W Drama"
        )
        style.startsWith("Vintage") -> Recipe(
            temperature = 0.15f, tint = 0.05f, contrast = -0.1f, blacks = 0.35f, saturation = -0.2f,
            grain = 0.3f, vignette = 0.35f, toneStrength = 0.5f,
            shadowTint = 0xFF2A4B5A.toInt(), highlightTint = 0xFFF2C48D.toInt(), look = "Vintage Film"
        )
        style.startsWith("HDR") -> Recipe(
            contrast = 0.3f, highlights = -0.5f, shadows = 0.5f, clarity = 0.6f, sharpen = 0.5f,
            saturation = 0.15f, vibrance = 0.35f, look = "HDR Punch"
        )
        style.startsWith("YouTube") -> Recipe(
            exposure = 0.1f, contrast = 0.35f, saturation = 0.3f, vibrance = 0.4f, clarity = 0.45f,
            sharpen = 0.6f, vignette = 0.2f, whites = 0.15f, crop = "16:9", look = "Thumbnail Pop"
        )
        else -> Recipe(
            contrast = 0.1f, highlights = -0.1f, shadows = 0.15f, vibrance = 0.15f, sharpen = 0.25f, look = "Natural Clean"
        )
    }

    fun aspect(c: String): Float? = when (c) {
        "1:1" -> 1f
        "4:5" -> 0.8f
        "9:16" -> 0.5625f
        "16:9" -> 1.7777778f
        "3:4" -> 0.75f
        else -> null
    }

    fun decode(ctx: Context, uri: Uri, maxSide: Int): Bitmap? {
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0) return null
        var ss = 1
        while (max(o.outWidth, o.outHeight) / (ss * 2) >= maxSide) ss *= 2
        val o2 = BitmapFactory.Options()
        o2.inSampleSize = ss
        var b: Bitmap = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
        val orient = try {
            ctx.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) { ExifInterface.ORIENTATION_NORMAL }
        val deg = when (orient) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (deg != 0f) {
            val m = Matrix()
            m.postRotate(deg)
            b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        }
        val mx = max(b.width, b.height)
        if (mx > maxSide) {
            val k = maxSide.toFloat() / mx
            b = Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
        }
        return b
    }

    fun autoExposure(b: Bitmap): Float {
        val s = Bitmap.createScaledBitmap(b, 64, max(1, 64 * b.height / b.width), true)
        val px = IntArray(s.width * s.height)
        s.getPixels(px, 0, s.width, 0, 0, s.width, s.height)
        var sum = 0.0
        for (p in px) sum += (0.299 * ((p shr 16) and 255) + 0.587 * ((p shr 8) and 255) + 0.114 * (p and 255)) / 255.0
        val mean = (sum / px.size).coerceIn(0.05, 0.95)
        return (ln(0.45 / mean) / ln(2.0) * 0.8).toFloat().coerceIn(-1.2f, 1.2f)
    }

    fun render(src: Bitmap, r: Recipe): Bitmap = enhance(geometry(src, r), r)

    private fun geometry(src: Bitmap, r: Recipe): Bitmap {
        var b = src
        if (abs(r.straighten) > 0.05f) {
            val a = Math.toRadians(r.straighten.toDouble())
            val w = b.width
            val h = b.height
            val s = (cos(abs(a)) + sin(abs(a)) * max(w.toDouble() / h, h.toDouble() / w)).toFloat()
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val m = Matrix()
            m.postRotate(r.straighten, w / 2f, h / 2f)
            m.postScale(s, s, w / 2f, h / 2f)
            Canvas(out).drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            b = out
        }
        val ratio = aspect(r.crop)
        if (ratio != null) {
            val w = b.width
            val h = b.height
            var cw = w
            var ch = h
            if (w.toFloat() / h > ratio) cw = (h * ratio).toInt() else ch = (w / ratio).toInt()
            cw = cw.coerceIn(1, w)
            ch = ch.coerceIn(1, h)
            val x = ((w - cw) * r.cropX.coerceIn(0f, 1f)).toInt()
            val y = ((h - ch) * r.cropY.coerceIn(0f, 1f)).toInt()
            b = Bitmap.createBitmap(b, x, y, cw, ch)
        }
        return b
    }

    private fun tone(x0: Float, r: Recipe, mul: Float): Float {
        var x = x0 * mul * 2f.pow(r.exposure * 0.7f)
        val bp = -r.blacks * 0.1f
        val wp = r.whites * 0.1f
        x = ((x - bp) / (1f - wp - bp)).coerceIn(0f, 1f)
        val sh = 1f - x
        x += r.shadows * 0.3f * sh * sh * sh * (x + 0.12f)
        x += r.highlights * 0.3f * x * x * x * (1.12f - x)
        x = x.coerceIn(0f, 1f)
        val s = x * x * (3f - 2f * x)
        x += r.contrast * (s - x)
        return x.coerceIn(0f, 1f)
    }

    private fun boxBlur(src: FloatArray, out: FloatArray, tmp: FloatArray, w: Int, h: Int, rad: Int) {
        val win = (2 * rad + 1).toFloat()
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (i in -rad..rad) sum += src[row + i.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                tmp[row + x] = sum / win
                val add = (x + rad + 1).coerceAtMost(w - 1)
                val sub = (x - rad).coerceAtLeast(0)
                sum += src[row + add] - src[row + sub]
            }
        }
        for (x in 0 until w) {
            var sum = 0f
            for (i in -rad..rad) sum += tmp[i.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                out[y * w + x] = sum / win
                val add = (y + rad + 1).coerceAtMost(h - 1)
                val sub = (y - rad).coerceAtLeast(0)
                sum += tmp[add * w + x] - tmp[sub * w + x]
            }
        }
    }

    private fun enhance(bm: Bitmap, r: Recipe): Bitmap {
        val w = bm.width
        val h = bm.height
        val n = w * h
        val px = IntArray(n)
        bm.getPixels(px, 0, w, 0, 0, w, h)

        val tr = 1f + 0.18f * r.temperature
        val tb = 1f - 0.18f * r.temperature
        val tg = 1f - 0.10f * r.tint
        val lr = FloatArray(256)
        val lg = FloatArray(256)
        val lb = FloatArray(256)
        for (i in 0 until 256) {
            val x = i / 255f
            lr[i] = tone(x, r, tr) * 255f
            lg[i] = tone(x, r, tg) * 255f
            lb[i] = tone(x, r, tb) * 255f
        }
        val sat = r.saturation
        val vib = r.vibrance
        val ts = r.toneStrength
        val sr = ((r.shadowTint shr 16) and 255).toFloat()
        val sg = ((r.shadowTint shr 8) and 255).toFloat()
        val sb = (r.shadowTint and 255).toFloat()
        val hr = ((r.highlightTint shr 16) and 255).toFloat()
        val hg = ((r.highlightTint shr 8) and 255).toFloat()
        val hb = (r.highlightTint and 255).toFloat()

        for (i in 0 until n) {
            val p = px[i]
            var rr = lr[(p shr 16) and 255]
            var gg = lg[(p shr 8) and 255]
            var bb = lb[p and 255]
            val l255 = 0.299f * rr + 0.587f * gg + 0.114f * bb
            if (sat != 0f || vib != 0f) {
                val mx = max(rr, max(gg, bb))
                val mn = min(rr, min(gg, bb))
                val s0 = if (mx > 1f) (mx - mn) / mx else 0f
                val k = (1f + sat + vib * (1f - s0)).coerceAtLeast(0f)
                rr = l255 + (rr - l255) * k
                gg = l255 + (gg - l255) * k
                bb = l255 + (bb - l255) * k
            }
            if (ts > 0f) {
                val l = l255 / 255f
                val ws = (1f - l) * (1f - l) * ts * 0.3f
                val wh = l * l * ts * 0.3f
                rr += (sr - rr) * ws + (hr - rr) * wh
                gg += (sg - gg) * ws + (hg - gg) * wh
                bb += (sb - bb) * ws + (hb - bb) * wh
            }
            px[i] = (0xFF shl 24) or (rr.toInt().coerceIn(0, 255) shl 16) or
                (gg.toInt().coerceIn(0, 255) shl 8) or bb.toInt().coerceIn(0, 255)
        }

        val needDetail = r.clarity != 0f || r.sharpen != 0f || r.glow != 0f
        var lum = FloatArray(0)
        var bSmall = FloatArray(0)
        var bBig = FloatArray(0)
        if (needDetail) {
            lum = FloatArray(n)
            for (i in 0 until n) {
                val p = px[i]
                lum[i] = (0.299f * ((p shr 16) and 255) + 0.587f * ((p shr 8) and 255) + 0.114f * (p and 255)) / 255f
            }
            val tmp = FloatArray(n)
            bSmall = FloatArray(n)
            bBig = FloatArray(n)
            boxBlur(lum, bSmall, tmp, w, h, 2)
            boxBlur(lum, bBig, tmp, w, h, max(8, max(w, h) / 90))
        }

        val vig = r.vignette
        val gr = r.grain
        var seed = 0x2545F491
        val cx = w / 2f
        val cy = h / 2f
        for (y in 0 until h) {
            val dy = (y - cy) / cy
            for (x in 0 until w) {
                val i = y * w + x
                val p = px[i]
                var rr = ((p shr 16) and 255).toFloat()
                var gg = ((p shr 8) and 255).toFloat()
                var bb = (p and 255).toFloat()
                if (needDetail) {
                    val l = lum[i]
                    val mid = 1f - abs(2f * l - 1f)
                    var d = r.clarity * (l - bBig[i]) * (0.4f + 0.6f * mid) * 0.9f +
                        r.sharpen * (l - bSmall[i]) * 1.3f +
                        r.glow * (bBig[i] - l) * 0.5f
                    d *= 255f
                    rr += d
                    gg += d
                    bb += d
                }
                if (vig > 0f) {
                    val dx = (x - cx) / cx
                    val dist = sqrt(dx * dx + dy * dy) / 1.4142f
                    val t = ((dist - 0.35f) / 0.65f).coerceIn(0f, 1f)
                    val f = 1f - vig * t * t * (3f - 2f * t)
                    rr *= f
                    gg *= f
                    bb *= f
                }
                if (gr > 0f) {
                    seed = seed xor (seed shl 13)
                    seed = seed xor (seed ushr 17)
                    seed = seed xor (seed shl 5)
                    val nz = ((seed and 0xFF) - 128) / 128f
                    val lm = (rr + gg + bb) / 765f
                    val add = nz * gr * 22f * (1f - abs(2f * lm - 1f) * 0.6f)
                    rr += add
                    gg += add
                    bb += add
                }
                px[i] = (0xFF shl 24) or (rr.toInt().coerceIn(0, 255) shl 16) or
                    (gg.toInt().coerceIn(0, 255) shl 8) or bb.toInt().coerceIn(0, 255)
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }
}
