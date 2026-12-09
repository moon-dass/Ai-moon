package com.moon.ai

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

/** state: 0 idle, 1 listening, 2 thinking, 3 speaking. shape: 0 orb, 1 moon, 2 ring, 3 crystal */
class OrbView(c: Context) : View(c) {
    var state = 0
        set(v) { field = v; invalidate() }

    private val shape = c.getSharedPreferences("moon", 0).getInt("orbstyle", 1)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var t = 0f
    private var pulse = 0f
    private val twoPi = 6.2831855f

    init {
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                t = it.animatedValue as Float
                pulse = (sin(t * twoPi * 2f) + 1f) / 2f
                invalidate()
            }
            start()
        }
    }

    private fun stateColor(): Int = when (state) {
        0 -> 0xFF7C8CFF.toInt()
        1 -> 0xFF4CAF50.toInt()
        2 -> 0xFFFFC107.toInt()
        else -> 0xFFE040FB.toInt()
    }

    private fun alpha(c: Int, a: Int): Int = (c and 0xFFFFFF) or (a shl 24)

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val u = width / 2f
        val col = stateColor()
        val amp = if (state == 0) 0.04f else 0.2f
        val s = 1f + amp * pulse
        when (shape) {
            1 -> drawMoon(canvas, cx, cy, u * 0.6f * s, col)
            2 -> drawRing(canvas, cx, cy, u * 0.6f * s, col)
            3 -> drawHex(canvas, cx, cy, u * 0.6f * s, col)
            else -> drawOrb(canvas, cx, cy, u * 0.62f * s, col)
        }
    }

    private fun drawOrb(c: Canvas, cx: Float, cy: Float, r: Float, col: Int) {
        fill.shader = RadialGradient(cx, cy, r, intArrayOf(0xCCFFFFFF.toInt(), alpha(col, 0x99)), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, fill)
        fill.shader = null
    }

    private fun drawMoon(c: Canvas, cx: Float, cy: Float, r: Float, col: Int) {
        fill.shader = RadialGradient(cx, cy, r * 1.5f, intArrayOf(alpha(col, 130), alpha(col, 0)), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * 1.5f, fill)
        val moon = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
        val cut = Path().apply { addCircle(cx + r * 0.45f, cy - r * 0.2f, r * 0.82f, Path.Direction.CW) }
        moon.op(cut, Path.Op.DIFFERENCE)
        fill.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, 0xFFFFFFFF.toInt(), alpha(col, 255), Shader.TileMode.CLAMP)
        c.drawPath(moon, fill)
        fill.shader = null
        fill.color = alpha(col, 255)
        c.drawCircle(cx + r * 0.5f, cy - r * 0.1f, r * 0.11f * (0.6f + pulse), fill)
    }

    private fun drawRing(c: Canvas, cx: Float, cy: Float, r: Float, col: Int) {
        line.strokeWidth = r * 0.12f
        line.color = alpha(col, 210)
        c.drawCircle(cx, cy, r, line)
        fill.shader = RadialGradient(cx, cy, r * 0.6f, intArrayOf(0xDDFFFFFF.toInt(), alpha(col, 90)), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * 0.55f, fill)
        fill.shader = null
        val a = t * twoPi
        fill.color = 0xFFFFFFFF.toInt()
        c.drawCircle(cx + r * cos(a), cy + r * sin(a), r * 0.14f, fill)
        fill.color = alpha(col, 255)
        c.drawCircle(cx + r * cos(a + 3.1415927f), cy + r * sin(a + 3.1415927f), r * 0.09f, fill)
    }

    private fun hex(cx: Float, cy: Float, r: Float, rot: Float): Path {
        val p = Path()
        for (i in 0 until 6) {
            val a = rot + i * 1.0471976f
            val x = cx + r * cos(a)
            val y = cy + r * sin(a)
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        return p
    }

    private fun drawHex(c: Canvas, cx: Float, cy: Float, r: Float, col: Int) {
        line.strokeWidth = r * 0.1f
        line.color = alpha(col, 230)
        c.drawPath(hex(cx, cy, r, t * twoPi * 0.5f), line)
        fill.shader = RadialGradient(cx, cy, r * 0.7f, intArrayOf(0xEEFFFFFF.toInt(), alpha(col, 160)), null, Shader.TileMode.CLAMP)
        c.drawPath(hex(cx, cy, r * 0.6f, -t * twoPi * 0.5f), fill)
        fill.shader = null
    }
}
