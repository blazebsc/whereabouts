package app.paralino.core.ui.imagepicker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import app.paralino.core.domain.image.PickedImageResult
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

@Composable
actual fun rememberPhotoPickerLauncher(onResult: (PickedImageResult) -> Unit): () -> Unit {
    val currentOnResult by rememberUpdatedState(onResult)
    return remember {
        {
            val chooser = JFileChooser()
            chooser.fileFilter = FileNameExtensionFilter("Images", "jpg", "jpeg", "png", "webp", "gif", "bmp")
            if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) {
                currentOnResult(PickedImageResult.Cancelled)
            } else {
                val file: File = chooser.selectedFile
                val result = try {
                    when {
                        file.length() > PickedImageResult.MAX_PICKED_IMAGE_BYTES -> PickedImageResult.TooLarge
                        else -> PickedImageResult.Picked(file.readBytes())
                    }
                } catch (e: Exception) {
                    PickedImageResult.Failed
                }
                currentOnResult(result)
            }
        }
    }
}

@Composable
actual fun rememberFilePickerLauncher(onResult: (PickedImageResult) -> Unit): () -> Unit =
    rememberPhotoPickerLauncher(onResult)

@Composable
actual fun rememberCameraLauncher(onResult: (PickedImageResult) -> Unit): (() -> Unit)? = null

@Composable
actual fun rememberOpenAppSettings(): () -> Unit = {}
