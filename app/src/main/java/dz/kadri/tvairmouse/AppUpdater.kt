package dz.kadri.tvairmouse

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ClipData
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class AppUpdater(private val activity: Activity) {
    private var downloadId = -1L
    private val downloads = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) != downloadId) return
            val query = DownloadManager.Query().setFilterById(downloadId)
            val cursor = downloads.query(query)
            val status = try {
                if (cursor != null && cursor.moveToFirst())
                    cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                else DownloadManager.STATUS_FAILED
            } catch (_: Exception) {
                DownloadManager.STATUS_FAILED
            } finally {
                cursor?.close()
            }
            if (status != DownloadManager.STATUS_SUCCESSFUL) {
                Toast.makeText(activity, "APK download did not complete successfully.", Toast.LENGTH_LONG).show()
                return
            }
            val uri = downloads.getUriForDownloadedFile(downloadId)
            if (uri == null) {
                Toast.makeText(activity, "Download finished, but Android did not provide the APK file.", Toast.LENGTH_LONG).show()
                return
            }
            if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
                Toast.makeText(activity, "Allow installs from this app, then tap Check for updates again.", Toast.LENGTH_LONG).show()
                activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.packageName)))
                return
            }
            val install = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                setData(uri)
                clipData = ClipData.newRawUri("TV Air Mouse update", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                activity.startActivity(install)
                Toast.makeText(activity, "Android installer opened. Choose Install to finish the update.", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(activity, "Cannot open Android installer: " + e.javaClass.simpleName + ": " + (e.message ?: "unknown error"), Toast.LENGTH_LONG).show()
            }
        }
    }

    init {
        registerDownloadReceiver()
    }

    @Suppress("DEPRECATION")
    private fun registerDownloadReceiver() {
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else activity.registerReceiver(receiver, filter)
    }

    fun checkForUpdates(silentIfCurrent: Boolean = false) {
        if (!silentIfCurrent) Toast.makeText(activity, "Checking for updates…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val connection = URL("https://api.github.com/repos/Kadri199/TV-Air-Mouse/releases/tags/tv-air-mouse-latest")
                    .openConnection() as HttpURLConnection
                connection.connectTimeout = 10000
                connection.readTimeout = 10000
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                connection.disconnect()
                val remoteCode = Regex("Version code: (\\d+)").find(release.optString("body"))
                    ?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val currentCode = installedVersionCode()

                val assets = release.getJSONArray("assets")
                var apkUrl: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    if (asset.optString("name") == "app-release.apk") {
                        apkUrl = asset.optString("browser_download_url")
                        break
                    }
                }
                activity.runOnUiThread {
                    if (remoteCode <= currentCode) {
                        if (!silentIfCurrent) Toast.makeText(activity, "You already have the latest version.", Toast.LENGTH_LONG).show()
                    } else if (apkUrl.isNullOrBlank()) {
                        Toast.makeText(activity, "Update APK not found on GitHub.", Toast.LENGTH_LONG).show()
                    } else if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
                        Toast.makeText(activity, "Allow installs from this app, then tap Check for updates again.", Toast.LENGTH_LONG).show()
                        activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + activity.packageName)))
                    } else {
                        AlertDialog.Builder(activity)
                            .setTitle("Update available")
                            .setMessage("TV Air Mouse version $remoteCode is available. Download and install it now?")
                            .setNegativeButton("Later", null)
                            .setPositiveButton("Update") { _, _ ->
                        val request = DownloadManager.Request(Uri.parse(apkUrl))
                            .setTitle("TV Air Mouse update")
                            .setDescription("Downloading version " + remoteCode)
                            .setMimeType("application/vnd.android.package-archive")
                            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "app-release.apk")
                        downloadId = downloads.enqueue(request)
                        Toast.makeText(activity, "Update downloading. The installer will open when ready.", Toast.LENGTH_LONG).show()
                            }
                            .show()
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    Toast.makeText(activity, "Update check failed: " + (e.message ?: "network error"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun installedVersionCode(): Long =
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionCode.toLong()

    fun dispose() {
        try { activity.unregisterReceiver(receiver) } catch (_: Exception) { }
    }
}
