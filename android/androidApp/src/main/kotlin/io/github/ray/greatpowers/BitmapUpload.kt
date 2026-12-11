package io.github.ray.greatpowers

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * Uploads a baked overlay tile to the GPU on the calling (bake) thread: a hardware bitmap needs
 * no upload in the frame sync, which the main thread waits for. Before API 26 there are no
 * hardware bitmaps and the tile stays as it is.
 */
object BitmapUpload {
    fun upload(image: ImageBitmap): ImageBitmap {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return image
        val bitmap = image.asAndroidBitmap()
        if (bitmap.config == Bitmap.Config.HARDWARE) return image
        val hardware = bitmap.copy(Bitmap.Config.HARDWARE, false) ?: return image
        bitmap.recycle()
        return hardware.asImageBitmap()
    }
}
