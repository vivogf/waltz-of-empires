package io.github.ray.greatpowers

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
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.ray.greatpowers.shared.ui.Glass
import io.github.ray.greatpowers.shared.ui.HudText
import io.github.ray.greatpowers.shared.ui.Palette
import io.github.ray.greatpowers.shared.ui.SheetHeader
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

@Composable
internal fun rememberAndroidQrScanner(): ((onCode: (String) -> Unit) -> Unit)? {
    val context = LocalContext.current
    val hasCamera = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }
    if (!hasCamera) return null

    var scanning by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    var pendingCallback by remember { mutableStateOf<((String) -> Unit)?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            scanning = true
        } else {
            pendingCallback = null
            denied = true
        }
    }

    if (denied) {
        Dialog(
            onDismissRequest = { denied = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                Glass(Modifier.widthIn(max = 360.dp).fillMaxWidth(), high = true) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SheetHeader(stringResource(R.string.qr_scan_title), { denied = false })
                        Text(stringResource(R.string.qr_camera_denied), color = Palette.Text)
                    }
                }
            }
        }
    }

    if (scanning) {
        QrScannerDialog(
            onDecoded = { value ->
                val callback = pendingCallback
                pendingCallback = null
                scanning = false
                callback?.invoke(value)
            },
            onDismiss = {
                pendingCallback = null
                scanning = false
            },
        )
    }

    return remember(context, permissionLauncher) {
        { onCode: (String) -> Unit ->
            denied = false
            pendingCallback = onCode
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                scanning = true
            } else {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun QrScannerDialog(
    onDecoded: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnDecoded by rememberUpdatedState(onDecoded)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val fired = remember { AtomicBoolean(false) }
    val textureView = remember(context) { TextureView(context) }
    var cameraFailed by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, textureView) {
        val thread = HandlerThread("waltz-qr-scanner").apply { start() }
        val bgHandler = Handler(thread.looper)
        val lock = Any()
        val closed = AtomicBoolean(false)
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var reader: ImageReader? = null
        var previewSurface: Surface? = null
        var previewBufferSize: Size? = null
        var sensorDegrees = 0

        fun fail() {
            mainHandler.post {
                if (!closed.get()) cameraFailed = true
            }
        }

        fun closeCamera() {
            synchronized(lock) {
                runCatching { session?.close() }
                session = null
                runCatching { device?.close() }
                device = null
                runCatching { reader?.close() }
                reader = null
                runCatching { previewSurface?.release() }
                previewSurface = null
            }
        }

        fun releaseAll() {
            synchronized(lock) {
                if (closed.get()) return
                closed.set(true)
            }
            closeCamera()
            thread.quitSafely()
        }

        fun openCamera(surfaceTexture: SurfaceTexture, viewWidth: Int, viewHeight: Int) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                fail()
                return
            }
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: run {
                fail()
                return
            }
            val (cameraId, characteristics) = selectCamera(manager) ?: run {
                fail()
                return
            }
            val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: run {
                fail()
                return
            }
            val previewSize = chooseSize(map.getOutputSizes(SurfaceTexture::class.java), 1280, 720)
            val analysisSize = chooseSize(map.getOutputSizes(ImageFormat.YUV_420_888), 1280, 720)
            val sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
            val facing = characteristics.get(CameraCharacteristics.LENS_FACING)
            val afModes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
            val supportsContinuousAf = CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE in afModes
            previewBufferSize = previewSize
            sensorDegrees = sensorOrientation
            configurePreviewTransform(textureView, viewWidth, viewHeight, context, previewSize, sensorOrientation)

            val zxingReader = QRCodeReader()
            val hints = mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
            )

            val imageReader = ImageReader.newInstance(
                analysisSize.width,
                analysisSize.height,
                ImageFormat.YUV_420_888,
                2,
            )
            imageReader.setOnImageAvailableListener({ ir ->
                val decoded = synchronized(lock) {
                    if (closed.get() || fired.get()) return@synchronized null
                    val image = runCatching { ir.acquireLatestImage() }.getOrNull() ?: return@synchronized null
                    try {
                        val rotation = computeRotationDegrees(context, sensorOrientation, facing)
                        decodeQrFromImage(image, rotation, zxingReader, hints)
                    } finally {
                        image.close()
                    }
                }
                if (decoded != null && fired.compareAndSet(false, true)) {
                    mainHandler.post {
                        if (!closed.get()) currentOnDecoded(decoded)
                    }
                }
            }, bgHandler)

            surfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
            val surface = Surface(surfaceTexture)
            synchronized(lock) {
                if (closed.get()) {
                    imageReader.close()
                    surface.release()
                    return
                }
                reader = imageReader
                previewSurface = surface
            }

            try {
                manager.openCamera(
                    cameraId,
                    object : CameraDevice.StateCallback() {
                        override fun onOpened(camera: CameraDevice) {
                            synchronized(lock) {
                                if (closed.get()) {
                                    camera.close()
                                    return
                                }
                                device = camera
                            }
                            try {
                                val targets = listOf(surface, imageReader.surface)
                                @Suppress("DEPRECATION")
                                camera.createCaptureSession(
                                    targets,
                                    object : CameraCaptureSession.StateCallback() {
                                        override fun onConfigured(captureSession: CameraCaptureSession) {
                                            synchronized(lock) {
                                                if (closed.get()) {
                                                    captureSession.close()
                                                    return
                                                }
                                                session = captureSession
                                            }
                                            try {
                                                val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                                    addTarget(surface)
                                                    addTarget(imageReader.surface)
                                                    if (supportsContinuousAf) {
                                                        set(
                                                            CaptureRequest.CONTROL_AF_MODE,
                                                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                                                        )
                                                    }
                                                }.build()
                                                captureSession.setRepeatingRequest(request, null, bgHandler)
                                            } catch (_: Exception) {
                                                fail()
                                            }
                                        }

                                        override fun onConfigureFailed(captureSession: CameraCaptureSession) {
                                            fail()
                                        }
                                    },
                                    bgHandler,
                                )
                            } catch (_: Exception) {
                                synchronized(lock) {
                                    if (device === camera) device = null
                                }
                                runCatching { camera.close() }
                                fail()
                            }
                        }

                        override fun onDisconnected(camera: CameraDevice) {
                            camera.close()
                            fail()
                        }

                        override fun onError(camera: CameraDevice, error: Int) {
                            camera.close()
                            fail()
                        }
                    },
                    bgHandler,
                )
            } catch (_: Exception) {
                closeCamera()
                fail()
            }
        }

        val listener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                openCamera(surface, width, height)
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                previewBufferSize?.let { size ->
                    configurePreviewTransform(textureView, width, height, context, size, sensorDegrees)
                }
            }

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                closeCamera()
                return true
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
        }

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                closeCamera()
                mainHandler.post {
                    if (!closed.get()) currentOnDismiss()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        textureView.surfaceTextureListener = listener
        if (textureView.isAvailable) {
            textureView.surfaceTexture?.let { openCamera(it, textureView.width, textureView.height) }
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            textureView.surfaceTextureListener = null
            releaseAll()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            Glass(Modifier.widthIn(max = 380.dp).fillMaxWidth(), high = true) {
                Column(
                    Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SheetHeader(stringResource(R.string.qr_scan_title), onDismiss)
                    if (cameraFailed) {
                        Text(stringResource(R.string.qr_camera_failed), color = Palette.Error)
                    } else {
                        AndroidView(
                            factory = { textureView },
                            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                        )
                        Text(stringResource(R.string.qr_scan_hint), style = HudText.small, color = Palette.Text2)
                    }
                }
            }
        }
    }
}

