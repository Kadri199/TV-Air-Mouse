package dz.kadri.phoneremote

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.*
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.util.Log
import android.view.Surface
import android.view.OrientationEventListener
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class CastStreamer(private val context: Context, private val onStatus: (String) -> Unit) {
    private val running = AtomicBoolean(false)
    @Volatile private var socket: Socket? = null
    @Volatile private var output: DataOutputStream? = null
    @Volatile private var encoder: MediaCodec? = null
    @Volatile private var encoderSurface: Surface? = null
    @Volatile private var projection: MediaProjection? = null
    @Volatile private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var camera: CameraDevice? = null
    @Volatile private var cameraSession: CameraCaptureSession? = null
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    @Volatile private var cameraIds: List<String> = emptyList()
    @Volatile private var cameraIndex = 0
    private val writeLock = Any()
    @Volatile private var orientationListener: OrientationEventListener? = null
    @Volatile private var lastRotation = -1
    @Volatile private var cameraSensorOrientation = 0
    @Volatile private var cameraIsFront = false

    fun startScreen(host: String, code: String, resultCode: Int, data: Intent) {
        stop()
        thread(name = "PhoneCastStart") {
            try {
                val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val mp = manager.getMediaProjection(resultCode, data)
                    ?: throw IllegalStateException("Android did not grant screen capture")
                projection = mp
                // Promote only after Android has issued the MediaProjection grant.
                CastForegroundService.start(context, true)
                Thread.sleep(350)
                connect(host, code, "SCREEN")
                startOrientationUpdates()
                startVideoEncoder(1280, 720)
                val surface = encoder!!.createInputSurface().also { encoderSurface = it }
                virtualDisplay = mp.createVirtualDisplay("TVAirMouseScreen", 1280, 720, 240,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null)
                running.set(true)
                startPlaybackAudio(mp)
                drainVideo()
            } catch (e: Exception) {
                Log.e("TVAirMouseCast", "Screen cast startup failed", e)
                onStatus("Screen cast failed: ${e.javaClass.simpleName}: ${e.message ?: \"no detail\"}")
                stop()
            }
        }
    }

    fun startCamera(host: String, code: String, front: Boolean = false) {
        stop()
        thread(name = "PhoneCameraStart") {
            try {
                CastForegroundService.start(context, false)
                Thread.sleep(350)
                connect(host, code, "CAMERA")
                val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val ids = manager.cameraIdList.filter { id ->
                    val facing = manager.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.LENS_FACING)
                    facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK ||
                        facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT
                }
                if (ids.isEmpty()) throw IllegalStateException("No camera found")
                cameraIds = ids
                cameraIsFront = front
                cameraIndex = ids.indexOfFirst { id ->
                    manager.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) ==
                        if (front) android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT else android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
                }.coerceAtLeast(0)
                cameraSensorOrientation = manager.getCameraCharacteristics(ids[cameraIndex]).get(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
                startOrientationUpdates()
                startVideoEncoder(1280, 720)
                val surface = encoder!!.createInputSurface().also { encoderSurface = it }
                cameraThread = HandlerThread("PhoneCamera").also { it.start() }
                cameraHandler = Handler(cameraThread!!.looper)
                running.set(true)
                openCamera(manager, ids[cameraIndex], surface)
                drainVideo()
            } catch (e: Exception) {
                Log.e("TVAirMouseCast", "Camera cast startup failed", e)
                onStatus("Camera cast failed: ${e.javaClass.simpleName}: ${e.message ?: \"no detail\"}")
                stop()
            }
        }
    }

    fun switchCamera() {
        val ids = cameraIds
        if (!running.get() || ids.size < 2) { onStatus("Camera switch unavailable"); return }
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        cameraIndex = (cameraIndex + 1) % ids.size
        val characteristics = manager.getCameraCharacteristics(ids[cameraIndex])
        cameraSensorOrientation = characteristics.get(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        cameraIsFront = characteristics.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) ==
            android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT
        try { orientationListener?.disable() } catch (_: Exception) { }
        startOrientationUpdates()
        val surface = encoderSurface ?: return
        closeCamera()
        openCamera(manager, ids[cameraIndex], surface)
    }

    private fun openCamera(manager: CameraManager, id: String, surface: Surface) {
        if (Build.VERSION.SDK_INT >= 23 && context.checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            throw SecurityException("Camera permission is required")
        manager.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(device: CameraDevice) {
                camera = device
                device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        cameraSession = session
                        val request = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                            addTarget(surface)
                            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                        }
                        try { session.setRepeatingRequest(request.build(), null, cameraHandler) }
                        catch (e: Exception) { onStatus("Camera preview failed: ${e.message}") }
                    }
                    override fun onConfigureFailed(session: CameraCaptureSession) { onStatus("Camera setup failed") }
                }, cameraHandler)
            }
            override fun onDisconnected(device: CameraDevice) { device.close(); camera = null }
            override fun onError(device: CameraDevice, error: Int) { device.close(); onStatus("Camera error $error") }
        }, cameraHandler)
    }

    private fun startOrientationUpdates() {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val deviceRotation = when (orientation) {
                    in 45..134 -> 90
                    in 135..224 -> 180
                    in 225..314 -> 270
                    else -> 0
                }
                val rotation = if (cameraIds.isNotEmpty()) {
                    if (cameraIsFront) (cameraSensorOrientation + deviceRotation) % 360
                    else (cameraSensorOrientation - deviceRotation + 360) % 360
                } else deviceRotation
                if (rotation != lastRotation) {
                    lastRotation = rotation
                    sendPacket('R', byteArrayOf(rotation.toByte()))
                }
            }
        }
        orientationListener = listener
        if (listener.canDetectOrientation()) listener.enable()
    }

    private fun connect(host: String, code: String, mode: String) {
        val s = Socket()
        try {
            s.connect(InetSocketAddress(host, 47623), 5000)
            s.tcpNoDelay = true
            s.soTimeout = 5000
        } catch (e: Exception) {
            try { s.close() } catch (_: Exception) { }
            throw IllegalStateException("Cannot reach TV cast receiver at $host:47623 (" + e.javaClass.simpleName + ": " + (e.message ?: "no detail") + ")", e)
        }
        val out = DataOutputStream(s.getOutputStream())
        out.write("CAST $code $mode\n".toByteArray())
        out.flush()
        val answer = DataInputStream(BufferedInputStream(s.getInputStream())).readLine()
        if (answer != "CAST_READY") { s.close(); throw IllegalStateException("TV rejected cast connection") }
        s.soTimeout = 0
        socket = s
        output = out
        onStatus(if (mode == "SCREEN") "Connected — sending screen + supported playback audio" else "Connected — live camera")
    }

    private fun startVideoEncoder(width: Int, height: Int) {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 24)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also {
            it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            it.start()
        }
    }

    private fun drainVideo() {
        val codec = encoder ?: return
        val info = MediaCodec.BufferInfo()
        while (running.get()) {
            val index = codec.dequeueOutputBuffer(info, 10_000)
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    val csd0 = f.getByteBuffer("csd-0")?.let { b -> ByteArray(b.remaining()).also { b.get(it) } } ?: ByteArray(0)
                    val csd1 = f.getByteBuffer("csd-1")?.let { b -> ByteArray(b.remaining()).also { b.get(it) } } ?: ByteArray(0)
                    val meta = java.io.ByteArrayOutputStream().also { bytes ->
                        DataOutputStream(bytes).apply {
                            writeInt(f.getInteger(MediaFormat.KEY_WIDTH)); writeInt(f.getInteger(MediaFormat.KEY_HEIGHT))
                            writeInt(csd0.size); write(csd0); writeInt(csd1.size); write(csd1)
                        }
                    }.toByteArray()
                    sendPacket('F', meta)
                }
                index >= 0 -> {
                    val buffer = codec.getOutputBuffer(index)
                    if (buffer != null && info.size > 0) {
                        val bytes = ByteArray(info.size)
                        buffer.position(info.offset); buffer.limit(info.offset + info.size); buffer.get(bytes)
                        sendPacket('V', bytes)
                    }
                    codec.releaseOutputBuffer(index, false)
                }
            }
        }
    }

    private fun startPlaybackAudio(mp: MediaProjection) {
        if (Build.VERSION.SDK_INT < 29) { onStatus("Screen video works; playback audio capture needs Android 10+") ; return }
        try {
            val config = AudioPlaybackCaptureConfiguration.Builder(mp)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .build()
            val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(44100).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
            val min = AudioRecord.getMinBufferSize(44100, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val record = AudioRecord.Builder().setAudioFormat(format).setBufferSizeInBytes(maxOf(min * 2, 16384))
                .setAudioPlaybackCaptureConfig(config).build()
            audioRecord = record
            record.startRecording()
            thread(name = "PhonePlaybackAudio") {
                val bytes = ByteArray(8192)
                while (running.get()) {
                    val count = record.read(bytes, 0, bytes.size)
                    if (count > 0) sendPacket('A', bytes.copyOf(count))
                }
            }
        } catch (e: Exception) { onStatus("Video started; audio unavailable: ${e.message}") }
    }

    private fun sendPacket(kind: Char, bytes: ByteArray) {
        try {
            synchronized(writeLock) {
                val out = output ?: return
                out.writeByte(kind.code); out.writeInt(bytes.size); out.write(bytes); out.flush()
            }
        } catch (e: Exception) { onStatus("Cast connection lost: ${e.message}"); stop() }
    }

    private fun closeCamera() {
        try { cameraSession?.stopRepeating(); cameraSession?.close() } catch (_: Exception) { }
        cameraSession = null
        try { camera?.close() } catch (_: Exception) { }
        camera = null
    }

    fun stop() {
        running.set(false)
        try { orientationListener?.disable() } catch (_: Exception) { }
        orientationListener = null
        lastRotation = -1
        closeCamera()
        try { audioRecord?.stop(); audioRecord?.release() } catch (_: Exception) { }
        audioRecord = null
        try { virtualDisplay?.release() } catch (_: Exception) { }
        virtualDisplay = null
        try { projection?.stop() } catch (_: Exception) { }
        projection = null
        try { encoder?.stop(); encoder?.release() } catch (_: Exception) { }
        encoder = null
        try { encoderSurface?.release() } catch (_: Exception) { }
        encoderSurface = null
        try { socket?.close() } catch (_: Exception) { }
        socket = null; output = null
        CastForegroundService.stop(context)
        try { cameraThread?.quitSafely() } catch (_: Exception) { }
        cameraThread = null; cameraHandler = null
    }
}
