package com.moon.ai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MoonAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: MoonAccessibilityService? = null
    }

    private val exec = Executors.newSingleThreadExecutor()
    @Volatile var lastShotError = 0

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(i: Intent?): Boolean { instance = null; return super.onUnbind(i) }
    override fun onDestroy() { instance = null; super.onDestroy() }

    fun screenshot(cb: (Bitmap?) -> Unit) {
        takeScreenshot(Display.DEFAULT_DISPLAY, exec, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                val bmp = try {
                    Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                } catch (e: Exception) { null }
                try { r.hardwareBuffer.close() } catch (_: Exception) {}
                cb(bmp)
            }
            override fun onFailure(errorCode: Int) { lastShotError = errorCode; cb(null) }
        })
    }

    private fun dispatch(path: Path, dur: Long): Boolean {
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, dur)).build()
        val latch = CountDownLatch(1)
        var ok = false
        dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { ok = true; latch.countDown() }
            override fun onCancelled(d: GestureDescription?) { latch.countDown() }
        }, null)
        latch.await(dur + 2000, TimeUnit.MILLISECONDS)
        return ok
    }

    fun tap(x: Float, y: Float): Boolean = dispatch(Path().apply { moveTo(x, y) }, 60)

    fun longPress(x: Float, y: Float): Boolean = dispatch(Path().apply { moveTo(x, y) }, 900)

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, dur: Long): Boolean =
        dispatch(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, dur)

    fun typeText(t: String): Boolean {
        val node = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /** திரையில் தெரியும் பொத்தான்கள் மற்றும் எழுத்துகளின் பட்டியல் (0-1000 அளவில்). */
    fun describeScreen(w: Int, h: Int): String {
        val root = rootInActiveWindow ?: return ""
        val sb = StringBuilder()
        var count = 0
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || count >= 70 || depth > 25) return
            val label = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
            if ((label.isNotEmpty() || n.isClickable) && n.isVisibleToUser) {
                val r = Rect()
                n.getBoundsInScreen(r)
                if (r.width() > 0 && r.height() > 0) {
                    val cx = r.centerX() * 1000 / w
                    val cy = r.centerY() * 1000 / h
                    sb.append("[").append(if (n.isClickable) "btn" else "txt")
                        .append(" '").append(label.take(40)).append("' ")
                        .append(cx).append(",").append(cy).append("]\n")
                    count++
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return sb.toString()
    }

    /** பெயர் மூலம் பொத்தானை நேரடியாக அழுத்தும் (coordinates தேவையில்லை). */
    fun clickText(t: String): Boolean {
        if (t.isBlank()) return false
        val root = rootInActiveWindow ?: return false
        val list = root.findAccessibilityNodeInfosByText(t)
        for (n in list) {
            var c: AccessibilityNodeInfo? = n
            var d = 0
            while (c != null && !c.isClickable && d < 6) { c = c.parent; d++ }
            if (c != null && c.isClickable && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        }
        return false
    }
}
