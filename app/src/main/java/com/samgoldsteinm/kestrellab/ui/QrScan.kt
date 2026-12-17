package com.samgoldsteinm.kestrellab.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** QR codes in a camera's pictures, read on this device: nothing is sent anywhere. */
object QrCodes {
    /** The words of the QR code in a grey picture (one byte a pixel, `stride` bytes a row), or null. */
    fun read(grey: ByteArray, width: Int, height: Int, stride: Int = width): String? = runCatching {
        val source = PlanarYUVLuminanceSource(grey, stride, height, 0, 0, width, height, false)
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text
    }.getOrNull()

    /** What another Kestrel Lab's code for phones holds: `http://<address>:<port>/?k=<6 digits>`. */
    fun isPadLink(text: String): Boolean = Regex("""^https?://[^/\s]+/?\?k=\d{6}$""").matches(text.trim())
}

/**
 * The camera, over everything, until it sees another Kestrel Lab's QR code for phones: `found` gets its words. As on the
 * iPhone's "Scan its QR code", the camera is asked for first; without it, a way back to typing the address.
 */
@Composable
fun QrScanner(close: () -> Unit, found: (String) -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var refused by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes -> allowed = yes; refused = !yes }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    BackHandler { close() }
    val cancel = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (allowed) AndroidView({ TextureView(it).also { view -> view.surfaceTextureListener = CameraReader(view) { text ->
                if (QrCodes.isPadLink(text)) found(text) else wrong = true
            } } }, Modifier.fillMaxSize(), onRelease = { (it.surfaceTextureListener as? CameraReader)?.close() })
        // The square to aim at.
        if (allowed) Box(Modifier.align(Alignment.Center).size(230.dp).border(3.dp, colours.v, RoundedCornerShape(22.dp)))
        Column(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(20.dp).widthIn(max = 380.dp).glass(18.dp, 0.4f).padding(16.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Txt("Scan the QR code", 18f, weight = 800)
            Txt(when {
                refused -> "Camera access is off. Turn on the camera for Kestrel Lab in Android's settings, or type the address instead."
                !allowed -> "Kestrel Lab asks for the camera, to read the code."
                wrong -> "That code isn't from Kestrel Lab. Point at the code shown with phones as controllers."
                else -> "Point the camera at the code on the other device, shown with phones as controllers."
            }, 14f, weight = 500, colour = Wafer.copy(alpha = 0.8f))
            Pill("Cancel", Modifier.focusRequester(cancel)) { close() }
        }
    }
    LaunchedEffect(Unit) { runCatching { cancel.requestFocus() } }
}

/** The back camera into a TextureView, and each picture's brightness to the QR reader, on a thread of its own. */
private class CameraReader(private val view: TextureView, private val seen: (String) -> Unit) : TextureView.SurfaceTextureListener {
    private val thread = HandlerThread("qr-camera").also { it.start() }
    private val handler = Handler(thread.looper)
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    @Volatile private var closed = false
    @Volatile private var done = false
    private var sensorTurn = 0
    private var size = Size(640, 480)

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) = open(texture)
    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = fit()
    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean { close(); return true }
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}

    @SuppressLint("MissingPermission") // asked for before this is shown
    private fun open(texture: SurfaceTexture) {
        val cameras = view.context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = runCatching {
            cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
                ?: cameras.cameraIdList.firstOrNull()
        }.getOrNull() ?: return
        val about = cameras.getCameraCharacteristics(id)
        sensorTurn = about.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val sizes = about.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
        // Big enough to read a code across the room, small enough to read many a second.
        size = sizes.filter { it.width <= 1280 && it.height <= 960 }.maxByOrNull { it.width * it.height } ?: sizes.minByOrNull { it.width * it.height } ?: size
        texture.setDefaultBufferSize(size.width, size.height)
        Handler(Looper.getMainLooper()).post { fit() }
        val images = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        reader = images
        images.setOnImageAvailableListener({ source ->
            val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            image.use {
                if (done || closed) return@use
                val plane = it.planes[0]
                val bytes = ByteArray(plane.buffer.remaining()).also { into -> plane.buffer.get(into) }
                val words = QrCodes.read(bytes, it.width, it.height, plane.rowStride)
                if (words != null && !done) {
                    if (QrCodes.isPadLink(words)) done = true
                    Handler(Looper.getMainLooper()).post { if (!closed) seen(words) }
                }
            }
        }, handler)
        runCatching {
            cameras.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    if (closed) return device.close()
                    camera = device
                    val preview = Surface(texture)
                    @Suppress("DEPRECATION")
                    device.createCaptureSession(listOf(preview, images.surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(made: CameraCaptureSession) {
                            if (closed) return made.close()
                            session = made
                            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(preview); addTarget(images.surface)
                                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                            }.build()
                            runCatching { made.setRepeatingRequest(request, null, handler) }
                        }
                        override fun onConfigureFailed(made: CameraCaptureSession) {}
                    }, handler)
                }
                override fun onDisconnected(device: CameraDevice) { device.close() }
                override fun onError(device: CameraDevice, error: Int) { device.close() }
            }, handler)
        }
    }

    /** The picture upright and filling the view, as the screen is turned, without stretching. */
    private fun fit() {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w <= 0f || h <= 0f) return
        @Suppress("DEPRECATION")
        val turn = when ((view.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation) {
            Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0
        }
        // The camera's pictures come turned to the device's own way up, stretched over the view.
        val (cw, ch) = if (sensorTurn % 180 == 90) size.height.toFloat() to size.width.toFloat() else size.width.toFloat() to size.height.toFloat()
        val (rw, rh) = if (turn % 180 == 0) cw to ch else ch to cw
        val scale = maxOf(w / rw, h / rh)
        view.setTransform(Matrix().apply {
            setScale(cw / w, ch / h)
            postTranslate(-cw / 2, -ch / 2)
            postRotate(-turn.toFloat())
            postScale(scale, scale)
            postTranslate(w / 2, h / 2)
        })
    }

    fun close() {
        if (closed) return
        closed = true
        handler.post {
            runCatching { session?.close() }
            runCatching { camera?.close() }
            runCatching { reader?.close() }
            thread.quitSafely()
        }
    }
}
