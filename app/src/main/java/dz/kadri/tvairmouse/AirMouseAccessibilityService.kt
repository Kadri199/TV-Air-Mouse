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
    private var directionDownAt = 0L
    private var okLongPressTriggered = false
    private var cursorMode = true
    private var remoteServer: RemoteCommandServer? = null

    private val longPressAction = Runnable {
        okLongPressTriggered = true
        performPointerGesture(LONG_PRESS_DURATION_MS)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createCursor()
        val pin = getSharedPreferences("remote_bridge", MODE_PRIVATE).getString("pin", "") ?: ""
        if (pin.isNotBlank()) {
            remoteServer = RemoteCommandServer(pin) { command -> handleRemoteCommand(command) }.also { it.start() }
        }
        Log.i(TAG, "Accessibility service connected; cursor mode enabled")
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
        } catch (e: Exception) {
            Log.e(TAG, "Could not add cursor overlay", e)
            cursorView = null
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        // TV-shaped Channels button toggles pointer control and normal TV navigation.
        if (event.keyCode == KeyEvent.KEYCODE_TV ||
            event.keyCode == KeyEvent.KEYCODE_GUIDE ||
            event.keyCode == KeyEvent.KEYCODE_TV_INPUT
        ) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                cursorMode = !cursorMode
                cursorView?.visibility = if (cursorMode) View.VISIBLE else View.INVISIBLE
                Toast.makeText(
                    this,
                    if (cursorMode) "Cursor mode" else "D-pad mode",
                    Toast.LENGTH_SHORT
                ).show()
                Log.i(TAG, "Input mode changed: " + if (cursorMode) "cursor" else "dpad")
            }
            return true
        }

        if (!cursorMode) return false
        if (cursorView == null) return false

        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (event.repeatCount == 0) directionDownAt = event.eventTime
                    val heldMs = (event.eventTime - directionDownAt).coerceAtLeast(0L)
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

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    okLongPressTriggered = false
                    handler.removeCallbacks(longPressAction)
                    handler.postDelayed(longPressAction, LONG_PRESS_THRESHOLD_MS)
                    return true
                }
                if (event.action == KeyEvent.ACTION_UP) {
                    handler.removeCallbacks(longPressAction)
                    if (!okLongPressTriggered) performPointerGesture(TAP_DURATION_MS)
                    return true
                }
                return true
            }
        }
        return false
    }

    private fun handleRemoteCommand(command: String): String {
        if (command == "PING") return "OK: TV Air Mouse bridge ready"
        handler.post {
            when (command) {
                "TOGGLE_MODE" -> {
                    cursorMode = !cursorMode
                    cursorView?.visibility = if (cursorMode) View.VISIBLE else View.INVISIBLE
                }
                "UP" -> { if (cursorMode) { cursorY -= 28f * resources.displayMetrics.density; moveCursor() } }
                "DOWN" -> { if (cursorMode) { cursorY += 28f * resources.displayMetrics.density; moveCursor() } }
                "LEFT" -> { if (cursorMode) { cursorX -= 28f * resources.displayMetrics.density; moveCursor() } }
                "RIGHT" -> { if (cursorMode) { cursorX += 28f * resources.displayMetrics.density; moveCursor() } }
                "OK" -> performPointerGesture(TAP_DURATION_MS)
                "LONG_OK" -> performPointerGesture(LONG_PRESS_DURATION_MS)
                "BACK" -> performGlobalAction(GLOBAL_ACTION_BACK)
                else -> Log.w(TAG, "Unknown phone command: $command")
            }
        }
        return "OK"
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

    private fun performPointerGesture(durationMs: Long) {
        val density = resources.displayMetrics.density
        val tapX = (cursorX + 4f * density).coerceIn(1f, resources.displayMetrics.widthPixels - 1f)
        val tapY = (cursorY + 4f * density).coerceIn(1f, resources.displayMetrics.heightPixels - 1f)
        val path = Path().apply {
            moveTo(tapX, tapY)
            lineTo(tapX, tapY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Log.i(TAG, "Pointer gesture completed (${durationMs}ms)")
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(TAG, "Pointer gesture cancelled")
            }
        }, handler)
        Log.i(TAG, "Pointer gesture dispatch accepted=$accepted duration=${durationMs}ms at $tapX,$tapY")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { }

    override fun onInterrupt() {
        handler.removeCallbacks(longPressAction)
    }

    override fun onDestroy() {
        remoteServer?.stop()
        remoteServer = null
        handler.removeCallbacksAndMessages(null)
        try {
            cursorView?.let { windowManager.removeView(it) }
        } catch (_: Exception) { }
        cursorView = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "TVAirMouse"
        private const val TAP_DURATION_MS = 120L
        private const val LONG_PRESS_THRESHOLD_MS = 550L
        private const val LONG_PRESS_DURATION_MS = 900L
    }
}
