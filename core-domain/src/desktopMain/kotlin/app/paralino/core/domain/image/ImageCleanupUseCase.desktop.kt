package app.paralino.core.domain.image

import java.io.File

internal actual fun deleteImagePickerTempFiles() {
    val base = System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }
        ?: "${System.getProperty("user.home")}/.cache"
    File(base, "paralino/${PickedImageResult.IMAGE_PICKER_CACHE_DIR}").deleteRecursively()
}
