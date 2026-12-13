package com.moon.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream

object Cards {
    fun make(ctx: Context, text: String, w: Int, h: Int, title: Boolean, white: Boolean, name: String): Uri {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(if (white) Color.WHITE else Color.BLACK)
        if (text.isNotBlank()) {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG)
            p.color = Color.WHITE
            p.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            p.textSize = minOf(w, h) * (if (title) 0.15f else 0.085f)
            p.letterSpacing = if (title) 0.22f else 0.12f
            val tw = (w * 0.82f).toInt()
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, p, tw)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            c.save()
            c.translate((w - tw) / 2f, (h - layout.height) / 2f)
            layout.draw(c)
            c.restore()
        }
        val f = File(ctx.cacheDir, "$name.png")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return Uri.fromFile(f)
    }
}
