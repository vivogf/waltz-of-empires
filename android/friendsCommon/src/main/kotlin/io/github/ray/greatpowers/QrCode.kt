package io.github.ray.greatpowers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.github.ray.greatpowers.shared.ui.Glass
import io.github.ray.greatpowers.shared.ui.Palette
import io.github.ray.greatpowers.shared.ui.SheetHeader
import kotlin.math.floor

internal class QrMatrix(val size: Int, val modules: BooleanArray) {
    init {
        require(size > 0 && modules.size == size * size)
    }

    fun get(x: Int, y: Int): Boolean = modules[y * size + x]
}

internal fun encodeQrMatrix(payload: String, margin: Int = 4): QrMatrix {
    require(payload.isNotEmpty())
    val hints = mapOf(
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.MARGIN to margin,
    )
    val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 0, 0, hints)
    val width = matrix.width
    val height = matrix.height
    require(width == height && width > 0)
    val modules = BooleanArray(width * height) { idx ->
        val x = idx % width
        val y = idx / width
        matrix.get(x, y)
    }
    return QrMatrix(width, modules)
}

@Composable
internal fun QrCodeView(
    payload: String,
    contentDescriptionText: String,
    modifier: Modifier = Modifier,
) {
    val matrix = remember(payload) { encodeQrMatrix(payload, margin = 4) }
    Box(
        modifier = modifier
            .background(Color.White)
            .aspectRatio(1f)
            .semantics { contentDescription = contentDescriptionText },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
            drawRect(Color.White)
            val modulePx = floor(minOf(size.width, size.height) / matrix.size).coerceAtLeast(1f)
            val drawSize = modulePx * matrix.size
            val offsetX = floor((size.width - drawSize) / 2f)
            val offsetY = floor((size.height - drawSize) / 2f)
            for (y in 0 until matrix.size) {
                for (x in 0 until matrix.size) {
                    if (matrix.get(x, y)) {
                        drawRect(
                            color = Color.Black,
                            topLeft = Offset(offsetX + x * modulePx, offsetY + y * modulePx),
                            size = Size(modulePx, modulePx),
                        )
                    }
                }
            }
        }
    }
}

internal fun qrDialogProperties(secure: Boolean): DialogProperties {
    if (secure) {
        // Desktop Compose Multiplatform lacks SecureFlagPolicy on DialogProperties; resolve Android's primary constructor safely.
        // Compose UI 1.12.0's binary-compat 5-arg overload ignores securePolicy, so prefer the primary 8-arg constructor.
        val secured = runCatching {
            val policyClass = Class.forName("androidx.compose.ui.window.SecureFlagPolicy")
            val secureOn = policyClass.enumConstants?.firstOrNull { (it as? Enum<*>)?.name == "SecureOn" }
                ?: return@runCatching null
            val b = Boolean::class.javaPrimitiveType
            val ctor8 = runCatching {
                val binderClass = Class.forName("android.os.IBinder")
                DialogProperties::class.java.getConstructor(
                    b, b, policyClass, b, b, String::class.java, Int::class.javaPrimitiveType, binderClass,
                )
            }.getOrNull()
            if (ctor8 != null) {
                ctor8.newInstance(true, true, secureOn, false, true, "", 2, null)
            } else {
                DialogProperties::class.java.getConstructor(
                    b, b, policyClass, b, b, String::class.java,
                ).newInstance(true, true, secureOn, false, true, "")
            }
        }.getOrNull()
        if (secured != null) return secured
    }
    return DialogProperties(usePlatformDefaultWidth = false)
}

@Composable
internal fun InviteQrDialog(
    payload: String,
    caption: String,
    contentDesc: String,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = qrDialogProperties(payload.contains('.')),
    ) {
        Box(
            Modifier.fillMaxWidth().padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Glass(Modifier.widthIn(max = 360.dp).fillMaxWidth(), high = true) {
                Column(
                    Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SheetHeader(lobbyText("Invitation QR", "QR приглашения"), onDismiss)
                    QrCodeView(
                        payload = payload,
                        contentDescriptionText = contentDesc,
                        modifier = Modifier
                            .sizeIn(maxWidth = 260.dp, maxHeight = 260.dp)
                            .fillMaxWidth()
                            .testTag("expanded:qr-view"),
                    )
                    Text(
                        caption,
                        style = MaterialTheme.typography.titleMedium,
                        color = Palette.Gold,
                    )
                }
            }
        }
    }
}
