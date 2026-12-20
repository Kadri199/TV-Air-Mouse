package dz.kadri.phoneremote

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import java.io.PrintWriter
import java.net.Socket
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var updater: AppUpdater
    private var socket: Socket? = null
    @Volatile private var writer: PrintWriter? = null
    private lateinit var status: TextView
    private lateinit var pairingCode: EditText
    private lateinit var dpadPanel: LinearLayout
    private lateinit var touchpadPanel: FrameLayout
    private lateinit var modeButton: TextView
    private var touchpadMode = false
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private lateinit var castStreamer: CastStreamer
    private val screenCaptureRequest = 4101
    private val cameraPermissionRequest = 4102
    private val audioPermissionRequest = 4103
    private val blue = 0xFF168BFF.toInt()
    private val navy = 0xFF06142D.toInt()
    private val muted = 0xFF9EB4D5.toInt()
    private val green = 0xFF00D6A0.toInt()
    private val purple = 0xFF9B55FF.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updater = AppUpdater(this)
        castStreamer = CastStreamer(this) { message -> runOnUiThread { status.text = message } }
        window.statusBarColor = 0xFF041027.toInt()
        window.navigationBarColor = 0xFF041027.toInt()
        window.decorView.systemUiVisibility = 0

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(8))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF06142D.toInt(), 0xFF020A1C.toInt(), 0xFF071B3B.toInt()))
        }
        

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(iconButton("⚙", 42, blue) { send("SETTINGS") })
        val brand = TextView(this).apply {
            text = "▣  TV Air Mouse"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        header.addView(brand, LinearParams(0, 44, 1f))
        val power = iconButton("⏻", 42, 0xFFFF405D.toInt()) { showPowerOptions() }
        power.setOnLongClickListener { showPowerOptions(); true }
        header.addView(power)
        page.addView(header)

        page.addView(spacer(5))
        val pairingCard = card(0xFF0A1D3D.toInt(), blue, 18)
        val pairingRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }
        val tvIcon = TextView(this).apply {
            text = "▣"
            textSize = 34f
            setTextColor(0xFF59B8FF.toInt())
            gravity = Gravity.CENTER
        }
        pairingRow.addView(tvIcon, LinearParams(38, 42))
        val pairFields = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pairFields.addView(label("TV NOT PAIRED", 15f, Color.WHITE, true))
        pairingCode = EditText(this).apply {
            hint = "6-digit TV code"
            setSingleLine(true)
            inputType = 2
            textSize = 16f
            setTextColor(Color.WHITE)
            setHintTextColor(muted)
            background = rounded(0xFF142B4D.toInt(), 12, 0xFF315C91.toInt(), 1)
            setPadding(dp(12), 0, dp(8), 0)
        }
        pairFields.addView(pairingCode, LinearParams(-1, 36))
        pairingRow.addView(pairFields, LinearParams(0, -2, 1f))
        val pair = actionButton("PAIR TV", blue, 13f) { pairWithTv() }
        pairingRow.addView(pair, LinearParams(94, 48).apply { leftMargin = dp(8) })
        pairingCard.addView(pairingRow)
        page.addView(pairingCard, LinearParams(-1, 62))

        status = label("Connect your phone and TV to the same Wi-Fi", 12f, muted)
        status.gravity = Gravity.CENTER
        status.setPadding(0, dp(8), 0, dp(4))
        page.addView(status, LinearParams(-1, 25))

        page.addView(spacer(3))
        val controlHeader = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        controlHeader.addView(label("REMOTE CONTROL", 13f, muted, true), LinearParams(0, -2, 1f))
        modeButton = actionButton("▦", 0xFF14396B.toInt(), 18f) { toggleControlMode() }
        modeButton.contentDescription = "Switch between D-pad and touchpad"
        controlHeader.addView(modeButton, LinearParams(42, 34))
        page.addView(controlHeader)

        dpadPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(4))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER }
        top.addView(dpadButton("⌃") { send("DPAD_UP") }, LinearParams(68, 58))
        dpadPanel.addView(top)
        val middle = LinearLayout(this).apply { gravity = Gravity.CENTER }
        middle.addView(dpadButton("‹") { send("DPAD_LEFT") }, LinearParams(68, 68))
        middle.addView(dpadButton("OK", true) { send("OK") }, LinearParams(78, 78))
        middle.addView(dpadButton("›") { send("DPAD_RIGHT") }, LinearParams(68, 68))
        dpadPanel.addView(middle)
        val bottom = LinearLayout(this).apply { gravity = Gravity.CENTER }
        bottom.addView(dpadButton("⌄") { send("DPAD_DOWN") }, LinearParams(68, 58))
        dpadPanel.addView(bottom)
        page.addView(dpadPanel, LinearParams(-1, 0, 1f))

        touchpadPanel = FrameLayout(this).apply {
            background = rounded(0xFF102B50.toInt(), 24, blue, 2)
            visibility = View.GONE
            setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> { lastX = event.x; lastY = event.y; moved = false; true }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.x - lastX).toInt()
                        val dy = (event.y - lastY).toInt()
                        lastX = event.x; lastY = event.y
                        if (dx != 0 || dy != 0) { moved = true; send("MOVE $dx $dy") }
                        true
                    }
                    MotionEvent.ACTION_UP -> { if (!moved) send("TAP"); true }
                    else -> true
                }
            }
        }
        val touchLabel = label("TOUCHPAD\nSlide to move  •  Tap to click", 16f, Color.WHITE, true)
        touchLabel.gravity = Gravity.CENTER
        touchpadPanel.addView(touchLabel, FrameLayout.LayoutParams(-1, -1))
        page.addView(touchpadPanel, LinearParams(-1, 0, 1f).apply { topMargin = dp(4) })

        page.addView(spacer(3))
        val castTitle = label("CAST TO TV", 13f, muted, true)
        page.addView(castTitle)
        val casts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        casts.addView(castCard("▣", "CAST PHONE", "Screen + audio", green) { requestScreenCast() }, LinearParams(0, 64, 1f).apply { rightMargin = dp(5) })
        casts.addView(castCard("◉", "CAST CAMERA", "Live camera", purple) { requestCameraCast() }, LinearParams(0, 64, 1f).apply { leftMargin = dp(5) })
        page.addView(casts)

        page.addView(spacer(3))
        val mouseRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        mouseRow.addView(mouseChip("MOUSE ON") { setMouse(true) }, LinearParams(0, 30, 1f).apply { rightMargin = dp(5) })
        mouseRow.addView(mouseChip("MOUSE OFF") { setMouse(false) }, LinearParams(0, 30, 1f).apply { leftMargin = dp(5) })
        page.addView(mouseRow)

        page.addView(spacer(4))
        val nav = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        nav.addView(navButton("←", "BACK") { send("BACK") }, LinearParams(0, 58, 1f).apply { rightMargin = dp(10) })
        nav.addView(navButton("⌂", "HOME") { send("HOME") }, LinearParams(0, 112, 1f).apply { leftMargin = dp(10) })
        page.addView(nav)

        page.addView(spacer(2))
        val update = TextView(this).apply {
            text = "Check for phone app updates"
            textSize = 12f
            setTextColor(muted)
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(4))
            setOnClickListener { updater.checkForUpdates() }
        }
        page.addView(update)
        setContentView(page)
    }

    private fun toggleControlMode() {
        touchpadMode = !touchpadMode
        dpadPanel.visibility = if (touchpadMode) View.GONE else View.VISIBLE
        touchpadPanel.visibility = if (touchpadMode) View.VISIBLE else View.GONE
        modeButton.text = if (touchpadMode) "✥" else "▦"
        modeButton.contentDescription = if (touchpadMode) "Switch to D-pad" else "Switch to touchpad"
    }

    private fun showPowerOptions() {
        val choices = arrayOf("Shutdown…", "Restart…", "Open TV power menu")
        android.app.AlertDialog.Builder(this)
            .setTitle("TV power")
            .setItems(choices) { _, which ->
                // Android TV controls the final confirmation in its own system power dialog.
                send("POWER_MENU")
                status.text = when (which) {
                    0 -> "Choose Shut down on the TV"
                    1 -> "Choose Restart on the TV"
                    else -> "TV power menu opened"
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setMouse(enabled: Boolean) {
        getPreferences(MODE_PRIVATE).edit().putBoolean("tv_mouse_enabled", enabled).apply()
        send(if (enabled) "CURSOR_ON" else "CURSOR_OFF")
        status.text = "TV cursor ${if (enabled) "ON" else "OFF"}"
    }

    private fun tvHost(): String? {
        if (socket?.isConnected != true || socket?.isClosed != false) {
            status.text = "Pair with TV first"
            return null
        }
        return socket?.inetAddress?.hostAddress
    }

    private fun requestScreenCast() {
        if (tvHost() == null) return
        if (android.os.Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), audioPermissionRequest)
            return
        }
        launchScreenPermission()
    }

    private fun launchScreenPermission() {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), screenCaptureRequest)
    }

    private fun requestCameraCast() {
        if (tvHost() == null) return
        if (android.os.Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA), cameraPermissionRequest)
            return
        }
        castStreamer.startCamera(tvHost()!!, pairingCode.text.toString().trim())
    }

    @Deprecated("Use platform activity result; kept compatible with minSdk 23")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == screenCaptureRequest) {
            if (resultCode == RESULT_OK && data != null) {
                val host = tvHost() ?: return
                castStreamer.startScreen(host, pairingCode.text.toString().trim(), resultCode, data)
            } else status.text = "Screen sharing permission was cancelled"
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            cameraPermissionRequest -> if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) requestCameraCast()
                else status.text = "Camera permission denied"
            audioPermissionRequest -> if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) launchScreenPermission()
                else status.text = "Audio permission is needed for playback audio capture"
        }
    }

    private fun pairWithTv() {
        val code = pairingCode.text.toString().trim()
        if (!code.matches(Regex("\\d{6}"))) { status.text = "Enter the 6-digit code shown on TV"; return }
        status.text = "Searching for TV…"
        thread {
            var paired: Socket? = null
            try {
                val address = DatagramSocket().use { udp ->
                    udp.broadcast = true
                    udp.soTimeout = 3500
                    val data = "DISCOVER $code".toByteArray()
                    udp.send(DatagramPacket(data, data.size, InetAddress.getByName("255.255.255.255"), 47622))
                    val buffer = ByteArray(128)
                    val response = DatagramPacket(buffer, buffer.size)
                    udp.receive(response)
                    if (!String(response.data, 0, response.length).startsWith("TV_AIR_MOUSE"))
                        throw IllegalStateException("TV discovery failed")
                    response.address
                }
                paired = Socket(address, 47621).apply { soTimeout = 3500 }
                val output = PrintWriter(paired!!.getOutputStream(), true)
                output.println("PAIR $code")
                val answer = paired!!.getInputStream().bufferedReader().readLine()
                if (answer != "PAIRED") throw IllegalStateException("Pairing rejected")
                paired!!.soTimeout = 0
                val finalSocket = paired!!
                runOnUiThread {
                    try { socket?.close() } catch (_: Exception) { }
                    socket = finalSocket
                    writer = output
                    status.text = "✓ Connected to TV"
                }
            } catch (e: Exception) {
                try { paired?.close() } catch (_: Exception) { }
                runOnUiThread { status.text = e.message ?: "Pairing failed" }
            }
        }
    }

    private fun send(command: String) {
        val output = writer
        if (output == null) { status.text = "Pair with TV first"; return }
        thread {
            try { output.println(command) }
            catch (_: Exception) { runOnUiThread { status.text = "Disconnected" } }
        }
    }

    private fun castCard(symbol: String, title: String, subtitle: String, accent: Int, action: () -> Unit): LinearLayout {
        val box = card(0xFF0C2941.toInt(), accent, 20)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        box.setPadding(dp(8), dp(8), dp(8), dp(8))
        val glyph = label(symbol, 22f, Color.WHITE, true)
        box.addView(glyph)
        box.addView(label(title, 11f, Color.WHITE, true))
        box.addView(label(subtitle, 9f, 0xFFD4E2F7.toInt()))
        box.setOnClickListener { action() }
        return box
    }

    private fun mouseChip(title: String, action: () -> Unit) = TextView(this).apply {
        text = "◉  $title"
        textSize = 10f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(0xFFDCE8FA.toInt())
        background = rounded(0xFF0A1C35.toInt(), 18, 0xFF254A78.toInt(), 1)
        setOnClickListener { action() }
    }

    private fun navButton(symbol: String, caption: String, action: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = rounded(0xFF102B50.toInt(), 28, blue, 2)
        addView(label(symbol, 25f, Color.WHITE, true))
        addView(label(caption, 11f, Color.WHITE, true))
        setOnClickListener { action() }
    }

    private fun dpadButton(value: String, center: Boolean = false, action: () -> Unit) = TextView(this).apply {
        text = value
        textSize = if (center) 22f else 34f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = if (center) rounded(0xFF0759D8.toInt(), 50, 0xFF19A5FF.toInt(), 2)
            else rounded(0xFF142B50.toInt(), 22, 0xFF176BC5.toInt(), 1)
        setOnClickListener { action() }
    }

    private fun iconButton(symbol: String, size: Int, accent: Int, action: () -> Unit) = TextView(this).apply {
        text = symbol
        textSize = 27f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = rounded(0xFF10284C.toInt(), 18, accent, 2)
        setOnClickListener { action() }
        layoutParams = LinearParams(size, size)
    }

    private fun actionButton(title: String, color: Int, size: Float, action: () -> Unit) = TextView(this).apply {
        text = title
        textSize = size
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = rounded(color, 14, blue, 1)
        setPadding(dp(10), 0, dp(10), 0)
        setOnClickListener { action() }
    }

    private fun card(color: Int, stroke: Int, radius: Int) = LinearLayout(this).apply {
        background = rounded(color, radius, stroke, 1)
        clipToOutline = true
    }

    private fun rounded(color: Int, radius: Int, stroke: Int = 0, strokeWidth: Int = 0) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (strokeWidth > 0) setStroke(dp(strokeWidth), stroke)
        }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun spacer(height: Int) = View(this).apply { layoutParams = LinearParams(1, dp(height)) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun LinearParams(width: Int, height: Int, weight: Float = 0f) =
        LinearLayout.LayoutParams(if (width < 0) width else dp(width), if (height < 0) height else dp(height), weight)

    override fun onDestroy() {
        castStreamer.stop()
        try { writer?.close(); socket?.close() } catch (_: Exception) { }
        updater.dispose()
        super.onDestroy()
    }
}
