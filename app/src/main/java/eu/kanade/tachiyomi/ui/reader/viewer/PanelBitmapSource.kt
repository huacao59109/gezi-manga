package eu.kanade.tachiyomi.ui.reader.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import okio.BufferedSource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.decoder.ImageDecoder

/** One instance per loaded image. Its identity also guards against stale enhancement jobs. */
internal class PanelBitmapSource(private val source: BufferedSource) {
    suspend fun openBitmapRegion(region: Rect): Bitmap? = withIOContext {
        source.peek().inputStream().use { stream ->
            val decoder = ImageDecoder.newInstance(stream) ?: return@use null
            try {
                val bounded = Rect(region)
                if (bounded.intersect(0, 0, decoder.width, decoder.height)) {
                    decoder.decode(region = bounded, sampleSize = 1)
                } else {
                    null
                }
            } catch (_: IllegalStateException) {
                null
            } finally {
                decoder.recycle()
            }
        } ?: decodeWithAndroid(region)
    }

    private fun decodeWithAndroid(region: Rect): Bitmap? {
        val bytes = source.peek().readByteArray()
        if (bytes.isEmpty()) return null
        val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BitmapRegionDecoder.newInstance(bytes, 0, bytes.size)
        } else {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
        } ?: return null
        return try {
            val bounded = Rect(region)
            if (!bounded.intersect(0, 0, decoder.width, decoder.height)) return null
            decoder.decodeRegion(bounded, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
        } finally {
            decoder.recycle()
        }
    }
}
