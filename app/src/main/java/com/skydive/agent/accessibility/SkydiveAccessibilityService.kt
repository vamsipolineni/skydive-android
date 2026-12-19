package com.skydive.agent.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

class SkydiveAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // State is pulled on demand by the agent loop to keep CPU and battery low.
    }

    override fun onInterrupt() {
        // No continuous feedback stream to interrupt.
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    fun getScreenMetrics(): Pair<Int, Int> {
        val dm = resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    /**
     * Captures a compact serialized UI hierarchy of the active window.
     * Coordinates are reported in screen pixels alongside labels and clickable flags.
     */
    fun dumpUiTree(maxNodes: Int = 90): String {
        val root = rootInActiveWindow ?: return "(no active window)"
        val pkg = root.packageName?.toString() ?: "unknown"
        val (w, h) = getScreenMetrics()
        val sb = StringBuilder()
        sb.append("Package: ").append(pkg).append(" | Screen: ").append(w).append("x").append(h).append("\n")

        var count = 0
        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || count >= maxNodes) return
            val rect = Rect()
            node.getBoundsInScreen(rect)

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val viewId = node.viewIdResourceName?.substringAfterLast("/")?.orEmpty().orEmpty()
            val isActionable = node.isClickable || node.isEditable || node.isScrollable || node.isCheckable
            val hasInfo = text.isNotEmpty() || desc.isNotEmpty() || isActionable

            val isOnScreen = rect.width() > 0 && rect.height() > 0 &&
                rect.right > 0 && rect.bottom > 0 && rect.left < w && rect.top < h

            if (hasInfo && isOnScreen && node.isVisibleToUser) {
                count++
                val flags = buildList {
                    if (node.isClickable) add("click")
                    if (node.isEditable) add("edit")
                    if (node.isScrollable) add("scroll")
                    if (node.isCheckable) add(if (node.isChecked) "checked" else "unchecked")
                }.joinToString(",")

                val cls = node.className?.toString()?.substringAfterLast(".") ?: "View"
                val cx = rect.centerX()
                val cy = rect.centerY()
                sb.append("[$count] $cls")
                if (flags.isNotEmpty()) sb.append("($flags)")
                if (text.isNotEmpty()) sb.append(" text=\"${text.take(60).replace("\n", " ")}\"")
                if (desc.isNotEmpty() && desc != text) sb.append(" desc=\"${desc.take(60).replace("\n", " ")}\"")
                if (viewId.isNotEmpty()) sb.append(" id=$viewId")
                sb.append(" @(${cx},${cy}) box=[${rect.left},${rect.top},${rect.right},${rect.bottom}]\n")
            }

            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                traverse(child, depth + 1)
                if (count >= maxNodes) break
            }
        }

        traverse(root, 0)
        return sb.toString()
    }

    /**
     * Takes a screenshot on Android 11+ via AccessibilityService.takeScreenshot(),
     * downscales it to keep payload size and latency low, and returns Base64 JPEG.
     * Returns null if unsupported or blocked (e.g. FLAG_SECURE screens).
     */
    suspend fun captureScreenshotBase64(maxWidth: Int = 720, quality: Int = 65): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        try {
                            val hardwareBuffer = screenshot.hardwareBuffer
                            val colorSpace = screenshot.colorSpace
                            val rawBitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                            val softwareBitmap = rawBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                            hardwareBuffer.close()
                            rawBitmap?.recycle()

                            if (softwareBitmap == null) {
                                cont.resume(null)
                                return
                            }

                            val scaled = if (softwareBitmap.width > maxWidth) {
                                val ratio = maxWidth.toFloat() / softwareBitmap.width
                                val targetH = (softwareBitmap.height * ratio).toInt().coerceAtLeast(1)
                                Bitmap.createScaledBitmap(softwareBitmap, maxWidth, targetH, true).also {
                                    if (it !== softwareBitmap) softwareBitmap.recycle()
                                }
                            } else {
                                softwareBitmap
                            }

                            val out = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                            scaled.recycle()
                            val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                            cont.resume(b64)
                        } catch (_: Exception) {
                            cont.resume(null)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        cont.resume(null)
                    }
                }
            )
        }
    }

    suspend fun tap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        return dispatchGestureAsync(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 350L): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(100L, 1500L))
        return dispatchGestureAsync(GestureDescription.Builder().addStroke(stroke).build())
    }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditable(root)
            ?: return false

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val found = findFirstEditable(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    fun pressBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun pressHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun openRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    private suspend fun dispatchGestureAsync(gesture: GestureDescription): Boolean {
        return suspendCancellableCoroutine { cont ->
            val accepted = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!accepted && cont.isActive) {
                cont.resume(false)
            }
        }
    }

    companion object {
        @Volatile
        var instance: SkydiveAccessibilityService? = null
            private set

        val isConnected: Boolean
            get() = instance != null
    }
}
