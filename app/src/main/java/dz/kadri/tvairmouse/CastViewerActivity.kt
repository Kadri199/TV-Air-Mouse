package dz.kadri.tvairmouse

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.graphics.BitmapFactory
import java.io.DataInputStream
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** Receives authenticated length-prefixed JPEG frames on a dynamically assigned TCP port. */
class CastViewerActivity : Activity() {
    @Volatile private var running = false
    @Volatile private var client: Socket? = null
    private var server: ServerSocket? = null
    private lateinit var image: ImageView
    private lateinit var label: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(0xFF000000.toInt()) }
        label = TextView(this).apply {
            text = "Waiting for paired phone stream…"
            textSize = 18f; setTextColor(-1); gravity = Gravity.CENTER
            setBackgroundColor(0x99000000.toInt()); setPadding(24, 18, 24, 18)
        }
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()); addView(image, FrameLayout.LayoutParams(-1,-1)); addView(label, FrameLayout.LayoutParams(-1,-2, Gravity.CENTER)) }
        setContentView(root)
        running = true
        thread(name = "PhoneCastReceiver") {
            try {
                server = ServerSocket(0)
                getSharedPreferences(AirMouseAccessibilityService.PREFS, MODE_PRIVATE).edit().putInt(AirMouseAccessibilityService.KEY_CAST_PORT, server!!.localPort).apply()
                while (running) {
                    val peer = server!!.accept()
                    client = peer
                    peer.tcpNoDelay = true
                    runOnUiThread { label.text = "Connected — receiving stream"; label.visibility = View.VISIBLE }
                    DataInputStream(peer.getInputStream()).use { input ->
                        val suppliedCode = try { input.readUTF() } catch (_: Exception) { "" }
                        val expectedCode = getSharedPreferences(AirMouseAccessibilityService.PREFS, MODE_PRIVATE)
                            .getString(MainActivity.KEY_PAIR_CODE, "") ?: ""
                        if (suppliedCode != expectedCode || expectedCode.isBlank()) {
                            peer.close()
                            return@use
                        }
                        while (running && !peer.isClosed) {
                            val size = try { input.readInt() } catch (_: Exception) { break }
                            if (size <= 0 || size > 12 * 1024 * 1024) break
                            val bytes = ByteArray(size)
                            input.readFully(bytes)
                            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                            runOnUiThread {
                                image.setImageBitmap(bitmap)
                                label.visibility = View.GONE
                            }
                        }
                    }
                    try { peer.close() } catch (_: Exception) {}
                    client = null
                    if (running) runOnUiThread { label.text = "Stream disconnected — waiting…"; label.visibility = View.VISIBLE }
                }
            } catch (e: Exception) {
                if (running) runOnUiThread { label.text = "Receiver error: ${e.message}"; label.visibility = View.VISIBLE }
            }
        }
    }

    override fun onDestroy() {
        running = false
        getSharedPreferences(AirMouseAccessibilityService.PREFS, MODE_PRIVATE).edit().putInt(AirMouseAccessibilityService.KEY_CAST_PORT, 0).apply()
        try { client?.close(); server?.close() } catch (_: Exception) {}
        super.onDestroy()
    }
}
