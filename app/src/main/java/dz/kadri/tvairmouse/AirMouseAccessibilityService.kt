package dz.kadri.tvairmouse

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlin.math.max
import kotlin.math.min

class AirMouseAccessibilityService : AccessibilityService() {
    private lateinit var windowManager: WindowManager
    private var cursorView: CursorView? = null
    private lateinit var cursorParams: WindowManager.LayoutParams

    private val handler = Handler(Looper.getMainLooper())
    private var cursorX = 0f
    private var cursorY = 0f
    private var downAt = 0L
    private var longPressTriggered = false

    private val longPressAction = Runnable {
        longPressTriggered = true
        performPointerGesture(650L)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createCursor()
    }

    private fun createCursor() {
        if (cursorView != null) return
        val dm = resources.displayMetrics
        val size = (42 * dm.density).toInt()
        cursorX = dm.widthPixels / 2f
        cursorY = dm.heightPixels / 2f

        cursorView = CursorView(this)
        cursorParams = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = cursorX.toInt()
            y = cursorY.toInt()
        }

        try {
            windowManager.addView(cursorView, cursorParams)
        } catch (_: Exception) {
            cursorView = null
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (cursorView == null) return false

        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (event.repeatCount == 0) downAt = System.currentTimeMillis()
                    val heldMs = System.currentTimeMillis() - downAt
                    val acceleration = 1f + min(heldMs / 900f, 3.0f)
                    val step = 11f * resources.displayMetrics.density * acceleration
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> cursorY -= step
                        KeyEvent.KEYCODE_DPAD_DOWN -> cursorY += step
                        KeyEvent.KEYCODE_DPAD_LEFT -> cursorX -= step
                        KeyEvent.KEYCODE_DPAD_RIGHT -> cursorX += step
                    }
                    moveCursor()
                }
                return true
            }

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    longPressTriggered = false
                    handler.removeCallbacks(longPressAction)
                    handler.postDelayed(longPressAction, 600L)
                    return true
                }
                if (event.action == KeyEvent.ACTION_UP) {
                    handler.removeCallbacks(longPressAction)
                    if (!longPressTriggered) performPointerGesture(60L)
                    return true
                }
                return true
            }
        }
        return false
    }

    private fun moveCursor() {
        val dm = resources.displayMetrics
        val size = cursorParams.width
        cursorX = max(0f, min(cursorX, (dm.widthPixels - size).toFloat()))
        cursorY = max(0f, min(cursorY, (dm.heightPixels - size).toFloat()))
        cursorParams.x = cursorX.toInt()
        cursorParams.y = cursorY.toInt()
        try {
            cursorView?.let { windowManager.updateViewLayout(it, cursorParams) }
        } catch (_: Exception) { }
    }

    private fun performPointerGesture(durationMs: Long) {
        val path = Path().apply {
            val px = cursorX + 5f * resources.displayMetrics.density
            val py = cursorY + 5f * resources.displayMetrics.density
            moveTo(px, py)
            lineTo(px + 0.1f, py + 0.1f)
        }
        val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(
            path, 0, durationMs
        )
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(stroke)
            .build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { }

    override fun onInterrupt() { }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try {
            cursorView?.let { windowManager.removeView(it) }
        } catch (_: Exception) { }
        cursorView = null
        super.onDestroy()
    }
}
