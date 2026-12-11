package app.paralino.core.provider

import java.awt.Desktop
import java.net.URI

actual class ComposeUriHandler {
    actual fun openUri(uri: String) {
        if (!Desktop.isDesktopSupported()) {
            throw IllegalArgumentException("Desktop browsing is not supported on this platform")
        }
        Desktop.getDesktop().browse(URI(uri))
    }

    actual companion object {
        actual fun isUrlSchemeSupported(scheme: String): Boolean {
            return Desktop.isDesktopSupported() &&
                scheme.lowercase() in setOf("http", "https", "mailto", "tel")
        }
    }
}
