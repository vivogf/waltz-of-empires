package io.github.ray.greatpowers.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ray.greatpowers.shared.map.ImageUpload
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records what the tile upload ([ImageUpload]) makes of an ALPHA_8 tile on this device: the
 * bitmap config after the upload, its byte count and buffer format, and its pixel read back.
 * The border tiles stay ARGB unless an ALPHA_8 tile survives the upload (architecture §6.1).
 */
@RunWith(AndroidJUnit4::class)
class TileUploadConfigTest {
    @Test
    fun alpha8TileAfterUpload() {
        val soft = ImageBitmap(64, 64, ImageBitmapConfig.Alpha8)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(soft), Size(64f, 64f)) {
            drawRect(Color.Black.copy(alpha = 0.6f))
        }
        val before = soft.asAndroidBitmap()
        val beforeConfig = before.config.toString()
        val beforeBytes = before.allocationByteCount
        val up = ImageUpload.upload(soft).asAndroidBitmap()
        // A hardware bitmap cannot be drawn on a software canvas: read it back first.
        val back = if (up.config == Bitmap.Config.HARDWARE) up.copy(Bitmap.Config.ARGB_8888, false) else up
        val out = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(back, 0f, 0f, Paint().apply { color = android.graphics.Color.RED })
        val px = out.getPixel(32, 32)
        val readBack = back.getPixel(32, 32)
        val result = JSONObject()
            .put("sdk", Build.VERSION.SDK_INT)
            .put("before", beforeConfig).put("beforeBytes", beforeBytes)
            .put("after", up.config.toString()).put("afterBytes", up.allocationByteCount)
            .put("hardwareFormat", if (Build.VERSION.SDK_INT >= 31 && up.config == Bitmap.Config.HARDWARE) up.hardwareBuffer.format else -1)
            .put("readBackArgb", "%08x".format(readBack))
            .put("drawnArgb", "%08x".format(px))
        TestOutput.write("alpha8-upload.json", result.toString(1))
        println("alpha8 upload: $result")
    }
}
