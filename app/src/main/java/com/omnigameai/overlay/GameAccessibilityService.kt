package com.omnigameai.overlay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference

class GameAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        private var instanceRef: WeakReference<GameAccessibilityService>? = null

        @Volatile
        var currentForegroundPackage: String = ""
            private set

        private val ignoredPackages = setOf(
            "android",
            "com.android.systemui",
            "com.google.android.inputmethod.latin",
            "com.miui.securitycenter",
            "com.omnigameai.overlay"
        )

        fun isConnected(): Boolean = instanceRef?.get() != null

        fun tap(x: Float, y: Float, durationMs: Long = 80L): Boolean {
            val svc = instanceRef?.get() ?: return false
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(40L, 2500L))
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            Handler(Looper.getMainLooper()).post {
                svc.dispatchGesture(gesture, null, null)
            }
            return true
        }

        fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 320L): Boolean {
            val svc = instanceRef?.get() ?: return false
            val path = Path().apply {
                moveTo(x1, y1)
                lineTo(x2, y2)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(100L, 2500L))
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            Handler(Looper.getMainLooper()).post {
                svc.dispatchGesture(gesture, null, null)
            }
            return true
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg.isBlank() || pkg in ignoredPackages) return
        if (pkg.contains("inputmethod") || pkg.contains("keyboard")) return
        if (pkg != currentForegroundPackage) {
            currentForegroundPackage = pkg
            OverlayService.onForegroundPackageChanged(this, pkg)
        }
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        super.onDestroy()
        instanceRef = null
    }
}
