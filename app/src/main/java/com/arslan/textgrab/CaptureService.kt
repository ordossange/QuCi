package com.arslan.textgrab

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine

class ScreenText(val text: String, val bounds: RectF)

class CaptureService : AccessibilityService() {
    override fun onServiceConnected() {
        instance.value = this
        ScreenCapture.prewarm(this)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance.value = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance.value = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    // Exact visible text of the current screen in natural reading order, straight
    // from the accessibility node tree (like "全局复制" style apps).
    fun readScreenTexts(): List<ScreenText> {
        val out = ArrayList<ScreenText>()
        val selfPackage = packageName
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 50) return
            val text = node.text?.toString()?.trim()
            if (!text.isNullOrEmpty() && node.isVisibleToUser) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.width() > 0 && rect.height() > 0) {
                    out.add(ScreenText(text, RectF(rect)))
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        runCatching {
            for (window in windows) {
                val root = window.root ?: continue
                if (root.packageName == selfPackage) continue
                walk(root, 0)
            }
        }
        return out
    }

    // Package name of the app the user is currently looking at (the focused window).
    fun foregroundPackage(): String? {
        return runCatching {
            val self = packageName
            windows.firstOrNull { it.isFocused }?.root?.packageName?.toString()
                ?: windows.firstOrNull { it.root != null && it.root.packageName?.toString() != self }
                    ?.root?.packageName?.toString()
        }.getOrNull()
    }

    @RequiresApi(30)
    suspend fun capture(): Bitmap? = suspendCancellableCoroutine { continuation ->
        val callback = object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                val format = screenshot.hardwareBuffer.format
                val cs = screenshot.colorSpace
                val bitmap = runCatching {
                    screenshot.hardwareBuffer.use { buffer ->
                        val hardware = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                        hardware?.copy(Bitmap.Config.ARGB_8888, false).also { hardware?.recycle() }
                    }
                }.getOrNull()
                android.util.Log.d(
                    "TextGrab",
                    "Capture: ok=${bitmap != null} size=${bitmap?.width}x${bitmap?.height} " +
                        "format=$format colorSpace=$cs"
                )
                bitmap?.let { b ->
                    runCatching {
                        val samples = listOf(
                            b.getPixel(b.width / 4, b.height / 2),
                            b.getPixel(b.width / 2, b.height / 2),
                            b.getPixel(3 * b.width / 4, b.height / 2)
                        )
                        android.util.Log.d("TextGrab", "Capture: mid pixels=$samples")
                    }
                }
                continuation.resume(bitmap)
            }

            override fun onFailure(errorCode: Int) {
                android.util.Log.w("TextGrab", "Capture: failed errorCode=$errorCode")
                continuation.resume(null)
            }
        }
        runCatching { takeScreenshot(Display.DEFAULT_DISPLAY, Dispatchers.IO.asExecutor(), callback) }
            .onFailure { continuation.resume(null) }
    }

    companion object {
        val instance = MutableStateFlow<CaptureService?>(null)
    }
}
