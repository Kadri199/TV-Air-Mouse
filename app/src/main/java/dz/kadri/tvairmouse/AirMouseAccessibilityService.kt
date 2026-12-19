package dz.kadri.tvairmouse

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import kotlin.math.max
import kotlin.math.min

class AirMouseAccessibilityService : AccessibilityService() {
    private lateinit var windowManager: WindowManager
    private var cursorView: CursorView? = null
    private lateinit var cursorParams: WindowManager.LayoutParams
    private val handler = Handler(Looper.getMainLooper())

    private var cursorX = 0f
    private var cursorY = 0f
    private var cursorMode = false
    private var heldDirection = KeyEvent.KEYCODE_UNKNOWN
    private var okToggled = false

    private val moveRunnable = object : Runnable {
        override fun run() {
            if (!cursorMode || heldDirection == KeyEvent.KEYCODE_UNKNOWN) return
            val step = MOVE_STEP_DP * resources.displayMetrics.density
            when (heldDirection) {
                KeyEvent.KEYCODE_DPAD_UP -> cursorY -= step
                KeyEvent.KEYCODE_DPAD_DOWN -> cursorY += step
                KeyEvent.KEYCODE_DPAD_LEFT -> cursorX -= step
                KeyEvent.KEYCODE_DPAD_RIGHT -> cursorX += step
            }
            moveCursor()
            handler.postDelayed(this, MOVE_INTERVAL_MS)
        }
    }

    private val fiveSecondOkRunnable = Runnable {
        okToggled = true
        setCursorMode(!cursorMode, "Remote OK held for 5 seconds")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createCursor()
        cursorMode = prefs().getBoolean(KEY_CURSOR_ENABLED, false)
        cursorView?.visibility = if (cursorMode) View.VISIBLE else View.INVISIBLE
        Log.i(TAG, "Accessibility service connected")
    }

    private fun prefs() = getSharedPreferences(PREFS, MODE_PRIVATE)

    private fun createCursor() {
        if (cursorView != null) return
        val dm = resources.displayMetrics
        val size = (42 * dm.density).toInt()
        cursorX = dm.widthPixels / 2f
        cursorY = dm.heightPixels / 2f
        cursorView = CursorView(this)
        cursorParams = WindowManager.LayoutParams(
            size, size,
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
            cursorView?.visibility = View.INVISIBLE
        } catch (e: Exception) {
            Log.e(TAG, "Could not add cursor overlay", e)
            cursorView = null
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!isPointerKey(event.keyCode)) return false

        val registeredId = prefs().getInt(KEY_REMOTE_DEVICE_ID, NO_REMOTE_REGISTERED)
        if (registeredId == REMOTE_DEVICE_LEARNING) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                prefs().edit().putInt(KEY_REMOTE_DEVICE_ID, event.deviceId).apply()
                Toast.makeText(this, "TV remote registered", Toast.LENGTH_SHORT).show()
                Log.i(TAG, "Registered remote input device id=${event.deviceId}")
            }
            return true
        }

        // Only the explicitly registered TV remote can control the pointer.
        // USB/Bluetooth keyboards and other input devices pass through to Android TV.
        if (registeredId == NO_REMOTE_REGISTERED || event.deviceId != registeredId) return false
        if (!cursorMode) return false

        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (event.repeatCount == 0) {
                        heldDirection = event.keyCode
                        handler.removeCallbacks(moveRunnable)
                        moveRunnable.run()
                    }
                } else if (event.action == KeyEvent.ACTION_UP && heldDirection == event.keyCode) {
                    heldDirection = KeyEvent.KEYCODE_UNKNOWN
                    handler.removeCallbacks(moveRunnable)
                }
                return true
            }

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    okToggled = false
                    handler.removeCallbacks(fiveSecondOkRunnable)
                    handler.postDelayed(fiveSecondOkRunnable, OK_TOGGLE_HOLD_MS)
                } else if (event.action == KeyEvent.ACTION_UP) {
                    handler.removeCallbacks(fiveSecondOkRunnable)
                    if (!okToggled) performPointerTap()
                }
                return true
            }
        }
        return false
    }

    private fun isPointerKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> true
        else -> false
    }

    private fun setCursorMode(enabled: Boolean, reason: String) {
        cursorMode = enabled
        prefs().edit().putBoolean(KEY_CURSOR_ENABLED, enabled).apply()
        heldDirection = KeyEvent.KEYCODE_UNKNOWN
        handler.removeCallbacks(moveRunnable)
        cursorView?.visibility = if (enabled) View.VISIBLE else View.INVISIBLE
        Toast.makeText(this, if (enabled) "Air Mouse ON" else "Air Mouse OFF", Toast.LENGTH_SHORT).show()
        Log.i(TAG, "$reason: cursorMode=$enabled")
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
        } catch (e: Exception) {
            Log.e(TAG, "Cursor update failed", e)
        }
    }

    private fun performPointerTap() {
        val density = resources.displayMetrics.density
        val x = (cursorX + 4f * density).coerceIn(1f, resources.displayMetrics.widthPixels - 1f)
        val y = (cursorY + 4f * density).coerceIn(1f, resources.displayMetrics.heightPixels - 1f)
        val path = Path().apply { moveTo(x, y); lineTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, TAP_DURATION_MS))
            .build()
        val accepted = dispatchGesture(gesture, null, handler)
        Log.i(TAG, "Single tap dispatched=$accepted at $x,$y")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { }

    override fun onInterrupt() {
        handler.removeCallbacks(moveRunnable)
        handler.removeCallbacks(fiveSecondOkRunnable)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { cursorView?.let { windowManager.removeView(it) } } catch (_: Exception) { }
        cursorView = null
        super.onDestroy()
    }

    companion object {
        const val PREFS = "tv_air_mouse"
        const val KEY_REMOTE_DEVICE_ID = "remote_device_id"
        const val KEY_CURSOR_ENABLED = "cursor_enabled"
        const val REMOTE_DEVICE_LEARNING = -2
        const val NO_REMOTE_REGISTERED = -1

        private const val TAG = "TVAirMouse"
        private const val MOVE_STEP_DP = 9f
        private const val MOVE_INTERVAL_MS = 32L
        private const val OK_TOGGLE_HOLD_MS = 5_000L
        private const val TAP_DURATION_MS = 100L
    }
}
