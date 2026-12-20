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
import android.view.accessibility.AccessibilityNodeInfo
import java.net.ServerSocket
import java.net.DatagramPacket
import java.net.DatagramSocket
import kotlin.concurrent.thread
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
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
    @Volatile private var serverRunning = false
    private var serverSocket: ServerSocket? = null
    private var discoverySocket: DatagramSocket? = null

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
        prefs().edit().putString(KEY_SERVICE_STATUS, "Starting accessibility service…").apply()
        try {
            serviceInfo = serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            }
            windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
            createCursor()
            cursorMode = prefs().getBoolean(KEY_CURSOR_ENABLED, true)
            cursorView?.visibility = if (cursorMode) View.VISIBLE else View.INVISIBLE
            startRemoteServer()
            prefs().edit().putString(KEY_SERVICE_STATUS, "Accessibility service connected").apply()
            Log.i(TAG, "Accessibility service connected")
        } catch (e: Exception) {
            val detail = "Startup failed: ${e.javaClass.simpleName}: ${e.message ?: "no details"}"
            prefs().edit().putString(KEY_SERVICE_STATUS, detail).apply()
            Log.e(TAG, detail, e)
            serverRunning = false
            try { serverSocket?.close(); discoverySocket?.close() } catch (_: Exception) { }
            try { if (::windowManager.isInitialized) cursorView?.let { windowManager.removeView(it) } } catch (_: Exception) { }
            cursorView = null
            Toast.makeText(this, "TV Air Mouse startup failed. Open the app for details.", Toast.LENGTH_LONG).show()
        }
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
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (!cursorMode) return false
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
                // Never steal OK from Android's own permission, installer, or settings
                // windows. Those dialogs must receive the physical remote key normally.
                if (shouldPassOkToSystemWindow() || !cursorMode) {
                    // With Air Mouse OFF, let Android TV handle its normal focused OK action.
                    // Accessibility focus is often absent on launcher/video screens, so
                    // consuming OK here makes the physical remote appear broken.
                    handler.removeCallbacks(fiveSecondOkRunnable)
                    return false
                }
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    okToggled = false
                    handler.removeCallbacks(fiveSecondOkRunnable)
                    handler.postDelayed(fiveSecondOkRunnable, OK_TOGGLE_HOLD_MS)
                } else if (event.action == KeyEvent.ACTION_UP) {
                    handler.removeCallbacks(fiveSecondOkRunnable)
                    if (!okToggled) {
                        if (cursorMode) performPointerTap() else performFocusedClick()
                    }
                }
                return true
            }
        }
        return false
    }


    private fun shouldPassOkToSystemWindow(): Boolean {
        val packageName = rootInActiveWindow?.packageName?.toString() ?: return false
        return packageName in setOf(
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.tv.settings",
            "com.android.settings"
        )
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


    private fun performFocusedClick() {
        var node: AccessibilityNodeInfo? = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        var attempts = 0
        while (node != null && attempts++ < 8) {
            if (node.isClickable && node.isEnabled) {
                if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            }
            node = node.parent
        }
        Log.w(TAG, "No accessible focused item to click while mouse is OFF")
    }

    private fun startRemoteServer() {
        if (serverRunning) return
        serverRunning = true
        thread(name = "TVAirMouseDiscovery") {
            try {
                DatagramSocket(DISCOVERY_PORT).use { udp ->
                    discoverySocket = udp
                    val buffer = ByteArray(128)
                    while (serverRunning) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        udp.receive(packet)
                        val expected = prefs().getString(MainActivity.KEY_PAIR_CODE, "") ?: ""
                        val request = String(packet.data, 0, packet.length).trim()
                        val responseText = when {
                            expected.isNotBlank() && request == "DISCOVER $expected" -> "TV_AIR_MOUSE"
                            expected.isNotBlank() && request == "CAST_DISCOVER $expected" -> {
                                val castPort = prefs().getInt(KEY_CAST_PORT, 0)
                                if (castPort in 1..65535) "TV_AIR_MOUSE_CAST $castPort" else ""
                            }
                            else -> ""
                        }
                        if (responseText.isNotEmpty()) {
                            val response = responseText.toByteArray()
                            udp.send(DatagramPacket(response, response.size, packet.address, packet.port))
                        }
                    }
                }
            } catch (e: Exception) { if (serverRunning) Log.e(TAG, "Discovery failed", e) }
        }
        thread(name = "TVAirMouseSocket") {
            try {
                ServerSocket(PHONE_PORT).use { server ->
                    serverSocket = server
                    while (serverRunning) {
                        val client = server.accept()
                        thread(name = "TVAirMouseClient") { handlePairedClient(client) }
                    }
                }
            } catch (e: Exception) {
                if (serverRunning) Log.e(TAG, "Phone receiver failed on port $PHONE_PORT", e)
            }
        }
    }

    private fun handlePairedClient(client: java.net.Socket) {
        client.use { connection ->
            try {
                connection.soTimeout = 5000
                val reader = connection.getInputStream().bufferedReader()
                val output = connection.getOutputStream().bufferedWriter()
                val supplied = reader.readLine()
                val expected = prefs().getString(MainActivity.KEY_PAIR_CODE, "") ?: ""
                if (expected.isBlank() || supplied != "PAIR $expected") {
                    output.write("REJECTED\n"); output.flush(); return
                }
                output.write("PAIRED\n"); output.flush()
                connection.soTimeout = 0
                while (true) {
                    val line = reader.readLine() ?: break
                    val command = line.trim()
                    if (command == "CAST_VIEW") {
                        val result = openCastViewer()
                        output.write("$result\n")
                        output.flush()
                    } else {
                        handlePhoneCommand(command)
                    }
                }
            } catch (e: Exception) { Log.w(TAG, "Pairing/client connection ended", e) }
        }
    }

    private fun openCastViewer(): String {
        val result = AtomicReference("CAST_VIEW_FAILED: unknown error")
        val latch = CountDownLatch(1)
        handler.post {
            try {
                Log.i(TAG, "CAST_VIEW received; opening TV casting receiver")
                prefs().edit().putString(KEY_SERVICE_STATUS, "Opening casting receiver…").apply()
                val intent = android.content.Intent(this, CastViewerActivity::class.java).apply {
                    addFlags(
                        android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                        android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                }
                startActivity(intent)
                result.set("CAST_VIEW_OK")
                prefs().edit().putString(KEY_SERVICE_STATUS, "Casting receiver launch requested").apply()
            } catch (e: Exception) {
                val detail = "CAST_VIEW launch failed: ${e.javaClass.simpleName}: ${e.message ?: "no details"}"
                Log.e(TAG, detail, e)
                prefs().edit().putString(KEY_SERVICE_STATUS, detail).apply()
                Toast.makeText(this, detail, Toast.LENGTH_LONG).show()
                result.set("CAST_VIEW_FAILED: ${e.javaClass.simpleName}: ${e.message ?: "no details"}")
            } finally {
                latch.countDown()
            }
        }
        if (!latch.await(5, TimeUnit.SECONDS)) return "CAST_VIEW_TIMEOUT"
        if (!result.get().startsWith("CAST_VIEW_OK")) return result.get()

        // startActivity() only confirms that Android accepted the launch. Wait until
        // CastViewerActivity has actually bound its TCP ServerSocket and published
        // the dynamic port before telling the phone that the receiver is ready.
        val deadline = System.currentTimeMillis() + 6000L
        while (System.currentTimeMillis() < deadline) {
            val port = prefs().getInt(KEY_CAST_PORT, 0)
            if (port in 1..65535) {
                prefs().edit().putString(KEY_SERVICE_STATUS, "Casting receiver ready on port $port").apply()
                Log.i(TAG, "Casting receiver ready on TCP port $port")
                return "CAST_VIEW_OK"
            }
            Thread.sleep(100)
        }
        val detail = "CAST_VIEW_FAILED: receiver screen opened but TCP listener did not start"
        Log.e(TAG, detail)
        prefs().edit().putString(KEY_SERVICE_STATUS, detail).apply()
        return detail
    }

    private fun handlePhoneCommand(command: String) {
        val parts = command.split(" ")
        handler.post {
            when (parts.firstOrNull()) {
                "CURSOR_ON" -> setCursorMode(true, "Phone command")
                "CURSOR_OFF" -> setCursorMode(false, "Phone command")
                "MOVE" -> if (cursorMode && parts.size >= 3) {
                    val dx = parts[1].toFloatOrNull() ?: 0f
                    val dy = parts[2].toFloatOrNull() ?: 0f
                    val scale = resources.displayMetrics.density * PHONE_MOVE_SCALE
                    cursorX += dx * scale
                    cursorY += dy * scale
                    moveCursor()
                }
                "TAP", "OK" -> if (cursorMode) performPointerTap() else performFocusedClick()
                "DPAD_UP" -> if (cursorMode) moveBy(0f, -PHONE_DPAD_STEP_DP)
                "DPAD_DOWN" -> if (cursorMode) moveBy(0f, PHONE_DPAD_STEP_DP)
                "DPAD_LEFT" -> if (cursorMode) moveBy(-PHONE_DPAD_STEP_DP, 0f)
                "DPAD_RIGHT" -> if (cursorMode) moveBy(PHONE_DPAD_STEP_DP, 0f)
                "BACK" -> performGlobalAction(GLOBAL_ACTION_BACK)
                "HOME" -> performGlobalAction(GLOBAL_ACTION_HOME)

            }
        }
    }

    private fun moveBy(dxDp: Float, dyDp: Float) {
        val scale = resources.displayMetrics.density
        cursorX += dxDp * scale
        cursorY += dyDp * scale
        moveCursor()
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

        // Prefer a real accessibility click on the item under the pointer.
        // Some Android TV launchers ignore injected touch gestures.
        val root = rootInActiveWindow
        if (root != null) {
            val target = findClickableNodeAt(root, x.toInt(), y.toInt())
            if (target != null) {
                val clicked = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                Log.i(TAG, "Accessibility node click=$clicked at $x,$y class=${target.className}")
                if (clicked) return
            } else {
                Log.i(TAG, "No clickable accessibility node at $x,$y; trying touch gesture")
            }
        } else {
            Log.w(TAG, "No active accessibility window; trying touch gesture")
        }

        val path = Path().apply { moveTo(x, y); lineTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, TAP_DURATION_MS))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Log.i(TAG, "Touch click completed at $x,$y")
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(TAG, "Touch click cancelled at $x,$y")
            }
        }, handler)
        Log.i(TAG, "Touch click accepted=$accepted at $x,$y")
    }

    private fun findClickableNodeAt(
        node: AccessibilityNodeInfo,
        x: Int,
        y: Int
    ): AccessibilityNodeInfo? {
        if (!node.isVisibleToUser || !node.isEnabled) return null
        val bounds = android.graphics.Rect()
        node.getBoundsInScreen(bounds)
        if (!bounds.contains(x, y)) return null

        // Search children first so the most specific control wins.
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findClickableNodeAt(child, x, y)
            if (match != null) return match
        }
        return if (node.isClickable) node else null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { }

    override fun onInterrupt() {
        handler.removeCallbacks(moveRunnable)
        handler.removeCallbacks(fiveSecondOkRunnable)
    }

    override fun onDestroy() {
        serverRunning = false
        try { serverSocket?.close(); discoverySocket?.close() } catch (_: Exception) { }
        handler.removeCallbacksAndMessages(null)
        try { cursorView?.let { windowManager.removeView(it) } } catch (_: Exception) { }
        cursorView = null
        super.onDestroy()
    }

    companion object {
        const val PREFS = "tv_air_mouse"
        const val KEY_SERVICE_STATUS = "service_status"
        const val KEY_REMOTE_DEVICE_ID = "remote_device_id"
        const val KEY_CURSOR_ENABLED = "cursor_enabled"
        const val KEY_CAST_PORT = "cast_port"
        const val REMOTE_DEVICE_LEARNING = -2
        const val NO_REMOTE_REGISTERED = -3

        private const val TAG = "TVAirMouse"
        private const val PHONE_PORT = 47621
        private const val DISCOVERY_PORT = 47622
        private const val PHONE_MOVE_SCALE = 1.6f
        private const val PHONE_DPAD_STEP_DP = 18f
        private const val MOVE_STEP_DP = 15f
        private const val MOVE_INTERVAL_MS = 32L
        private const val OK_TOGGLE_HOLD_MS = 5_000L
        private const val TAP_DURATION_MS = 100L
    }
}
