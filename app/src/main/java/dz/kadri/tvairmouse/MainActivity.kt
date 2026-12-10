package dz.kadri.tvairmouse

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.security.SecureRandom

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("remote_bridge", MODE_PRIVATE)
        val pairingPin = prefs.getString("pin", null) ?: (100000 + SecureRandom().nextInt(900000)).toString().also {
            prefs.edit().putString("pin", it).apply()
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(36, 28, 36, 28)
            setBackgroundColor(0xFF101827.toInt())
        }

        val title = TextView(this).apply {
            text = "TV Air Mouse"
            textSize = 30f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
        }
        val info = TextView(this).apply {
            text = "Enable the accessibility service to use the pointer over other TV apps.\n\nPhone pairing PIN: $pairingPin\nControl port: 37891\n\nEnter this PIN in TV Air Mouse Remote on your phone. Keep it private."
            textSize = 18f
            setTextColor(0xFFD6DEEA.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 22, 0, 28)
        }
        val enable = Button(this).apply {
            text = "Enable Air Mouse"
            textSize = 18f
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        val test = Button(this).apply {
            text = "Open Android settings"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }

        layout.addView(title)
        layout.addView(info)
        layout.addView(enable)
        layout.addView(test)
        setContentView(layout)
    }
}
