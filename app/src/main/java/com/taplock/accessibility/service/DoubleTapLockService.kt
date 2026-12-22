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
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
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
    private val mainHandler = Handler(Looper.getMainLooper())
    private var homePackages: Set<String> = emptySet()
    private var imePackages: Set<String> = emptySet()
    private var overlayView: View? = null
    private var isScreenInteractive = true
    private var isLauncherVisible = false

    private var lastTapTimeMs = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var bouncerCooldownUntilMs = 0L

    private val recheckVisibilityRunnable = Runnable {
        updateOverlayVisibility()
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    resetTapState()
                    mainHandler.removeCallbacks(recheckVisibilityRunnable)
                    updateOverlayVisibility()
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    updateOverlayVisibility()
                    // Re-check once keyguard state finishes settling after wake.
                    mainHandler.postDelayed(recheckVisibilityRunnable, 180L)
                }
                Intent.ACTION_USER_PRESENT -> {
                    isScreenInteractive = true
                    resetTapState()
                    updateOverlayVisibility()
                    // Re-check after unlock transition completes so the overlay
                    // detaches immediately if unlocking straight into an app.
                    mainHandler.postDelayed(recheckVisibilityRunnable, 220L)
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        refreshKnownPackages()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        registerReceiver(screenReceiver, filter)

        updateOverlayVisibility()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: ""
        // Pause full-screen detection briefly during PIN/password/pattern entry.
        if (cls.contains("Pin", ignoreCase = true) ||
            cls.contains("Password", ignoreCase = true) ||
            cls.contains("Pattern", ignoreCase = true) ||
            cls.contains("Bouncer", ignoreCase = true) ||
            cls.contains("KeyguardInput", ignoreCase = true) ||
            cls.contains("NumPad", ignoreCase = true)
        ) {
            bouncerCooldownUntilMs = SystemClock.uptimeMillis() + 2500L
            resetTapState()
        }
        // Ignore transient overlays, keyboards, and SystemUI when tracking the foreground app.
        if (pkg == "com.android.systemui" ||
            pkg == packageName ||
            pkg == "android" ||
            pkg in imePackages
        ) {
            updateOverlayVisibility()
            return
        }
        val wasLauncher = isLauncherVisible
        isLauncherVisible = pkg in homePackages
        if (wasLauncher != isLauncherVisible) {
            resetTapState()
        }
        updateOverlayVisibility()
    }

    override fun onInterrupt() {
        resetTapState()
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(recheckVisibilityRunnable)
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
            setBackgroundColor(Color.TRANSPARENT)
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
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            width = 1
            height = 1
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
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
        if (shouldShow) {
            attachTouchOverlay()
            overlayView?.visibility = View.VISIBLE
        } else {
            detachTouchOverlay()
        }
    }

    private fun handleOverlayTouch(view: View, event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_OUTSIDE) return false

        val now = SystemClock.uptimeMillis()
        if (now < bouncerCooldownUntilMs) {
            resetTapState()
            return false
        }

        val deltaMs = now - lastTapTimeMs
        val hasCoords = event.rawX != 0f || event.rawY != 0f
        val deltaPx = if (hasCoords && (lastTapX != 0f || lastTapY != 0f)) {
            hypot(event.rawX - lastTapX, event.rawY - lastTapY)
        } else {
            0f
        }
        val slopPx = dpToPx(TOUCH_SLOP_DP).toFloat()

        if (lastTapTimeMs > 0L &&
            deltaMs in MIN_TAP_GAP_MS..DOUBLE_TAP_WINDOW_MS &&
            deltaPx <= slopPx
        ) {
            resetTapState()
            performScreenLock(view)
            return false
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

    private fun refreshKnownPackages() {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
        }
        homePackages = packageManager.queryIntentActivities(homeIntent, 0)
            .mapNotNull { it.activityInfo?.packageName }
            .toSet()

        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imePackages = imm.enabledInputMethodList
            .mapNotNull { it.packageName }
            .toSet()
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    companion object {
        const val MIN_TAP_GAP_MS = 60L
        const val DOUBLE_TAP_WINDOW_MS = 280L
        const val TOUCH_SLOP_DP = 24
    }
}
