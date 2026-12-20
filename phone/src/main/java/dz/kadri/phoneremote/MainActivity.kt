package dz.kadri.phoneremote

import android.app.Activity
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
    @Volatile private var tvHost: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updater = AppUpdater(this)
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
        val savedHost = getSharedPreferences("phone_remote", MODE_PRIVATE).getString("paired_tv_host", null)
        val savedCode = getSharedPreferences("phone_remote", MODE_PRIVATE).getString("paired_tv_code", null)
        tvHost = savedHost
        pairingCode = EditText(this).apply {
            hint = "6-digit code shown on TV"
            setSingleLine(true); inputType = 2; gravity = Gravity.CENTER; textSize = 24f
            setTextColor(Color.WHITE)
            if (!savedCode.isNullOrBlank()) setText(savedCode)
            setHintTextColor(0xFF9AA9BE.toInt())
            setBackgroundColor(0xFF24354D.toInt())
            setPadding(16, 0, 16, 0)
        }
        root.addView(pairingCode, LinearLayout.LayoutParams(-1, 54))
        root.addView(button("PAIR WITH TV") { pairWithTv() })
        status = text(if (savedHost != null) "Paired with TV" else "Not connected", 13f)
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
        root.addView(text("Cast phone screen or camera to your paired TV.", 12f))
        root.addView(button("CAST PHONE / CAMERA") {
            val host = tvHost
            val code = pairingCode.text.toString().trim()
            if (host == null || !code.matches(Regex("\\d{6}"))) {
                status.text = "Pair with TV first"
            } else {
                startCasting(host, code)
            }
        })
        setContentView(root)
        // Quietly check on every launch; the user is asked before downloading an update.
        updater.checkForUpdates(silentIfCurrent = true)
    }

    override fun onDestroy() { updater.dispose(); super.onDestroy() }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; textSize = 11f; setOnClickListener { action() }
    }

    private fun startCasting(host: String, code: String) {
        status.text = "Connecting to TV…"
        thread(name = "ReconnectForCasting") {
            var castSocket: Socket? = null
            try {
                castSocket = Socket().apply {
                    connect(java.net.InetSocketAddress(host, 47621), 5000)
                    soTimeout = 5000
                }
                val output = PrintWriter(castSocket.getOutputStream(), true)
                val input = castSocket.getInputStream().bufferedReader()
                output.println("PAIR $code")
                val answer = input.readLine()
                if (answer != "PAIRED") throw IllegalStateException("TV rejected pairing")
                castSocket.soTimeout = 0
                output.println("CAST_VIEW")
                val receiverReply = input.readLine()
                if (receiverReply != "CAST_VIEW_OK") {
                    throw IllegalStateException(receiverReply ?: "TV did not confirm opening its casting receiver")
                }
                val readySocket = castSocket
                runOnUiThread {
                    try { socket?.close() } catch (_: Exception) { }
                    socket = readySocket
                    writer = output
                    status.text = "Opening TV casting receiver…"
                    startActivity(android.content.Intent(this, CastActivity::class.java)
                        .putExtra(CastActivity.EXTRA_HOST, host)
                        .putExtra(CastActivity.EXTRA_CODE, code))
                }
            } catch (e: Exception) {
                try { castSocket?.close() } catch (_: Exception) { }
                runOnUiThread { status.text = "Cannot prepare TV for casting: ${e.message}" }
            }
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
                val hostAddress = address.hostAddress ?: throw IllegalStateException("Cannot read TV address")
                getSharedPreferences("phone_remote", MODE_PRIVATE).edit()
                    .putString("paired_tv_host", hostAddress)
                    .putString("paired_tv_code", code)
                    .apply()
                runOnUiThread {
                    tvHost = hostAddress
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
        try { writer?.close(); socket?.close() } catch (_: Exception) { }
        super.onDestroy()
    }
}
