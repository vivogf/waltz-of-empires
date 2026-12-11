package io.github.ray.greatpowers

import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap

/**
 * Recycles a map tile bitmap that the tile caches dropped. The cache removes it from the drawn
 * set first; recycling waits two frames so no frame still in flight draws it.
 */
object BitmapRelease {
    private val main = Handler(Looper.getMainLooper())

    fun release(image: ImageBitmap) {
        main.post {
            Choreographer.getInstance().postFrameCallback {
                Choreographer.getInstance().postFrameCallback {
                    val bitmap = image.asAndroidBitmap()
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            }
        }
    }
}
