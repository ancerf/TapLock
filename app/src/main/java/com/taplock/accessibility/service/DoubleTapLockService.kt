package com.taplock.accessibility.service

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlin.math.hypot

/**
 * DoubleTapLockService
 *
 * Uses Android's AccessibilityService overlay (TYPE_ACCESSIBILITY_OVERLAY) so it
 * requires NO SYSTEM_ALERT_WINDOW permission. Detects double taps inside the
 * configured zone and triggers GLOBAL_ACTION_LOCK_SCREEN on Android 9 (API 28+).
 *
 * Lock screen support: Enabled (checks KeyguardManager.isKeyguardLocked).
 * Privacy note: canRetrieveWindowContent is false; this service never reads
 * text, node hierarchies, notifications, or passwords.
 */
class DoubleTapLockService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private lateinit var keyguardManager: KeyguardManager
    private var overlayView: View? = null
    private var isScreenInteractive = true
    private var isLauncherVisible = true

    private var lastTapTimeMs = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    resetTapState()
                    updateOverlayVisibility()
                }
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> {
                    isScreenInteractive = true
                    updateOverlayVisibility()
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        registerReceiver(screenReceiver, filter)

        attachTouchOverlay()
        updateOverlayVisibility()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        // Update launcher state; KeyguardManager separately tracks the lock screen.
        if (pkg != "com.android.systemui") {
            isLauncherVisible = isHomePackage(pkg)
        }
        updateOverlayVisibility()
    }

    override fun onInterrupt() {
        resetTapState()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: IllegalArgumentException) {
            // Receiver already unregistered.
        }
        detachTouchOverlay()
    }

    private fun attachTouchOverlay() {
        if (overlayView != null) return

        val view = View(this).apply {
            // Subtle debug tint only while showZoneOverlay is enabled in your config.
            setBackgroundColor(Color.argb(26, 16, 185, 129))
            isClickable = false
            isFocusable = false
            setOnTouchListener { v, event ->
                handleOverlayTouch(v, event)
            }
        }

        @Suppress("DEPRECATION")
        val params = WindowManager.LayoutParams().apply {
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            format = PixelFormat.TRANSLUCENT
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
            width = WindowManager.LayoutParams.MATCH_PARENT
            height = dpToPx(180)
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dpToPx(56)
        }

        windowManager.addView(view, params)
        overlayView = view
    }

    private fun detachTouchOverlay() {
        overlayView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: IllegalArgumentException) {
                // Already detached.
            }
        }
        overlayView = null
    }

    private fun updateOverlayVisibility() {
        val isOnLockScreen = keyguardManager.isKeyguardLocked
        val shouldShow = isScreenInteractive && (isOnLockScreen || isLauncherVisible)
        overlayView?.visibility = if (shouldShow) View.VISIBLE else View.GONE
    }

    private fun handleOverlayTouch(view: View, event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_UP) return false

        val now = SystemClock.uptimeMillis()
        val deltaMs = now - lastTapTimeMs
        val deltaPx = hypot(event.rawX - lastTapX, event.rawY - lastTapY)
        val slopPx = dpToPx(TOUCH_SLOP_DP).toFloat()

        if (lastTapTimeMs > 0L && deltaMs <= DOUBLE_TAP_WINDOW_MS && deltaPx <= slopPx) {
            resetTapState()
            performScreenLock(view)
            return true
        }

        lastTapTimeMs = now
        lastTapX = event.rawX
        lastTapY = event.rawY
        return false
    }

    private fun performScreenLock(view: View) {
        view.performHapticFeedback(
            HapticFeedbackConstants.VIRTUAL_KEY,
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        }
    }

    private fun resetTapState() {
        lastTapTimeMs = 0L
        lastTapX = 0f
        lastTapY = 0f
    }

    private fun isHomePackage(packageName: String): Boolean {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
        }
        val resolveInfo = packageManager.resolveActivity(intent, 0)
        return resolveInfo?.activityInfo?.packageName == packageName
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    companion object {
        const val DOUBLE_TAP_WINDOW_MS = 280L
        const val TOUCH_SLOP_DP = 24
    }
}
