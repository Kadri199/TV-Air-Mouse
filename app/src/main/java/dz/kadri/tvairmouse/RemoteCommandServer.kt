package dz.kadri.tvairmouse

import android.util.Log
import org.json.JSONObject
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/** Authenticated local-network bridge for the phone companion app. */
class RemoteCommandServer(
    private val pairingPin: String,
    private val onCommand: (String) -> String
) {
    private val acceptExecutor = Executors.newSingleThreadExecutor()
    private val clientExecutor = Executors.newCachedThreadPool()
    @Volatile private var running = false
    @Volatile private var server: ServerSocket? = null

    fun start() {
        if (running) return
        running = true
        acceptExecutor.execute {
            try {
                ServerSocket(PORT).use { listener ->
                    server = listener
                    while (running) {
                        val client = listener.accept()
                        clientExecutor.execute { handle(client) }
                    }
                }
            } catch (e: Exception) {
                if (running) Log.e(TAG, "Remote server stopped", e)
            } finally {
                server = null
                running = false
            }
        }
    }

    private fun handle(client: Socket) {
        client.use { connection ->
            try {
                connection.soTimeout = 2500
                val reader = connection.getInputStream().bufferedReader(Charsets.UTF_8)
                val writer = connection.getOutputStream().bufferedWriter(Charsets.UTF_8)
                val request = JSONObject(reader.readLine() ?: return)
                if (request.optString("pin") != pairingPin) {
                    writer.write("ERR: authentication failed\n")
                } else {
                    writer.write(onCommand(request.optString("command")) + "\n")
                }
                writer.flush()
            } catch (e: Exception) {
                Log.w(TAG, "Invalid remote request", e)
            }
        }
    }

    fun stop() {
        running = false
        try { server?.close() } catch (_: Exception) { }
        acceptExecutor.shutdownNow()
        clientExecutor.shutdownNow()
    }

    companion object {
        const val PORT = 37891
        private const val TAG = "TVAirMouseRemote"
    }
}
