package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.graphics.Bitmap
import tachiyomi.decoder.ImageDecoder
import java.io.InputStream

internal data class ImageDecoderBounds(
    val width: Int,
    val height: Int,
)

internal fun decodeImageDecoderBounds(stream: InputStream): ImageDecoderBounds? {
    val decoder = ImageDecoder.newInstance(stream) ?: return null
    return try {
        ImageDecoderBounds(
            width = decoder.width,
            height = decoder.height,
        )
    } catch (_: IllegalStateException) {
        null
    } finally {
        decoder.recycle()
    }
}

internal fun decodeImageDecoderBitmap(
    stream: InputStream,
    sampleSize: Int = 1,
): Bitmap? {
    val decoder = ImageDecoder.newInstance(stream) ?: return null
    return try {
        decoder.decode(sampleSize = sampleSize)
    } catch (_: IllegalStateException) {
        null
    } finally {
        decoder.recycle()
    }
}
