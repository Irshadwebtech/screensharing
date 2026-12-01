package com.activityshare.remote.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.activityshare.remote.model.GlobalNavAction

class RemoteControlAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    fun performTap(xNorm: Float, yNorm: Float) {
        if (!ScreenShareService.hostState.value.isSharing) return
        val (w, h) = getScreenDimensions()
        val x = (xNorm.coerceIn(0f, 1f) * w).coerceIn(1f, w - 1f)
        val y = (yNorm.coerceIn(0f, 1f) * h).coerceIn(1f, h - 1f)

        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 50L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    fun performSwipe(
        startXNorm: Float,
        startYNorm: Float,
        endXNorm: Float,
        endYNorm: Float,
        durationMs: Long
    ) {
        if (!ScreenShareService.hostState.value.isSharing) return
        val (w, h) = getScreenDimensions()
        val sx = (startXNorm.coerceIn(0f, 1f) * w).coerceIn(1f, w - 1f)
        val sy = (startYNorm.coerceIn(0f, 1f) * h).coerceIn(1f, h - 1f)
        val ex = (endXNorm.coerceIn(0f, 1f) * w).coerceIn(1f, w - 1f)
        val ey = (endYNorm.coerceIn(0f, 1f) * h).coerceIn(1f, h - 1f)

        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val stroke = GestureDescription.StrokeDescription(
            path,
            0L,
            durationMs.coerceIn(60L, 1500L)
        )
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    fun performNavAction(action: GlobalNavAction) {
        if (!ScreenShareService.hostState.value.isSharing) return
        val code = when (action) {
            GlobalNavAction.BACK -> GLOBAL_ACTION_BACK
            GlobalNavAction.HOME -> GLOBAL_ACTION_HOME
            GlobalNavAction.RECENTS -> GLOBAL_ACTION_RECENTS
        }
        performGlobalAction(code)
    }

    private fun getScreenDimensions(): Pair<Float, Float> {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        return metrics.widthPixels.toFloat().coerceAtLeast(100f) to
            metrics.heightPixels.toFloat().coerceAtLeast(100f)
    }

    companion object {
        @Volatile
        var instance: RemoteControlAccessibilityService? = null
            private set

        fun isEnabled(): Boolean = instance != null
    }
}
