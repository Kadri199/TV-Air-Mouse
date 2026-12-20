package dz.kadri.tvairmouse

import android.app.Activity
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Bundle
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.util.Log
import android.widget.FrameLayout
import android.widget.TextView
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Receives the private TV Air Mouse cast stream.
 * Wire format: UTF-8 line "CAST <pair-code> SCREEN|CAMERA", then
 * repeated [1-byte type][4-byte big-endian length][payload].
 * V = H.264 Annex-B access unit; A = 44.1 kHz stereo PCM16.
 */
class CastReceiverActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var surfaceView: SurfaceView
    private lateinit var root: FrameLayout
    private val running = AtomicBoolean(false)
    @Volatile private var server: ServerSocket? = null
    @Volatile private var client: Socket? = null
    @Volatile private var decoder: MediaCodec? = null
    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var activeSurface: Surface? = null
    @Volatile private var pendingVideoMeta: ByteArray? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        root = FrameLayout(this)
        surfaceView = SurfaceView(this)
        root.addView(surfaceView, FrameLayout.LayoutParams(-1, -1))
        status = TextView(this).apply {
            text = "TV AIR MOUSE CAST\nWaiting for phone…"
            textSize = 20f
            setTextColor(0xffffffff.toInt())
            setBackgroundColor(0x99000000.toInt())
            gravity = Gravity.CENTER
            setPadding(24, 18, 24, 18)
        }
        root.addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        setContentView(root)
        surfaceView.holder.addCallback(object : android.view.SurfaceHolder.Callback {
            override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                activeSurface = holder.surface
                pendingVideoMeta?.let { meta -> pendingVideoMeta = null; thread(name = "TVAirMouseConfigureVideo") { configureVideo(meta) } }
            }
            override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) { activeSurface = holder.surface }
            override fun surfaceDestroyed(holder: android.view.SurfaceHolder) { activeSurface = null }
        })
        startReceiver()
    }

    private fun startReceiver() {
        if (!running.compareAndSet(false, true)) return
        thread(name = "TVAirMouseCastServer") {
            try {
                ServerSocket(CAST_PORT).use { ss ->
                    server = ss
                    Log.i(TAG, "Cast receiver listening on port " + CAST_PORT)
                    while (running.get()) {
                        val socket = ss.accept()
                        Log.i(TAG, "Incoming cast connection from " + socket.inetAddress.hostAddress)
                        client = socket
                        thread(name = "TVAirMouseCastClient") { receive(socket) }
                    }
                }
            } catch (e: Exception) {
                if (running.get()) showStatus("Receiver error: ${e.message}")
            }
        }
    }

    private fun receive(socket: Socket) {
        try {
            socket.use { s ->
                s.tcpNoDelay = true
                s.soTimeout = 8000
                val input = DataInputStream(BufferedInputStream(s.getInputStream()))
                val hello = input.readLineCompat()
                val code = getSharedPreferences(AirMouseAccessibilityService.PREFS, MODE_PRIVATE)
                    .getString(MainActivity.KEY_PAIR_CODE, "") ?: ""
                if (hello != "CAST $code SCREEN" && hello != "CAST $code CAMERA") {
                    Log.w(TAG, "Rejected cast handshake: pair code or mode mismatch")
                    s.getOutputStream().write("REJECTED\n".toByteArray())
                    return
                }
                Log.i(TAG, "Accepted cast handshake: " + hello.substringAfterLast(' '))
                s.getOutputStream().write("CAST_READY\n".toByteArray())
                s.getOutputStream().flush()
                s.soTimeout = 0
                showStatus(if (hello.endsWith("CAMERA")) "Receiving camera…" else "Receiving phone screen + audio…")
                while (running.get() && !s.isClosed) {
                    val kind = input.read()
                    if (kind < 0) break
                    val length = input.readInt()
                    if (length <= 0 || length > MAX_PACKET) break
                    val data = ByteArray(length)
                    input.readFully(data)
                    when (kind.toChar()) {
                        'F' -> configureVideo(data)
                        'V' -> renderVideo(data)
                        'A' -> playAudio(data)
                        'R' -> if (data.isNotEmpty()) applyPhoneRotation(data[0].toInt() and 0xff)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Cast receive failed", e)
            if (running.get()) showStatus("Cast receive failed: " + e.javaClass.simpleName + ": " + (e.message ?: "no detail"))
        } finally {
            releaseCodecs()
            client = null
        }
    }

    private fun configureVideo(meta: ByteArray) {
        try {
            val input = java.io.DataInputStream(meta.inputStream())
            val width = input.readInt()
            val height = input.readInt()
            val n0 = input.readInt()
            require(n0 in 0..(meta.size - 16))
            val csd0 = ByteArray(n0).also { input.readFully(it) }
            val n1 = input.readInt()
            require(n1 in 0..(meta.size - 16 - n0))
            val csd1 = ByteArray(n1).also { input.readFully(it) }
            val surface = activeSurface
            if (surface == null) {
                pendingVideoMeta = meta.copyOf()
                Log.w(TAG, "Video format arrived before SurfaceView was ready; queued")
                return
            }
            try { decoder?.stop(); decoder?.release() } catch (_: Exception) { }
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
            if (csd0.isNotEmpty()) format.setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(csd0))
            if (csd1.isNotEmpty()) format.setByteBuffer("csd-1", java.nio.ByteBuffer.wrap(csd1))
            decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also {
                it.configure(format, surface, null, 0)
                it.start()
            }
            showStatus("Video stream connected")
        } catch (e: Exception) {
            Log.e(TAG, "Video decoder setup failed", e)
            showStatus("Video decoder setup failed: " + e.javaClass.simpleName + ": " + (e.message ?: "no detail"))
        }
    }

    private fun applyPhoneRotation(rotation: Int) {
        val normalized = ((rotation % 360) + 360) % 360
        runOnUiThread {
            root.post {
                if (normalized == 90 || normalized == 270) {
                    val params = FrameLayout.LayoutParams(root.height, root.width, Gravity.CENTER)
                    surfaceView.layoutParams = params
                    surfaceView.rotation = normalized.toFloat()
                } else {
                    surfaceView.layoutParams = FrameLayout.LayoutParams(-1, -1)
                    surfaceView.rotation = normalized.toFloat()
                }
            }
        }
    }

    private fun renderVideo(bytes: ByteArray) {
        try {
            val codec = decoder ?: return
            val index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) {
                val buffer = codec.getInputBuffer(index) ?: return
                buffer.clear()
                if (bytes.size > buffer.capacity()) return
                buffer.put(bytes)
                codec.queueInputBuffer(index, 0, bytes.size, System.nanoTime() / 1000, 0)
            }
            val info = MediaCodec.BufferInfo()
            var out = codec.dequeueOutputBuffer(info, 0)
            while (out >= 0) {
                codec.releaseOutputBuffer(out, true)
                out = codec.dequeueOutputBuffer(info, 0)
            }
        } catch (_: Exception) { }
    }

    private fun playAudio(bytes: ByteArray) {
        try {
            var track = audioTrack
            if (track == null) {
                val min = AudioTrack.getMinBufferSize(44100, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                track = AudioTrack(AudioManager.STREAM_MUSIC, 44100, AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 16384), AudioTrack.MODE_STREAM)
                track.play()
                audioTrack = track
            }
            track.write(bytes, 0, bytes.size)
        } catch (_: Exception) { }
    }

    private fun showStatus(message: String) {
        runOnUiThread { status.text = "TV AIR MOUSE CAST\n$message" }
    }

    private fun releaseCodecs() {
        pendingVideoMeta = null
        try { decoder?.stop(); decoder?.release() } catch (_: Exception) { }
        decoder = null
        try { audioTrack?.stop(); audioTrack?.release() } catch (_: Exception) { }
        audioTrack = null
    }

    override fun onDestroy() {
        running.set(false)
        try { client?.close(); server?.close() } catch (_: Exception) { }
        releaseCodecs()
        super.onDestroy()
    }

    private fun DataInputStream.readLineCompat(): String {
        val out = StringBuilder()
        while (out.length < 128) {
            val c = read()
            if (c < 0 || c == 10) break
            if (c != 13) out.append(c.toChar())
        }
        return out.toString()
    }

    companion object {
        private const val TAG = "TVAirMouseCastReceiver"
        private const val CAST_PORT = 47623
        private const val MAX_PACKET = 2 * 1024 * 1024
    }
}
