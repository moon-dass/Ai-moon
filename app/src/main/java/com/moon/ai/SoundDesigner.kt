package com.moon.ai

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

object SoundDesigner {
    private const val SR = 44100
    private const val TWO_PI = 6.283185307179586

    fun render(plan: Plan, totalMs: Long, out: File, bed: Boolean): File {
        val n = (totalMs * SR / 1000).toInt().coerceAtLeast(SR)
        val buf = FloatArray(n)
        val rnd = Random(7)
        val total = n / SR.toDouble()

        val hits = ArrayList<Double>()
        val cuts = ArrayList<Double>()
        var t = 0.0
        for (x in plan.items) {
            if (x is Shot && x.flash) t += Director.FLASH_MS / 1000.0
            val isHit = when (x) {
                is Card -> x.hit
                is Shot -> x.hit
            }
            if (isHit) hits.add(t)
            if (x is Shot && x.outMs() < 1200) cuts.add(t)
            t += x.outMs() / 1000.0
        }

        val params: Pair<Double, DoubleArray> = when (plan.mood) {
            "epic" -> Pair(55.0, doubleArrayOf(1.0, 1.5, 2.0, 3.0))
            "dark" -> Pair(41.2, doubleArrayOf(1.0, 1.189, 1.5, 2.0))
            "tense" -> Pair(49.0, doubleArrayOf(1.0, 1.06, 1.5, 2.12))
            "emotional" -> Pair(65.4, doubleArrayOf(1.0, 1.2, 1.5, 2.0, 2.4))
            "mystery" -> Pair(58.3, doubleArrayOf(1.0, 1.12, 1.5, 1.78))
            "uplifting" -> Pair(65.4, doubleArrayOf(1.0, 1.25, 1.5, 2.0))
            "scifi" -> Pair(55.0, doubleArrayOf(1.0, 1.5, 2.0, 2.01))
            "horror" -> Pair(36.7, doubleArrayOf(1.0, 1.06, 1.41, 2.0))
            "comedy" -> Pair(130.8, doubleArrayOf(1.0, 1.25, 1.5))
            else -> Pair(49.0, doubleArrayOf(1.0, 1.5, 2.0))
        }
        val root = params.first
        val ratios = params.second
        val gaps = hits.filter { it > 2.5 }

        if (bed) {
            val padGain = if (plan.mood == "comedy") 0.05 else 0.16
            for (i in 0 until n) {
                val ts = i / SR.toDouble()
                var gain = 0.45 + 0.55 * ts / total
                for (hh in gaps) if (ts > hh - 0.45 && ts < hh) gain = 0.0
                if (gain == 0.0) continue
                var s = 0.0
                for ((k, r) in ratios.withIndex()) {
                    s += sin(TWO_PI * root * 2.0 * r * ts + k) * (1.0 / (k + 1.5))
                }
                val trem = 0.8 + 0.2 * sin(TWO_PI * 0.2 * ts)
                buf[i] += (s * gain * trem * padGain).toFloat()
            }
            val beat = 60.0 / plan.bpm
            when (plan.mood) {
                "epic", "hype", "tense", "scifi", "comedy" -> {
                    var bt = beat
                    while (bt < total - 0.5) {
                        val ramp = 0.25 + 0.75 * bt / total
                        val b = bt
                        if (gaps.none { b > it - 0.45 && b < it }) kick(buf, bt, (0.35 * ramp).toFloat())
                        bt += if (plan.mood == "tense") beat / 2 else beat
                    }
                }
                "horror", "emotional", "mystery", "dark" -> {
                    var bt = 1.0
                    while (bt < total - 0.5) {
                        kick(buf, bt, 0.3f)
                        kick(buf, bt + 0.28, 0.2f)
                        bt += 1.4
                    }
                }
            }
        }

        for (h in hits) {
            val rd = if (h > 2.2) 2.0 else h * 0.8
            if (h > 0.6) riser(buf, h, rd, 0.5f, rnd)
            boom(buf, h, 0.9f, rnd)
        }
        for (c in cuts.take(60)) {
            if (c > 0.3) riser(buf, c, 0.25, 0.25f, rnd)
        }

        val d1 = (0.083 * SR).toInt()
        val d2 = (0.151 * SR).toInt()
        for (i in d1 until n) buf[i] += 0.28f * buf[i - d1]
        for (i in d2 until n) buf[i] += 0.22f * buf[i - d2]

        val fadeIn = (1.2 * SR).toInt()
        val fadeOut = (1.2 * SR).toInt()
        for (i in 0 until minOf(fadeIn, n)) buf[i] *= i / fadeIn.toFloat()
        for (i in 0 until minOf(fadeOut, n)) buf[n - 1 - i] *= i / fadeOut.toFloat()

        var peak = 0.001f
        for (v in buf) peak = max(peak, abs(v))
        val k = 0.85f / peak

        val data = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) {
            val v = (buf[i] * k * 32767f).toInt().coerceIn(-32768, 32767)
            data.putShort(v.toShort())
        }
        FileOutputStream(out).use { o ->
            val hd = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            hd.put("RIFF".toByteArray())
            hd.putInt(36 + n * 2)
            hd.put("WAVE".toByteArray())
            hd.put("fmt ".toByteArray())
            hd.putInt(16)
            hd.putShort(1.toShort())
            hd.putShort(1.toShort())
            hd.putInt(SR)
            hd.putInt(SR * 2)
            hd.putShort(2.toShort())
            hd.putShort(16.toShort())
            hd.put("data".toByteArray())
            hd.putInt(n * 2)
            o.write(hd.array())
            o.write(data.array())
        }
        return out
    }

    private fun kick(buf: FloatArray, t: Double, amp: Float) {
        val s = (t * SR).toInt()
        val len = (0.22 * SR).toInt()
        var ph = 0.0
        for (i in 0 until len) {
            val idx = s + i
            if (idx < 0) continue
            if (idx >= buf.size) break
            val tt = i / SR.toDouble()
            val f = 45.0 + 110.0 * exp(-tt / 0.03)
            ph += TWO_PI * f / SR
            buf[idx] += (sin(ph) * exp(-tt / 0.09) * amp).toFloat()
        }
    }

    private fun boom(buf: FloatArray, t: Double, amp: Float, rnd: Random) {
        val s = (t * SR).toInt()
        val len = (2.2 * SR).toInt()
        var ph = 0.0
        for (i in 0 until len) {
            val idx = s + i
            if (idx < 0) continue
            if (idx >= buf.size) break
            val tt = i / SR.toDouble()
            val f = 34.0 + 90.0 * exp(-tt / 0.07)
            ph += TWO_PI * f / SR
            var v = sin(ph) * exp(-tt / 0.55)
            v += (rnd.nextDouble() * 2 - 1) * exp(-tt / 0.04) * 0.6
            v += sin(TWO_PI * 90.0 * tt) * exp(-tt / 0.18) * 0.5
            buf[idx] += (v * amp).toFloat()
        }
    }

    private fun riser(buf: FloatArray, endT: Double, dur: Double, amp: Float, rnd: Random) {
        val e = (endT * SR).toInt()
        val len = (dur * SR).toInt()
        if (len <= 0) return
        val s = e - len
        var y = 0.0
        for (i in 0 until len) {
            val idx = s + i
            if (idx < 0 || idx >= buf.size) continue
            val p = i / len.toDouble()
            val a = 0.02 + 0.6 * p * p
            y += a * ((rnd.nextDouble() * 2 - 1) - y)
            buf[idx] += (y * p * p * amp * 3).toFloat()
        }
    }
}
