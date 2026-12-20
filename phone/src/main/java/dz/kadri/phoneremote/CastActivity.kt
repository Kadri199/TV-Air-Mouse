package dz.kadri.phoneremote

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.hardware.camera2.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.Bundle
import android.util.Log
import android.os.Handler
import android.os.HandlerThread
import android.view.Gravity
import android.view.Surface
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.Socket
import java.net.DatagramSocket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class CastActivity : Activity() {
    private lateinit var host: String
    private lateinit var pairCode: String
    private lateinit var status: TextView
    private var streamSocket: Socket? = null
    private var output: DataOutputStream? = null
    private val active = AtomicBoolean(false)
    private var projection: MediaProjection? = null
    private var camera: CameraDevice? = null
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var imageReader: ImageReader? = null
    private var display: android.hardware.display.VirtualDisplay? = null
    private var screenThread: HandlerThread? = null
    private var screenHandler: Handler? = null
    private var cameraFront = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        host = intent.getStringExtra(EXTRA_HOST) ?: run { finish(); return }
        pairCode = intent.getStringExtra(EXTRA_CODE) ?: run { finish(); return }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(24,32,24,32) }
        status = TextView(this).apply { text = "Choose what to cast to your TV"; textSize = 18f; gravity = Gravity.CENTER }
        root.addView(status)
        root.addView(button("CAST PHONE SCREEN") { requestScreenCapture() })
        root.addView(button("CAST REAR CAMERA") { cameraFront = false; startCamera() })
        root.addView(button("CAST FRONT CAMERA") { cameraFront = true; startCamera() })
        root.addView(button("STOP CASTING") { stopStream(); status.text = "Casting stopped" })
        setContentView(root)
    }

    private fun button(title: String, action: () -> Unit) = Button(this).apply { text = title; setOnClickListener { action() } }

    // Network discovery and TCP connection must never run on Android's UI thread.
    private fun connect(mode: String, onComplete: (Boolean) -> Unit) {
        stopStream()
        status.text = "Connecting to TV casting receiver…"
        thread(name = "PhoneCastConnect") {
            val success = try {
                val port = discoverCastPort()
                val connected = Socket().apply {
                    connect(java.net.InetSocketAddress(host, port), 4000)
                    tcpNoDelay = true
                    soTimeout = 0
                }
                val stream = DataOutputStream(connected.getOutputStream())
                stream.writeUTF(pairCode)
                stream.flush()
                streamSocket = connected
                output = stream
                active.set(true)
                true
            } catch (e: Exception) {
                val detail = "${e.javaClass.simpleName}: ${e.message ?: "no details"}"
                Log.e("PhoneCast", "Could not connect to TV receiver at $host", e)
                runOnUiThread {
                    status.text = "Cannot connect to TV casting receiver: $detail"
                }
                false
            }
            runOnUiThread {
                if (success) status.text = "Connected — casting $mode"
                onComplete(success)
            }
        }
    }

    private fun discoverCastPort(): Int {
        DatagramSocket().use { udp ->
            udp.soTimeout = 700
            repeat(8) {
                val request = "CAST_DISCOVER $pairCode".toByteArray()
                udp.send(java.net.DatagramPacket(request, request.size, java.net.InetAddress.getByName(host), 47622))
                try {
                    val buffer = ByteArray(128)
                    val response = java.net.DatagramPacket(buffer, buffer.size)
                    udp.receive(response)
                    val parts = String(response.data, 0, response.length).trim().split(" ")
                    if (parts.size == 2 && parts[0] == "TV_AIR_MOUSE_CAST") return parts[1].toInt()
                } catch (_: java.net.SocketTimeoutException) { }
            }
        }
        throw IllegalStateException("TV casting receiver not found. Reopen Cast Phone / Camera.")
    }

    private fun sendFrame(bytes: ByteArray) {
        if (!active.get()) return
        try {
            val out = output ?: return
            synchronized(out) { out.writeInt(bytes.size); out.write(bytes); out.flush() }
        } catch (e: Exception) { runOnUiThread { status.text = "Casting connection lost: ${e.message}" }; stopStream() }
    }

    private fun requestScreenCapture() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(manager.createScreenCaptureIntent(), 502)
    }

    @Deprecated("Use the platform screen capture permission flow")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 502 && resultCode == RESULT_OK && data != null) startScreen(resultCode, data)
        else if (requestCode == 502) status.text = "Screen capture permission was cancelled"
    }

    private fun startScreen(resultCode: Int, data: Intent) {
        connect("phone screen") { connected ->
            if (!connected) return@connect
            try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            val metrics = resources.displayMetrics
            val width = (metrics.widthPixels / 2).coerceAtLeast(320)
            val height = (metrics.heightPixels / 2).coerceAtLeast(320)
            screenThread = HandlerThread("PhoneScreenCast").also { it.start() }
            screenHandler = Handler(screenThread!!.looper)
            val reader = ImageReader.newInstance(width, height, android.graphics.PixelFormat.RGBA_8888, 3)
            imageReader = reader
            reader.setOnImageAvailableListener({ source ->
                val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                try { sendFrame(rgbaToJpeg(image)) } finally { image.close() }
            }, screenHandler)
            display = projection!!.createVirtualDisplay("TVAirMouseCast", width, height, metrics.densityDpi,
                android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, null)
            } catch (e: Exception) { status.text = "Screen casting failed: ${e.message}"; stopStream() }
        }
    }

    private fun rgbaToJpeg(image: Image): ByteArray {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val padded = Bitmap.createBitmap(image.width + rowPadding / pixelStride, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(buffer)
        val bitmap = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        val bytes = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 65, bytes)
        padded.recycle(); bitmap.recycle()
        return bytes.toByteArray()
    }

    private fun startCamera() {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 501); return
        }
        connect("camera") { connected ->
            if (!connected) return@connect
            cameraThread = HandlerThread("PhoneCameraCast").also { it.start() }
            cameraHandler = Handler(cameraThread!!.looper)
            val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            try {
            val id = manager.cameraIdList.firstOrNull { id ->
                val facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
                facing == if (cameraFront) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            } ?: manager.cameraIdList.first()
            val size = manager.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.JPEG)?.filter { it.width <= 1280 }?.maxByOrNull { it.width * it.height }
                ?: android.util.Size(640, 480)
            val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ source ->
                val frame = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                try { sendFrame(frame.planes[0].buffer.let { b -> ByteArray(b.remaining()).also { b.get(it) } }) }
                finally { frame.close() }
            }, cameraHandler)
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    camera = device
                    val request = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                        addTarget(reader.surface)
                        set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                        set(CaptureRequest.JPEG_QUALITY, 65.toByte())
                    }.build()
                    device.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(session: CameraCaptureSession) {
                            try { session.setRepeatingRequest(request, null, cameraHandler) }
                            catch (e: Exception) { runOnUiThread { status.text = "Camera stream failed: ${e.message}" } }
                        }
                        override fun onConfigureFailed(session: CameraCaptureSession) {
                            runOnUiThread { status.text = "Camera could not start" }
                        }
                    }, cameraHandler)
                }
                override fun onDisconnected(device: CameraDevice) { device.close(); camera = null }
                override fun onError(device: CameraDevice, error: Int) { device.close(); camera = null; runOnUiThread { status.text = "Camera error: $error" } }
            }, cameraHandler)
            } catch (e: Exception) { status.text = "Camera failed: ${e.message}"; stopStream() }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == 501 && results.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) startCamera()
        else if (requestCode == 501) status.text = "Camera permission denied"
    }

    private fun stopStream() {
        active.set(false)
        try { display?.release(); display = null; projection?.stop(); projection = null } catch (_: Exception) {}
        try { camera?.close(); camera = null; imageReader?.close(); imageReader = null; cameraThread?.quitSafely(); cameraThread = null; screenThread?.quitSafely(); screenThread = null; screenHandler = null } catch (_: Exception) {}
        try { output?.let { synchronized(it) { it.writeInt(0); it.flush() } }; streamSocket?.close() } catch (_: Exception) {}
        output = null; streamSocket = null
    }

    override fun onDestroy() { stopStream(); super.onDestroy() }

    companion object { const val EXTRA_HOST = "tv_host"; const val EXTRA_CODE = "pair_code" }
}
