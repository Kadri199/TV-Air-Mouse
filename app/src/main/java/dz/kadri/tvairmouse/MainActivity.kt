package dz.kadri.tvairmouse

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.security.SecureRandom

class MainActivity : Activity() {
    private lateinit var updater: AppUpdater
    private lateinit var serviceStatusView: TextView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updater = AppUpdater(this)
        val prefs = getSharedPreferences(AirMouseAccessibilityService.PREFS, MODE_PRIVATE)
        var code = prefs.getString(KEY_PAIR_CODE, null)
        if (code.isNullOrBlank()) {
            code = String.format("%06d", SecureRandom().nextInt(1_000_000))
            prefs.edit().putString(KEY_PAIR_CODE, code).apply()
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
        val pairing = TextView(this).apply {
            text = "PHONE PAIRING CODE\n$code"
            textSize = 30f
            setTextColor(0xFF9DBBEA.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 8)
        }
        val info = TextView(this).apply {
            text = "Register your TV remote first. Only that remote controls the pointer; connected keyboards continue controlling Android TV normally.\n\nWhen Air Mouse is ON, hold the remote's OK button for 5 seconds to turn it OFF. Hold OK again for 5 seconds to turn it ON. A short OK press clicks once."
            textSize = 17f
            setTextColor(0xFFD6DEEA.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 22, 0, 28)
        }
        val register = Button(this).apply {
            text = "Register TV remote"
            textSize = 18f
            setOnClickListener {
                getSharedPreferences(AirMouseAccessibilityService.PREFS, MODE_PRIVATE)
                    .edit()
                    .putInt(AirMouseAccessibilityService.KEY_REMOTE_DEVICE_ID,
                        AirMouseAccessibilityService.REMOTE_DEVICE_LEARNING)
                    .apply()
                Toast.makeText(this@MainActivity, "Now press any direction on the TV remote (not the keyboard)", Toast.LENGTH_LONG).show()
            }
        }
        val enable = Button(this).apply {
            text = "Enable Accessibility Service"
            textSize = 18f
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        layout.addView(title)
        layout.addView(pairing)
        layout.addView(info)
        serviceStatusView = TextView(this).apply {
            textSize = 15f
            setTextColor(0xFFFFD08A.toInt())
            gravity = Gravity.CENTER
            setPadding(8, 8, 8, 18)
        }
        layout.addView(serviceStatusView)
        refreshServiceStatus()
        val castReceiver = Button(this).apply {
            text = "Open Screen / Camera Cast Receiver"
            textSize = 18f
            setOnClickListener { startActivity(Intent(this@MainActivity, CastReceiverActivity::class.java)) }
        }
        layout.addView(castReceiver)
        layout.addView(register)
        layout.addView(enable)
        val update = Button(this).apply {
            text = "Check for updates"
            textSize = 18f
            setOnClickListener { updater.checkForUpdates() }
        }
        layout.addView(update)
        setContentView(layout)
    }
    override fun onResume() {
        super.onResume()
        if (::serviceStatusView.isInitialized) refreshServiceStatus()
    }

    private fun refreshServiceStatus() {
        val status = getSharedPreferences(AirMouseAccessibilityService.PREFS, MODE_PRIVATE)
            .getString(AirMouseAccessibilityService.KEY_SERVICE_STATUS, "Not enabled yet")
        serviceStatusView.text = "SERVICE STATUS\n$status"
    }

    override fun onDestroy() { updater.dispose(); super.onDestroy() }
    companion object { const val KEY_PAIR_CODE = "pair_code" }
}
