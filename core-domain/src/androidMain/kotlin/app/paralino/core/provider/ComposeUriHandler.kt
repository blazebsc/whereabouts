package app.paralino.core.provider

import android.content.Intent
import android.net.Uri
import app.paralino.core.utils.extensions.openUri

actual class ComposeUriHandler {
    actual fun openUri(uri: String) {
        CoreAppClass.instance.applicationContext.openUri(uri)
    }

    actual companion object {
        actual fun isUrlSchemeSupported(scheme: String): Boolean {
            val context = CoreAppClass.instance.applicationContext
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("$scheme://"))
            return intent.resolveActivity(context.packageManager) != null
        }
    }
}