private fun selectCamera(manager: CameraManager): Pair<String, CameraCharacteristics>? {
    var fallback: Pair<String, CameraCharacteristics>? = null
    for (id in manager.cameraIdList) {
        val chars = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: continue
        val facing = chars.get(CameraCharacteristics.LENS_FACING)
        if (facing == CameraCharacteristics.LENS_FACING_BACK) return id to chars
        if (fallback == null) fallback = id to chars
    }
    return fallback
}

private fun chooseSize(choices: Array<Size>?, targetWidth: Int, targetHeight: Int): Size {
    if (choices.isNullOrEmpty()) return Size(640, 480)
    val bounded = choices.filter { it.width in 480..1280 && it.height in 360..1280 }
    val pool = if (bounded.isNotEmpty()) bounded else choices.toList()
    val targetArea = targetWidth * targetHeight
    return pool.minByOrNull { abs(it.width * it.height - targetArea) } ?: Size(640, 480)
}

@Suppress("DEPRECATION")
private fun displayRotationEnum(context: Context): Int? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching { context.display.rotation }.getOrNull()
    } else {
        null
    } ?: (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.rotation

private fun configurePreviewTransform(
    view: TextureView,
    viewWidth: Int,
    viewHeight: Int,
    context: Context,
    previewSize: Size,
    sensorOrientation: Int,
) {
    if (viewWidth <= 0 || viewHeight <= 0 || previewSize.width <= 0 || previewSize.height <= 0) return
    val rotationEnum = displayRotationEnum(context)
    val swapForSensor = sensorOrientation == 90 || sensorOrientation == 270
    val natW = (if (swapForSensor) previewSize.height else previewSize.width).toFloat()
    val natH = (if (swapForSensor) previewSize.width else previewSize.height).toFloat()
    val rotated90 = rotationEnum == Surface.ROTATION_90 || rotationEnum == Surface.ROTATION_270
    val displayW = if (rotated90) natH else natW
    val displayH = if (rotated90) natW else natH
    val scale = maxOf(viewWidth / displayW, viewHeight / displayH)
    val matrix = Matrix()
    val centerX = viewWidth / 2f
    val centerY = viewHeight / 2f
    matrix.setScale((natW * scale) / viewWidth, (natH * scale) / viewHeight, centerX, centerY)
    val postRotate = when (rotationEnum) {
        Surface.ROTATION_90 -> -90f
        Surface.ROTATION_180 -> 180f
        Surface.ROTATION_270 -> 90f
        else -> 0f
    }
    if (postRotate != 0f) matrix.postRotate(postRotate, centerX, centerY)
    view.setTransform(matrix)
}

private fun computeRotationDegrees(context: Context, sensorOrientation: Int, lensFacing: Int?): Int {
    val displayDegrees = when (displayRotationEnum(context)) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }
    return if (lensFacing == CameraCharacteristics.LENS_FACING_FRONT) {
        (sensorOrientation + displayDegrees) % 360
    } else {
        (sensorOrientation - displayDegrees + 360) % 360
    }
}

