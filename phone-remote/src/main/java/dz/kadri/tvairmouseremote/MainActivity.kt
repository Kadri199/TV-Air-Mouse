package dz.kadri.tvairmouseremote

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Companion controller UI. The TV app must include the matching TCP bridge
 * before these commands can be received. Protocol: one JSON object per TCP
 * connection, terminated by newline; TV replies with "OK" or "ERR".
 */
class MainActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var ipInput: EditText
    private lateinit var portInput: EditText
    private lateinit var pinInput: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24, 24, 24, 24)
            setBackgroundColor(0xFF101827.toInt())
        }
        fun label(value: String) = TextView(this).apply {
            text = value
            textSize = 16f
            setTextColor(0xFFE5E7EB.toInt())
        }
        fun field(hintText: String, value: String = "") = EditText(this).apply {
            hint = hintText
            setSingleLine(true)
            setText(value)
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9CA3AF.toInt())
            setPadding(14, 8, 14, 8)
        }
        val title = label("TV Air Mouse Remote").apply {
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        ipInput = field("TV IP address", "192.168.100.6")
        portInput = field("TV control port", "37891")
        pinInput = field("Pairing PIN")
        status = label("Connect after installing the TV-side bridge.")
        root.addView(title)
        root.addView(label("TV address"))
        root.addView(ipInput)
        root.addView(label("Port"))
        root.addView(portInput)
        root.addView(label("Pairing PIN"))
        root.addView(pinInput)
        root.addView(button("Connect / Test") { send("PING") })
        root.addView(status)
        root.addView(button("Toggle cursor / D-pad") { send("TOGGLE_MODE") })
        val pad = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        pad.addView(button("▲") { send("UP") })
        val middle = LinearLayout(this).apply {
            gravity = Gravity.CENTER
        }
        middle.addView(button("◀") { send("LEFT") })
        middle.addView(button("OK") { send("OK") })
        middle.addView(button("▶") { send("RIGHT") })
        pad.addView(middle)
        pad.addView(button("▼") { send("DOWN") })
        root.addView(pad)
        root.addView(button("Long press OK") { send("LONG_OK") })
        root.addView(button("Back") { send("BACK") })
        setContentView(root)
    }

    private fun button(textValue: String, action: () -> Unit) = Button(this).apply {
        text = textValue
        isAllCaps = false
        textSize = 16f
        setOnClickListener { action() }
    }

    private fun send(command: String) {
        val host = ipInput.text.toString().trim()
        val port = portInput.text.toString().toIntOrNull()
        val pin = pinInput.text.toString()
        if (host.isBlank() || port == null || port !in 1..65535 || pin.isBlank()) {
            Toast.makeText(this, "Enter TV IP, port and pairing PIN", Toast.LENGTH_SHORT).show()
            return
        }
        status.text = "Sending $command…"
        io.execute {
            val result = try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), 1800)
                    socket.soTimeout = 1800
                    val payload = JSONObject()
                        .put("pin", pin)
                        .put("command", command)
                        .toString() + "\n"
                    socket.getOutputStream().write(payload.toByteArray(Charsets.UTF_8))
                    socket.getOutputStream().flush()
                    socket.getInputStream().bufferedReader().readLine() ?: "No response"
                }
            } catch (e: Exception) {
                "Connection failed: ${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread {
                status.text = result
            }
        }
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }
}
