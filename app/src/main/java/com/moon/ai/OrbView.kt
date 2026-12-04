package com.moon.ai

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View

/** state: 0 idle, 1 listening, 2 thinking, 3 speaking */
class OrbView(c: Context) : View(c) {
    var state = 0
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pulse = 0f

    init {
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val base = width / 2f * 0.62f
        val r = base * (1f + if (state == 0) 0.03f * pulse else 0.22f * pulse)
        val color = when (state) {
            0 -> 0xFF7C8CFF.toInt()
            1 -> 0xFF4CAF50.toInt()
            2 -> 0xFFFFC107.toInt()
            else -> 0xFFE040FB.toInt()
        }
        paint.shader = RadialGradient(
            cx, cy, r,
            intArrayOf(0xCCFFFFFF.toInt(), (color and 0xFFFFFF) or 0x99000000.toInt()),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, paint)
    }
}
