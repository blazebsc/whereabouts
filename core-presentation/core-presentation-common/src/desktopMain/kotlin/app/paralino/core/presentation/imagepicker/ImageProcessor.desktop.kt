package app.paralino.core.presentation.imagepicker

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

internal actual fun platformDecodeImage(bytes: ByteArray, maxSize: Int): ImageBitmap? {
    return try {
        if (bytes.isEmpty()) return null
        Image.makeFromEncoded(bytes).toComposeImageBitmap()
    } catch (e: Exception) {
        null
    }
}

internal actual fun platformEncodeJpeg(image: ImageBitmap, quality: Int): ByteArray {
    val data = Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(EncodedImageFormat.JPEG, quality)
    return data?.bytes ?: ByteArray(0)
}
