package dz.kadri.phoneremote

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.widget.*
import java.io.PrintWriter
import java.net.Socket
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private var socket: Socket? = null
    @Volatile private var writer: PrintWriter? = null
    private lateinit var status: TextView
    private lateinit var host: EditText
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false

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
        root.addView(text("Connect your phone and TV to the same Wi-Fi", 13f))
        host = EditText(this).apply {
            hint = "TV IP address (example: 192.168.1.20)"
            setSingleLine(true); setTextColor(Color.WHITE); setHintTextColor(0xFF9AA9BE.toInt())
        }
        root.addView(host, LinearLayout.LayoutParams(-1, 54))
        root.addView(button("CONNECT TO TV") { connectToTv() })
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
        root.addView(text("Screen and camera casting will be added after remote connection is stable.", 12f))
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
                val newSocket = Socket(address, 47621)
                val newWriter = PrintWriter(newSocket.getOutputStream(), true)
                runOnUiThread {
                    try { socket?.close() } catch (_: Exception) { }
                    socket = newSocket
                    writer = newWriter
                    status.text = "Connected to $address"
                }
            } catch (_: Exception) {
                runOnUiThread { status.text = "Connection failed — TV receiver is not available yet" }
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
