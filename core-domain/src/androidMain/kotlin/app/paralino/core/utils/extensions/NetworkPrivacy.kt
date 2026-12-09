package app.paralino.core.utils.extensions

import app.paralino.core.db.AppPrefs
import java.net.InetSocketAddress
import java.net.Proxy

/**
 * Network privacy: optionally route all app traffic through a SOCKS5 proxy.
 *
 * The intended companion is Orbot (Tor for Android): start Orbot, set the
 * mode to "orbot", and every request — API, realtime, push, downloads —
 * resolves DNS remotely and exits through Tor. Self-hosters running their
 * backend as an .onion service get IP privacy on both ends.
 */
object NetworkPrivacy {

    const val MODE_DIRECT = ""
    const val MODE_ORBOT = "orbot"
    const val MODE_CUSTOM = "custom"

    fun proxy(appPrefs: AppPrefs): Proxy? {
        return when (appPrefs.proxyMode) {
            MODE_ORBOT -> Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 9050))
            MODE_CUSTOM -> {
                val host = appPrefs.proxyHost.trim()
                val port = appPrefs.proxyPort
                if (host.isBlank() || port !in 1..65535) null
                else Proxy(Proxy.Type.SOCKS, InetSocketAddress(host, port))
            }
            else -> null
        }
    }
}
