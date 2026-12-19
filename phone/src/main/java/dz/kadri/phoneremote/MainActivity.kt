package dz.kadri.phoneremote

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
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
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private lateinit var castStreamer: CastStreamer
    private val screenCaptureRequest = 4101
    private val cameraPermissionRequest = 4102
    private val audioPermissionRequest = 4103

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updater = AppUpdater(this)
        castStreamer = CastStreamer(this) { message -> runOnUiThread { status.text = message } }
        window.statusBarColor = Color.rgb(12, 20, 35)
        window.navigationBarColor = Color.rgb(12, 20, 35)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(20, 24, 20, 18)
            setBackgroundColor(Color.rgb(12, 20, 35))
        }
        fun text(value: String, size: Float = 16f) = TextView(this).apply {
            text = value; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        }
        root.addView(text("TV REMOTE", 27f))
        root.addView(text("Connect your phone and TV to the same Wi-Fi", 13f))
        // Keep the updater near the top so it remains visible on short phone screens.
        root.addView(button("UPDATE PHONE APP") { updater.checkForUpdates() })
        pairingCode = EditText(this).apply {
            hint = "6-digit code shown on TV"
            setSingleLine(true); inputType = 2; gravity = Gravity.CENTER; textSize = 24f
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF9AA9BE.toInt())
            setBackgroundColor(0xFF24354D.toInt())
            setPadding(16, 0, 16, 0)
        }
        root.addView(pairingCode, LinearLayout.LayoutParams(-1, 54))
        root.addView(button("PAIR WITH TV") { pairWithTv() })
        status = text("Not connected", 13f)
        root.addView(status)
        root.addView(button("CAST PHONE SCREEN + AUDIO") { requestScreenCast() })
        root.addView(button("CAST CAMERA") { requestCameraCast() })
        root.addView(button("SWITCH FRONT / REAR CAMERA") { castStreamer.switchCamera() })
        root.addView(button("STOP CASTING") { castStreamer.stop(); status.text = "Casting stopped" })

        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        row.addView(button("◀") { send("DPAD_LEFT") })
        row.addView(button("▲") { send("DPAD_UP") })
        row.addView(button("OK") { send("OK") })
        row.addView(button("▼") { send("DPAD_DOWN") })
        row.addView(button("▶") { send("DPAD_RIGHT") })
        root.addView(row)

        val pad = FrameLayout(this).apply {
            setBackgroundColor(0xFF24354D.toInt())
            setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        lastX = event.x; lastY = event.y; moved = false; true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.x - lastX).toInt()
                        val dy = (event.y - lastY).toInt()
                        lastX = event.x; lastY = event.y
                        if (dx != 0 || dy != 0) {
                            moved = true
                            send("MOVE $dx $dy")
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) send("TAP")
                        true
                    }
                    else -> true
                }
            }
        }
        pad.addView(text("TOUCHPAD\nSlide to move • Tap to click", 15f),
            FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        root.addView(pad, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            setMargins(0, 14, 0, 10)
        })

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER }
        actions.addView(button("MOUSE ON") { send("CURSOR_ON") })
        actions.addView(button("MOUSE OFF") { send("CURSOR_OFF") })
        root.addView(actions)
        val actions2 = LinearLayout(this).apply { gravity = Gravity.CENTER }
        actions2.addView(button("BACK") { send("BACK") })
        actions2.addView(button("HOME") { send("HOME") })
        root.addView(actions2)
        setContentView(root)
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

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; textSize = 11f; setOnClickListener { action() }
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
                    status.text = "Paired with TV"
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

    override fun onDestroy() {
        castStreamer.stop()
        try { writer?.close(); socket?.close() } catch (_: Exception) { }
        super.onDestroy()
    }
}