private fun decodeQrFromImage(
    image: Image,
    rotationDegrees: Int,
    reader: QRCodeReader,
    hints: Map<DecodeHintType, Any>,
): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return null

    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val buffer = plane.buffer.duplicate()
    buffer.rewind()
    val raw = ByteArray(buffer.remaining())
    buffer.get(raw)

    val yBytes = ByteArray(width * height)
    for (row in 0 until height) {
        val rowStart = row * rowStride
        if (pixelStride == 1) {
            val copyLen = minOf(width, raw.size - rowStart)
            if (copyLen > 0) System.arraycopy(raw, rowStart, yBytes, row * width, copyLen)
        } else {
            for (col in 0 until width) {
                val srcIdx = rowStart + col * pixelStride
                if (srcIdx < raw.size) yBytes[row * width + col] = raw[srcIdx]
            }
        }
    }

    val rotation = ((rotationDegrees % 360) + 360) % 360
    val (rotated, rotW, rotH) = rotateLuminance(yBytes, width, height, rotation)
    val source = PlanarYUVLuminanceSource(rotated, rotW, rotH, 0, 0, rotW, rotH, false)
    val bitmap = BinaryBitmap(HybridBinarizer(source))
    return try {
        val result = reader.decode(bitmap, hints)
        if (result.barcodeFormat == BarcodeFormat.QR_CODE) result.text else null
    } catch (_: ReaderException) {
        null
    } finally {
        reader.reset()
    }
}

private fun rotateLuminance(
    src: ByteArray,
    width: Int,
    height: Int,
    degrees: Int,
): Triple<ByteArray, Int, Int> = when (degrees) {
    90 -> {
        val dst = ByteArray(src.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                dst[x * height + (height - 1 - y)] = src[y * width + x]
            }
        }
        Triple(dst, height, width)
    }
    180 -> {
        val dst = ByteArray(src.size)
        val last = src.size - 1
        for (i in src.indices) {
            dst[last - i] = src[i]
        }
        Triple(dst, width, height)
    }
    270 -> {
        val dst = ByteArray(src.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                dst[(width - 1 - x) * height + y] = src[y * width + x]
            }
        }
        Triple(dst, height, width)
    }
    else -> Triple(src, width, height)
}
