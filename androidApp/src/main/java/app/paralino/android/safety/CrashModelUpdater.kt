package app.paralino.android.safety

import android.content.Context
import app.paralino.core.logg
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads and validates crash-model weight updates.
 *
 * Default source: the Whereabouts Hugging Face repo (free versioned CDN).
 * The user can point at any custom model url in Settings — the file must be
 * architecture-compatible (same layer shapes as the bundled spec) or it is
 * rejected. Validation = byte size matches the bundled spec's parameter
 * count AND the classifier can be constructed from it; a bad file never
 * reaches crash_model_update.bin, so a failed update silently keeps the
 * previous model.
 *
 * The swap takes effect on next app start (SafetyManager prefers
 * crash_model_update.bin over the bundled asset at init).
 */
object CrashModelUpdater {

    /** Whereabouts model repo on HF — raw download of the current weights. */
    const val DEFAULT_MODEL_URL =
        "https://huggingface.co/blazebsc/whereabouts-crash-detection/resolve/main/crash_model_weights.bin"

    private const val UPDATE_FILE = "crash_model_update.bin"
    private const val TMP_SUFFIX = ".new"

    fun updateFile(context: Context): File = File(context.filesDir, UPDATE_FILE)

    /** true if a downloaded update is installed (vs the bundled asset). */
    fun hasCustomModel(context: Context): Boolean = updateFile(context).exists()

    /** expected weights byte count from the bundled spec json. */
    fun expectedBytes(context: Context): Int {
        val spec = context.assets.open("crash_model_spec.json").bufferedReader().use { it.readText() }
        val layers = JSONObject(spec).getJSONObject("layers")
        var count = 0
        for (key in layers.keys()) count += layers.getJSONObject(key).getInt("count")
        return count * 4
    }

    /**
     * Download [url] and, if it validates, install it as the active model.
     * Returns null on success or a human-readable error.
     */
    fun downloadAndInstall(context: Context, url: String): String? {
        // weights come over the network: require HTTPS so a MITM cannot
        // substitute a tampered model on a self-hosted deployment
        val parsed = try { URL(url) } catch (e: Exception) { null }
        if (parsed == null || !parsed.protocol.equals("https", ignoreCase = true)) {
            return "Model URL must use HTTPS"
        }
        val expected = expectedBytes(context)
        val tmp = File(context.filesDir, UPDATE_FILE + TMP_SUFFIX)
        try {
            val connection = parsed.openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.connect()
            if (connection.responseCode !in 200..299) {
                connection.disconnect()
                return "Download failed: HTTP ${connection.responseCode}"
            }
            if (connection.contentLengthLong > expected.toLong()) {
                connection.disconnect()
                return "Incompatible model: expected $expected bytes, got ${connection.contentLengthLong}"
            }
            // stream with a hard cap so a hostile server cannot fill storage
            var tooLarge = false
            tmp.outputStream().use { output ->
                connection.inputStream.use { input ->
                    val buf = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > expected.toLong()) {
                            tooLarge = true
                            break
                        }
                        output.write(buf, 0, n)
                    }
                }
            }
            connection.disconnect()
            if (tooLarge) {
                tmp.delete()
                return "Incompatible model: expected $expected bytes, got more"
            }
        } catch (e: Exception) {
            tmp.delete()
            return "Download failed: ${e.message}"
        }

        // architecture compatibility: byte size must match the bundled spec
        if (tmp.length() != expected.toLong()) {
            tmp.delete()
            return "Incompatible model: expected $expected bytes, got ${tmp.length()}"
        }

        // loadability: construct a classifier from the temp file
        try {
            CrashModelClassifier.fromFile(context, tmp.absolutePath)
        } catch (e: Exception) {
            tmp.delete()
            return "Model failed to load: ${e.message}"
        }

        updateFile(context).delete()
        if (!tmp.renameTo(updateFile(context))) {
            tmp.delete()
            return "Could not activate the downloaded model"
        }
        logg.i("safety", "Crash model updated from $url")
        return null
    }

    /** remove a downloaded update — the bundled asset takes over on next start. */
    fun resetToBundled(context: Context) {
        updateFile(context).delete()
        logg.i("safety", "Crash model reset to bundled")
    }
}
