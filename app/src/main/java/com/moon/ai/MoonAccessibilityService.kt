package com.moon.ai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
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

    fun tap(x: Float, y: Float): Boolean =
        dispatch(Path().apply { moveTo(x, y) }, 60)

    fun longPress(x: Float, y: Float): Boolean =
        dispatch(Path().apply { moveTo(x, y) }, 900)

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, dur: Long): Boolean =
        dispatch(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, dur)

    fun typeText(t: String): Boolean {
        val node = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }
}
