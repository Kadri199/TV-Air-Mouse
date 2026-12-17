package dz.kadri.phoneremote

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import java.io.PrintWriter
import java.net.Socket
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private var socket: Socket? = null
    private var writer: PrintWriter? = null
    private lateinit var status: TextView
    private lateinit var host: EditText
    private var lastX = 0f
    private var lastY = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        root.addView(text("Connect to your TV on the same Wi-Fi network", 13f))
        host = EditText(this).apply {
            hint = "TV IP address (example: 192.168.1.20)"
            setSingleLine(true); setTextColor(Color.WHITE); setHintTextColor(0xFF9AA9BE.toInt())
        }
        root.addView(host, LinearLayout.LayoutParams(-1, 54))
        val connect = Button(this).apply { text = "CONNECT TO TV"; setOnClickListener { connectToTv() } }
        root.addView(connect)
        status = text("Not connected", 13f)
        root.addView(status)

        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        row.addView(button("◀") { send("DPAD_LEFT") })
        row.addView(button("▲") { send("DPAD_UP") })
        row.addView(button("OK") { send("OK") })
        row.addView(button("▼") { send("DPAD_DOWN") })
        row.addView(button("▶") { send("DPAD_RIGHT") })
        root.addView(row)

        val pad = FrameLayout(this).apply {
            setBackgroundColor(0xFF24354D.toInt())
            contentDescription = "Touchpad"
            setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> { lastX = event.x; lastY = event.y; true }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.x - lastX).toInt()
                        val dy = (event.y - lastY).toInt()
                        lastX = event.x; lastY = event.y
                        if (dx != 0 || dy != 0) send("MOVE $dx $dy")
                        true
                    }
                    MotionEvent.ACTION_UP -> { send("TAP"); true }
                    else -> true
                }
            }
        }
        val padLabel = text("TOUCHPAD  •  move finger to control cursor")
        pad.addView(padLabel, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        val padParams = LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(0, 14, 0, 10) }
        root.addView(pad, padParams)

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER }
        actions.addView(button("CURSOR ON") { send("CURSOR_ON") })
        actions.addView(button("CURSOR OFF") { send("CURSOR_OFF") })
        actions.addView(button("BACK") { send("BACK") })
        actions.addView(button("HOME") { send("HOME") })
        root.addView(actions)

        val keyboard = EditText(this).apply {
            hint = "Type here to send text to TV"
            setSingleLine(true); setTextColor(Color.WHITE); setHintTextColor(0xFF9AA9BE.toInt())
        }
        root.addView(keyboard, LinearLayout.LayoutParams(-1, 54))
        root.addView(button("SEND TEXT") { send("TEXT " + keyboard.text.toString()) })
        root.addView(button("CAST / SCREEN MIRRORING — COMING NEXT") {
            Toast.makeText(this, "Casting is the next development stage.", Toast.LENGTH_LONG).show()
        })
        setContentView(root)
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; textSize = 11f; setOnClickListener { action() }
    }

    private fun connectToTv() {
        val address = host.text.toString().trim()
        if (address.isBlank()) { status.text = "Enter the TV IP address"; return }
        thread {
            try {
                val s = Socket(address, 47621)
                val out = PrintWriter(s.getOutputStream(), true)
                runOnUiThread { socket?.close(); socket = s; writer = out; status.text = "Connected to $address" }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Connection failed: check TV app and Wi-Fi" }
            }
        }
    }

    private fun send(command: String) {
        val output = writer
        if (output == null) { status.text = "Connect to TV first"; return }
        thread {
            try { output.println(command) }
            catch (_: Exception) { runOnUiThread { status.text = "Disconnected" } }
        }
    }

    override fun onDestroy() {
        try { writer?.close(); socket?.close() } catch (_: Exception) { }
        super.onDestroy()
    }
}
