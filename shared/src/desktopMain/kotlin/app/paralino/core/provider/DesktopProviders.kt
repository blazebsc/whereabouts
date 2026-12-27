package app.paralino.core.provider

import app.paralino.core.db.AppPrefs
import app.paralino.core.domain.location.LocationCacheRepository
import app.paralino.core.domain.notifications.IGroupActivityNotificationPresenter
import app.paralino.core.domain.notifications.IInfoMessagesNotificationPresenter
import app.paralino.core.domain.notifications.IPlaceActivityNotificationPresenter
import app.paralino.core.domain.notifications.IPushNotificationPresenter
import app.paralino.core.domain.notifications.ISosNotificationPresenter
import app.paralino.core.domain.notifications.PushNotificationHandler
import app.paralino.core.logg
import app.paralino.core.models.AppBuildConfig
import app.paralino.core.models.AppFlavor
import app.paralino.core.models.Resource
import app.paralino.core.models.base.BillingConfigData
import app.paralino.core.models.base.ConfigData
import app.paralino.core.models.location.LocationProviderType
import app.paralino.core.models.location.LocationUpdateDataFromDevice
import app.paralino.core.presentation.common.NetworkQualityMonitor
import app.paralino.core.repo.base.AppConfigRepository
import app.paralino.core.app_rating.IAppRatingPresenter
import app.paralino.core.app_update.IAppUpdateManager
import app.paralino.core.repo.location.IGeofenceManager
import app.paralino.core.models.places.GroupPlaceGeofenceData
import app.paralino.core.repo.user.IPushProviderManager
import app.paralino.core.utils.extensions.nowUTC
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.datetime.toLocalDateTime
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.text.DecimalFormat
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// --- Device / status providers -------------------------------------------------

class DeviceApiProviderDesktop(
    private val appConfig: AppConfigRepository,
    locationStatusProvider: ILocationStatusProvider,
    connectionStatusProvider: IConnectionStatusProvider,
    notificationStatusProvider: INotificationStatusProvider,
) : IDeviceApiProvider(locationStatusProvider, connectionStatusProvider, notificationStatusProvider) {

    override val _batteryLevel: Int
        // -1 -> batteryLevel null (base getter range-checks); desktops
        // without a battery must not report a fabricated 100%.
        get() = batterysys()?.first ?: -1

    override val isCharging: Boolean
        get() = batterysys()?.second == true

    override val isLowPowerMode: Boolean = false

    override val appVersionCode: Long = 1
    override val appVersion: String = "1.0.0"
    override val defaultDeviceName: String = System.getProperty("os.name") ?: "Linux"
    override val deviceOSVersion: String = System.getProperty("os.version") ?: "unknown"
    override val packageName: String = "app.paralino.desktop"
    override val appFlavor: AppFlavor get() = appConfig.appFlavor

    override fun createSystemLogr(): SystemLogr = DebugLogrDesktop(enabled = appConfig.logToConsole)

    override fun copyToClipboard(data: String) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(data), null)
    }

    override fun deviceCornerRadius(): Float = 12f

    override suspend fun logout() {
        // No WorkManager on desktop — background polling stops with the process.
    }

    private fun batterysys(): Pair<Int, Boolean>? {
        val base = File("/sys/class/power_supply")
        val candidates = base.listFiles()?.filter { it.name.startsWith("BAT") } ?: return null
        for (dir in candidates) {
            val capacity = File(dir, "capacity").readTextOrNull()?.trim()?.toIntOrNull() ?: continue
            val status = File(dir, "status").readTextOrNull()?.trim()
            return capacity to (status == "Charging" || status == "Full")
        }
        return null
    }

    private fun File.readTextOrNull(): String? = runCatching { readText() }.getOrNull()
}

@org.freedesktop.dbus.annotations.DBusInterfaceName("org.freedesktop.NetworkManager.Settings.Connection")
internal interface NmSettingsConnection : org.freedesktop.dbus.interfaces.DBusInterface {
    fun GetSettings(): Map<String, Map<String, org.freedesktop.dbus.types.Variant<*>>>
}

class ConnectionStatusProviderDesktop(appBuildConfig: AppBuildConfig) :
    IConnectionStatusProvider(appBuildConfig) {

    override suspend fun isInternetAvailable(url: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val uri = URI(url)
            val host = uri.host ?: return@runCatching false
            val port = if (uri.port > 0) uri.port else if (uri.scheme == "https") 443 else 80
            Socket().use { it.connect(InetSocketAddress(host, port), 2_000); true }
        }.getOrDefault(false)
    }

    // NetworkManager over the system bus (the desktop twin of
    // Android's ConnectivityManager/WiFiManager): active connection
    // type, connected AP (SSID/BSSID/strength) for Wi-Fi. Ethernet
    // reports null type/signal exactly like Android. Cached 15s —
    // status is sampled on every location upload.
    private data class Snapshot(
        val type: NetworkType?,
        val signalLevel: Int?,
        val wifi: ConnectedWifi?,
        val available: Boolean,
    )

    private val nmConnection by lazy {
        org.freedesktop.dbus.connections.impl.DBusConnectionBuilder.forSystemBus()
            .withShared(false).build()
    }

    @Volatile
    private var cached: Snapshot? = null

    @Volatile
    private var cachedAtMs: Long = 0

    private fun snapshot(): Snapshot {
        val now = System.currentTimeMillis()
        cached?.takeIf { now - cachedAtMs < 15_000 }?.let { return it }
        val fresh = fetchSnapshot()
        cached = fresh
        cachedAtMs = now
        return fresh
    }

    private data class WifiChoice(
        val ssid: String?,
        val bssid: String?,
        val strength: Int?,
        val acPath: String,
    )

    private fun fetchSnapshot(): Snapshot = runCatching {
        val manager = nmProps("/org/freedesktop/NetworkManager", "org.freedesktop.NetworkManager")
        val connectivity = manager["Connectivity"].asInt()
        var wifiChoice: WifiChoice? = null
        var sawAny = false
        var sawEthernet = false
        for (acPath in manager["ActiveConnections"].asPathList()) {
            val ac = nmProps(acPath, "org.freedesktop.NetworkManager.Connection.Active")
            val type = ac["Type"].asString() ?: continue
            sawAny = true
            when (type) {
                "802-11-wireless" -> {
                    val apPath = ac["SpecificObject"].asPath() ?: continue
                    val ap = nmProps(apPath, "org.freedesktop.NetworkManager.AccessPoint")
                    // 'ay' may surface as ByteArray or List<Byte> depending
                    // on the dbus-java version — accept both.
                    val ssidBytes: ByteArray? = when (val v = ap["Ssid"]?.value) {
                        is ByteArray -> v
                        is List<*> -> ByteArray(v.size) { i -> (v[i] as? Number)?.toByte() ?: 0 }
                        else -> null
                    }
                    val ssid = ssidBytes
                        ?.let { runCatching { String(it, Charsets.UTF_8) }.getOrNull() }
                        ?.takeIf { it.isNotBlank() }
                    wifiChoice = WifiChoice(
                        ssid = ssid,
                        bssid = ap["Bssid"].asString() ?: ap["HwAddress"].asString(),
                        strength = ap["Strength"].asInt(),
                        acPath = acPath,
                    )
                    break
                }

                "802-3-ethernet" -> sawEthernet = true
            }
        }
        val available = connectivity == null || connectivity >= 2 || sawAny
        if (wifiChoice != null) {
            val metered = runCatching {
                val connPath = nmProps(wifiChoice.acPath, "org.freedesktop.NetworkManager.Connection.Active")["Connection"].asPath()
                val settings = nmConnection.getRemoteObject(
                    NM_NAME, connPath, NmSettingsConnection::class.java,
                )
                val connMap = settings.GetSettings()["connection"]
                ((connMap?.get("metered")?.value as? Number)?.toInt() == 1)
            }.getOrDefault(false)
            Snapshot(
                type = NetworkType.WIFI,
                signalLevel = wifiChoice.strength?.let { (it * 4 / 100).coerceIn(0, 4) },
                wifi = ConnectedWifi(
                    bssid = wifiChoice.bssid ?: "",
                    ssid = wifiChoice.ssid,
                    isMetered = metered,
                ),
                available = available,
            )
        } else {
            // Ethernet (or other): type/signal null exactly like Android
            Snapshot(type = null, signalLevel = null, wifi = null, available = available || sawEthernet)
        }
    }.getOrElse {
        // NM absent (e.g. networkd-only): keep prior stub behavior
        Snapshot(type = null, signalLevel = null, wifi = null, available = true)
    }

    private fun nmProps(path: String, iface: String): Map<String, org.freedesktop.dbus.types.Variant<*>> =
        nmConnection.getRemoteObject(
            NM_NAME, path, org.freedesktop.dbus.interfaces.Properties::class.java,
        ).GetAll(iface)

    private fun org.freedesktop.dbus.types.Variant<*>?.asInt(): Int? =
        (this?.value as? Number)?.toInt()

    private fun org.freedesktop.dbus.types.Variant<*>?.asString(): String? =
        this?.value as? String

    private fun org.freedesktop.dbus.types.Variant<*>?.asPath(): String? =
        (this?.value as? org.freedesktop.dbus.DBusPath)?.path

    private fun org.freedesktop.dbus.types.Variant<*>?.asPathList(): List<String> =
        (this?.value as? List<*>)?.mapNotNull { (it as? org.freedesktop.dbus.DBusPath)?.path }
            ?: emptyList()

    private companion object {
        const val NM_NAME = "org.freedesktop.NetworkManager"
    }

    override suspend fun isNetworkAvailable(): Boolean = snapshot().available
    override suspend fun getNetworkType(): NetworkType? = snapshot().type
    override suspend fun getSignalStrength(): Int? = snapshot().signalLevel
    override suspend fun getConnectedWifi(): ConnectedWifi? = snapshot().wifi
}

class LocationStatusProviderDesktop : ILocationStatusProvider() {
    override fun createCurrentStatus(): LocationConditionStatus = LocationConditionStatus(
        isGpsOn = true,
        isFinePermissionAllowed = true,
        isCoarsePermissionAllowed = true,
        isBackgroundPermissionAllowed = true,
        isUnrestrictedBackgroundPermissionAllowed = true,
    )
}

class NotificationStatusProviderDesktop : INotificationStatusProvider() {
    override fun createCurrentStatus(): NotificationConditionStatus =
        NotificationConditionStatus(isNotificationPermissionAllowed = true)
}

class OneTimeLocationProviderDesktop(
    locationStatusProvider: ILocationStatusProvider,
    locationCacheRepo: LocationCacheRepository,
) : IOneTimeLocationProvider(locationStatusProvider, locationCacheRepo) {

    private val geoClue = GeoClue2LocationSource()

    @Volatile
    private var unavailableUntilMs: Long = 0

    override suspend fun fetchLastLocation(requestType: RequestType.Fetch): LocationUpdateDataFromDevice? {
        // Test hook (PARALINO_DRIVE=loc on hosts where GeoClue2 direct
        // works): force the portal path to verify it independently.
        if (System.getenv("PARALINO_LOC_PORTAL_ONLY") != "1") {
            geoClueFix()?.let { return it }
        }
        portalFix()?.let { return it }
        return envStubFix()
    }

    private val portal = PortalLocationSource()

    @Volatile
    private var portalUnavailableUntilMs: Long = 0

    // XDG Location portal over the session bus (the only path inside
    // the Flatpak sandbox, where the system bus is unreachable).
    private suspend fun portalFix(): LocationUpdateDataFromDevice? {
        if (System.currentTimeMillis() < portalUnavailableUntilMs) return null
        return try {
            val fix = portal.awaitFix(timeoutMs = 8_000)
            if (fix == null) {
                logg.w(tag = "location_service", message = "Portal location timed out, falling back to env stub")
                portalUnavailableUntilMs = System.currentTimeMillis() + 90_000
            }
            fix
        } catch (e: Throwable) {
            logg.w(tag = "location_service", message = "Portal location unavailable (${e.message}), falling back to env stub")
            portalUnavailableUntilMs = System.currentTimeMillis() + 90_000
            null
        }
    }

    // Real fixes from GeoClue2 over the session bus (host daemon; in
    // the Flatpak sandbox via --talk-name=org.freedesktop.GeoClue2).
    // ponytail: 8s wait then 5-minute backoff so a missing/denied
    // service never stalls every 30s feed cycle; env stub below.
    private suspend fun geoClueFix(): LocationUpdateDataFromDevice? {
        if (System.currentTimeMillis() < unavailableUntilMs) return null
        return try {
            val fix = geoClue.awaitFix(timeoutMs = 8_000)
            if (fix == null) {
                logg.w(tag = "location_service", message = "GeoClue2 timed out, falling back to env stub")
                unavailableUntilMs = System.currentTimeMillis() + 5 * 60_000
            }
            fix
        } catch (e: Throwable) {
            logg.w(tag = "location_service", message = "GeoClue2 unavailable (${e.message}), falling back to env stub")
            unavailableUntilMs = System.currentTimeMillis() + 5 * 60_000
            null
        }
    }

    // Test hook only: env coordinates + GPS-like jitter, and only when
    // PARALINO_LAT/LNG are explicitly set. Without them there is no fix —
    // fabricating coordinates (previously Reykjavik) uploaded fake GPS
    // data as a real location.
    private fun envStubFix(): LocationUpdateDataFromDevice? {
        val baseLat = System.getenv("PARALINO_LAT")?.toDoubleOrNull() ?: return null
        val baseLng = System.getenv("PARALINO_LNG")?.toDoubleOrNull() ?: return null
        val jitterMeters = 40.0
        val random = kotlin.random.Random(System.nanoTime())
        val lat = baseLat + (random.nextDouble() - 0.5) * 2 * jitterMeters / 111_320.0
        val lng = baseLng + (random.nextDouble() - 0.5) * 2 * jitterMeters /
            (111_320.0 * cos(Math.toRadians(baseLat)).coerceAtLeast(0.01))
        return LocationUpdateDataFromDevice(
            lat = lat,
            lng = lng,
            rawHorizontalAccuracy = 15f + random.nextFloat() * 25f,
            // Shared parser is LocalDateTime.ISO (no trailing Z) — Instant
            // format here made every fix look timeless and get discarded.
            timeUTC = nowUTC().toLocalDateTime(TimeZone.UTC).toString(),
            speed = null,
            altitude = null,
            provider = LocationProviderType.GPS,
            isLikelyInaccurate = false,
        )
    }
}

@org.freedesktop.dbus.annotations.DBusInterfaceName("org.freedesktop.GeoClue2.Manager")
internal interface GeoClue2Manager : org.freedesktop.dbus.interfaces.DBusInterface {
    fun GetClient(): org.freedesktop.dbus.DBusPath
}

@org.freedesktop.dbus.annotations.DBusInterfaceName("org.freedesktop.GeoClue2.Client")
internal interface GeoClue2Client : org.freedesktop.dbus.interfaces.DBusInterface {
    fun Start()
    fun Stop()

    class LocationUpdated(
        path: String,
        val oldPath: org.freedesktop.dbus.DBusPath,
        val newPath: org.freedesktop.dbus.DBusPath,
    ) : org.freedesktop.dbus.messages.DBusSignal(path, oldPath, newPath)
}

/**
 * Minimal GeoClue2 client: one long-lived client object, latest fix
 * cached from LocationUpdated signals. Zero thresholds so stationary
 * (e.g. GeoIP) fixes are not suppressed.
 */
internal class GeoClue2LocationSource {
    private val connection by lazy {
        // GeoClue2 is a system-bus service (not session bus).
        org.freedesktop.dbus.connections.impl.DBusConnectionBuilder.forSystemBus().withShared(false).build()
    }
    private val lock = Any()
    private var started = false

    @Volatile
    private var latestFix: LocationUpdateDataFromDevice? = null

    @Volatile
    private var latestFixAtMs: Long = 0

    private val waiters = mutableListOf<kotlinx.coroutines.CompletableDeferred<LocationUpdateDataFromDevice>>()

    private fun ensureStarted() {
        synchronized(lock) {
            if (started) return
            val manager = connection.getRemoteObject(
                "org.freedesktop.GeoClue2",
                "/org/freedesktop/GeoClue2/Manager",
                GeoClue2Manager::class.java,
            )
            val clientPath = manager.GetClient()
            val properties = connection.getRemoteObject(
                "org.freedesktop.GeoClue2",
                clientPath.path,
                org.freedesktop.dbus.interfaces.Properties::class.java,
            )
            properties.Set("org.freedesktop.GeoClue2.Client", "DesktopId", org.freedesktop.dbus.types.Variant("app.paralino.desktop"))
            // AccuracyLevel STREET=5; zero thresholds (see class doc).
            properties.Set("org.freedesktop.GeoClue2.Client", "RequestedAccuracyLevel", org.freedesktop.dbus.types.Variant(org.freedesktop.dbus.types.UInt32(5)))
            properties.Set("org.freedesktop.GeoClue2.Client", "DistanceThreshold", org.freedesktop.dbus.types.Variant(org.freedesktop.dbus.types.UInt32(0)))
            properties.Set("org.freedesktop.GeoClue2.Client", "TimeThreshold", org.freedesktop.dbus.types.Variant(org.freedesktop.dbus.types.UInt32(0)))
            connection.addSigHandler(GeoClue2Client.LocationUpdated::class.java) { signal ->
                readFix(signal.newPath.path)?.let { fix ->
                    latestFix = fix
                    latestFixAtMs = System.currentTimeMillis()
                    synchronized(lock) {
                        waiters.forEach { if (!it.isCompleted) it.complete(fix) }
                        waiters.clear()
                    }
                }
            }
            val client = connection.getRemoteObject("org.freedesktop.GeoClue2", clientPath.path, GeoClue2Client::class.java)
            client.Start()
            started = true
        }
    }

    suspend fun awaitFix(timeoutMs: Long): LocationUpdateDataFromDevice? {
        ensureStarted()
        val cached = latestFix
        // GeoIP-class sources re-emit rarely; a minutes-old fix beats
        // dropping to the env stub between emissions.
        if (cached != null && System.currentTimeMillis() - latestFixAtMs < 300_000) return cached
        val waiter = kotlinx.coroutines.CompletableDeferred<LocationUpdateDataFromDevice>()
        synchronized(lock) { waiters.add(waiter) }
        val fresh = try {
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { waiter.await() }
        } finally {
            synchronized(lock) { waiters.remove(waiter) }
        }
        return fresh ?: latestFix
    }

    private fun readFix(locationPath: String): LocationUpdateDataFromDevice? = try {
        val properties = connection.getRemoteObject(
            "org.freedesktop.GeoClue2",
            locationPath,
            org.freedesktop.dbus.interfaces.Properties::class.java,
        )
        val all = properties.GetAll("org.freedesktop.GeoClue2.Location")
        val lat = (all["Latitude"]?.value as? Number)?.toDouble() ?: return null
        val lng = (all["Longitude"]?.value as? Number)?.toDouble() ?: return null
        val accuracy = (all["Accuracy"]?.value as? Number)?.toFloat() ?: 50f
        LocationUpdateDataFromDevice(
            lat = lat,
            lng = lng,
            rawHorizontalAccuracy = accuracy,
            timeUTC = nowUTC().toLocalDateTime(TimeZone.UTC).toString(),
            speed = (all["Speed"]?.value as? Number)?.toFloat()?.takeIf { it >= 0 },
            altitude = (all["Altitude"]?.value as? Number)?.toFloat()?.takeIf { it.isFinite() },
            provider = LocationProviderType.FUSED,
            isLikelyInaccurate = false,
        )
    } catch (e: Exception) {
        logg.w(tag = "location_service", message = "GeoClue2 readFix failed: ${e.message}")
        null
    }
}

// --- Platform services -----------------------------------------------------------


@org.freedesktop.dbus.annotations.DBusInterfaceName("org.freedesktop.portal.Location")
internal interface PortalLocation : org.freedesktop.dbus.interfaces.DBusInterface {
    fun CreateSession(options: Map<String, org.freedesktop.dbus.types.Variant<*>>): org.freedesktop.dbus.DBusPath
    fun Start(
        sessionHandle: org.freedesktop.dbus.DBusPath,
        parentWindow: String,
        options: Map<String, org.freedesktop.dbus.types.Variant<*>>,
    ): org.freedesktop.dbus.DBusPath

    class LocationUpdated(
        path: String,
        val sessionHandle: org.freedesktop.dbus.DBusPath,
        val location: Map<String, org.freedesktop.dbus.types.Variant<*>>,
    ) : org.freedesktop.dbus.messages.DBusSignal(path, sessionHandle, location)
}

@org.freedesktop.dbus.annotations.DBusInterfaceName("org.freedesktop.portal.Request")
internal interface PortalRequestI : org.freedesktop.dbus.interfaces.DBusInterface {
    fun Close()

    class Response(
        path: String,
        val response: org.freedesktop.dbus.types.UInt32,
        val results: Map<String, org.freedesktop.dbus.types.Variant<*>>,
    ) : org.freedesktop.dbus.messages.DBusSignal(path, response, results)
}

/**
 * XDG Location portal session client (session bus). One session is
 * kept open; fixes cache from LocationUpdated signals, same shape
 * as GeoClue2LocationSource.
 */
internal class PortalLocationSource {
    private val connection by lazy {
        org.freedesktop.dbus.connections.impl.DBusConnectionBuilder.forSessionBus().withShared(false).build()
    }
    private val lock = Any()
    private var sessionStarted = false
    private var locationHandlerRegistered = false

    @Volatile
    private var latestFix: LocationUpdateDataFromDevice? = null

    @Volatile
    private var latestFixAtMs: Long = 0

    private val waiters = mutableListOf<kotlinx.coroutines.CompletableDeferred<LocationUpdateDataFromDevice>>()

    private fun portal() = connection.getRemoteObject(
        "org.freedesktop.portal.Desktop",
        "/org/freedesktop/portal/desktop",
        PortalLocation::class.java,
    )

    private fun ensureSession() {
        synchronized(lock) {
            if (sessionStarted) return
            kotlinx.coroutines.runBlocking {
                val token = "paralino_loc" + System.nanoTime().toString(36)
                val sessionToken = token + "s"
                // Register before Start: the initial LocationUpdated
                // can fire immediately after Start returns.
                if (!locationHandlerRegistered) {
                    locationHandlerRegistered = true
                    connection.addSigHandler(PortalLocation.LocationUpdated::class.java) { signal ->
                        parseFix(signal.location)?.let { fix ->
                            latestFix = fix
                            latestFixAtMs = System.currentTimeMillis()
                            synchronized(lock) {
                                waiters.forEach { if (!it.isCompleted) it.complete(fix) }
                                waiters.clear()
                            }
                        }
                    }
                }
                try {
                    val handle = portal().CreateSession(
                        mapOf(
                            "session_handle_token" to org.freedesktop.dbus.types.Variant(sessionToken),
                            "handle_token" to org.freedesktop.dbus.types.Variant(token),
                            "accuracy" to org.freedesktop.dbus.types.Variant(org.freedesktop.dbus.types.UInt32(5)),
                            "time-threshold" to org.freedesktop.dbus.types.Variant(org.freedesktop.dbus.types.UInt32(0)),
                            "distance-threshold" to org.freedesktop.dbus.types.Variant(org.freedesktop.dbus.types.UInt32(0)),
                        ),
                    )
                    // CreateSession returns the session object path directly.
                    val sessionPath = handle.path
                    val startToken = token + "t"
                    val startResponse = kotlinx.coroutines.CompletableDeferred<Map<String, org.freedesktop.dbus.types.Variant<*>>>()
                    val sub2 = connection.addSigHandler(PortalRequestI.Response::class.java) { signal ->
                        if (!signal.path.endsWith("/$startToken")) return@addSigHandler
                        if (!startResponse.isCompleted) startResponse.complete(signal.results)
                    }
                    try {
                        portal().Start(org.freedesktop.dbus.DBusPath(sessionPath), "", mapOf("handle_token" to org.freedesktop.dbus.types.Variant(startToken)))
                        kotlinx.coroutines.withTimeout(10_000) { startResponse.await() }
                    } finally {
                        sub2.close()
                    }
                    sessionStarted = true
                } catch (e: Throwable) {
                    logg.w(tag = "location_service", message = "Portal session setup failed: ${e.message}")
                    throw e
                }
            }
        }
    }

    suspend fun awaitFix(timeoutMs: Long): LocationUpdateDataFromDevice? {
        // First portal activation can exceed dbus-java's 5s call
        // timeout while backends spawn (worse during GUI startup);
        // bounded retries usually land once the portal is warm.
        var lastError: Throwable? = null
        repeat(3) { attempt ->
            try {
                ensureSession()
                lastError = null
                return@repeat
            } catch (e: Throwable) {
                lastError = e
                if (attempt < 2) kotlinx.coroutines.delay(2_000)
            }
        }
        lastError?.let { throw it }
        val cached = latestFix
        if (cached != null && System.currentTimeMillis() - latestFixAtMs < 300_000) return cached
        val waiter = kotlinx.coroutines.CompletableDeferred<LocationUpdateDataFromDevice>()
        synchronized(lock) { waiters.add(waiter) }
        val fresh = try {
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { waiter.await() }
        } finally {
            synchronized(lock) { waiters.remove(waiter) }
        }
        return fresh ?: latestFix
    }

    private fun parseFix(location: Map<String, org.freedesktop.dbus.types.Variant<*>>): LocationUpdateDataFromDevice? {
        val lat = (location["Latitude"]?.value as? Number)?.toDouble() ?: return null
        val lng = (location["Longitude"]?.value as? Number)?.toDouble() ?: return null
        val accuracy = (location["Accuracy"]?.value as? Number)?.toFloat() ?: 50f
        return LocationUpdateDataFromDevice(
            lat = lat,
            lng = lng,
            rawHorizontalAccuracy = accuracy,
            timeUTC = nowUTC().toLocalDateTime(TimeZone.UTC).toString(),
            speed = (location["Speed"]?.value as? Number)?.toFloat()?.takeIf { it >= 0 },
            altitude = (location["Altitude"]?.value as? Number)?.toFloat()?.takeIf { it.isFinite() },
            provider = LocationProviderType.FUSED,
            isLikelyInaccurate = false,
        )
    }
}

class PlatformUrlHandlerDesktop : IPlatformUrlHandler {
    override fun openUrl(url: String) {
        // Parity with ComposeUriHandler: failures propagate instead of
        // being silently swallowed.
        Desktop.getDesktop().browse(URI(url))
    }
}

class PushProviderManagerDesktop(
    // Lazy: the handler is a common-module single that itself depends on
    // platform presenters; resolve on first sync, after the graph is up.
    private val pushHandler: Lazy<PushNotificationHandler>,
) : IPushProviderManager {

    private val scope = kotlinx.coroutines.CoroutineScope(Dispatchers.IO + SupervisorJob())

    // Desktop has no OS push channel (no FCM/APNS/UnifiedPush endpoint to
    // register), so the token sync Android does is a no-op here.
    override fun syncPushToken() = Unit

    // Android runs this in a WorkManager worker; desktop just launches it.
    // Polling caller: Main's periodic loop + RefreshEverythingUseCase.
    override fun syncPushNotifications() {
        scope.launch {
            runCatching { pushHandler.value.checkForPushNotifications() }
                .onFailure { logg.w("push_notifications", "Desktop push sync failed: ${it.message}") }
        }
    }

    override suspend fun logout() = Unit
}

// --- Freedesktop notifications (org.freedesktop.Notifications over the
// session bus, notify-send fallback) — the desktop twin of Android's
// NotificationCompat presenters. -------------------------------------------

@org.freedesktop.dbus.annotations.DBusInterfaceName("org.freedesktop.Notifications")
internal interface FreedesktopNotifications : org.freedesktop.dbus.interfaces.DBusInterface {
    fun Notify(
        appName: String,
        replacesId: org.freedesktop.dbus.types.UInt32,
        appIcon: String,
        summary: String,
        body: String,
        actions: Array<String>,
        hints: Map<String, org.freedesktop.dbus.types.Variant<*>>,
        expireTimeout: Int,
    ): org.freedesktop.dbus.types.UInt32
}

object DesktopNotifier {

    /** Invoked (on the D-Bus thread) when a notification is clicked. */
    @Volatile
    var onAction: (() -> Unit)? = null

    @org.freedesktop.dbus.annotations.DBusInterfaceName("org.freedesktop.Notifications")
    internal class ActionInvoked(
        path: String,
        @org.freedesktop.dbus.annotations.Position(0) val id: org.freedesktop.dbus.types.UInt32,
        @org.freedesktop.dbus.annotations.Position(1) val actionKey: String,
    ) : org.freedesktop.dbus.messages.DBusSignal(path, id, actionKey)

    private val connection by lazy {
        org.freedesktop.dbus.connections.impl.DBusConnectionBuilder.forSessionBus().withShared(false).build().also { conn ->
            runCatching {
                conn.addSigHandler(ActionInvoked::class.java) { signal ->
                    if (signal.actionKey == "default") onAction?.invoke()
                }
            }
        }
    }

    /** urgency: 0 low, 1 normal, 2 critical. expireTimeoutMs: -1 server default, 0 never. */
    fun notify(title: String, message: String?, urgency: Int, expireTimeoutMs: Int) {
        val body = message.orEmpty()
        try {
            val iface = connection.getRemoteObject(
                "org.freedesktop.Notifications",
                "/org/freedesktop/Notifications",
                FreedesktopNotifications::class.java,
            )
            iface.Notify(
                "Paralino",
                org.freedesktop.dbus.types.UInt32(0),
                "app.paralino.desktop",
                title,
                body,
                arrayOf("default", "Open"),
                mapOf("urgency" to org.freedesktop.dbus.types.Variant(java.lang.Byte(urgency.toByte()))),
                expireTimeoutMs,
            )
            logg.i("notification", "shown: $title ${message ?: ""}")
            return
        } catch (e: Throwable) {
            logg.w("notification", "D-Bus Notify unavailable (${e.message}), falling back to notify-send")
        }
        runCatching {
            val urgencyArg = when (urgency) {
                0 -> "low"
                2 -> "critical"
                else -> "normal"
            }
            ProcessBuilder("notify-send", "-a", "Paralino", "-u", urgencyArg, title, body)
                .redirectErrorStream(true).start().waitFor()
        }.onFailure { logg.w("notification", "notify-send failed: ${it.message}") }
    }
}

class GeofenceManagerDesktop : IGeofenceManager {
    // ponytail: no OS geofences on desktop — place transitions are detected
    // by PlacesActivityProcessor from location updates instead.
    override fun registerGeofences(places: List<GroupPlaceGeofenceData>) = Unit
    override fun deleteAllGeofences() = Unit
    override fun distanceBetweenPoints(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
        val toRad = Math.PI / 180.0
        val dLat = (lat2 - lat1) * toRad
        val dLon = (lng2 - lng1) * toRad
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(lat1 * toRad) * cos(lat2 * toRad) * sin(dLon / 2) * sin(dLon / 2)
        return (6_371_000.0 * 2 * atan2(sqrt(a), sqrt(1 - a))).toFloat()
    }
}

class PlaceActivityNotificationPresenterDesktop(inAppLogger: InAppLogger) :
    IPlaceActivityNotificationPresenter(inAppLogger) {
    override fun showPushNotification(payload: Payload) {
        DesktopNotifier.notify(payload.title, payload.message, urgency = 1, expireTimeoutMs = -1)
    }
}

class GroupActivityNotificationPresenterDesktop(inAppLogger: InAppLogger) :
    IGroupActivityNotificationPresenter(inAppLogger) {
    override fun showPushNotification(payload: Payload) {
        DesktopNotifier.notify(payload.title, payload.message, urgency = 1, expireTimeoutMs = -1)
    }
}

class InfoMessagesNotificationPresenterDesktop(inAppLogger: InAppLogger) :
    IInfoMessagesNotificationPresenter(inAppLogger) {
    override fun showPushNotification(payload: Payload) {
        DesktopNotifier.notify(payload.title, payload.message, urgency = 1, expireTimeoutMs = -1)
    }
}

class SosNotificationPresenterDesktop(inAppLogger: InAppLogger) :
    ISosNotificationPresenter(inAppLogger) {
    override fun showPushNotification(payload: Payload) {
        // Android: alarm channel, never grouped — desktop twin is a
        // critical-urgency, never-expiring notification.
        DesktopNotifier.notify(payload.title, payload.message, urgency = 2, expireTimeoutMs = 0)
    }
}

class BillingProviderDesktop : IBillingProvider {
    override val isExternalProvider: Boolean = false
    override suspend fun configure(): IBillingProvider.SubscriptionProviderData =
        IBillingProvider.SubscriptionProviderData(
            plans = emptyList(),
            billingConfig = null,
            canCloseOnboardingPaywall = true,
            billingSelectorPosition = null,
        )

    override suspend fun startDirectPurchase(url: String) = Unit
}

class AppUpdateManagerDesktop : IAppUpdateManager() {
    override fun startUpdateProcess(data: ConfigData) = Unit
}

class AppRatingPresenterDesktop : IAppRatingPresenter {
    override fun startAppRatingFlow() = Unit
}

class CrashReportingLogrDesktop : ICrashReportingLogr() {
    override fun systemLog(priority: LogPriority, tag: String?, message: String, fullOutput: String, t: Throwable?) {
        // Parity with Android: respect the user's error-reporting opt-out
        // (stderr is local-only, but the preference is the user's call).
        val reportingEnabled = runCatching { app.paralino.core.db.AppPrefs.instance.errorReporting }.getOrDefault(true)
        if (priority == LogPriority.ERROR && reportingEnabled) {
            System.err.println(fullOutput)
            t?.printStackTrace()
        }
    }
}

class CoroutineScopeProviderDesktop : ICoroutineScopeProvider {
    override val defaultScope = kotlinx.coroutines.CoroutineScope(Dispatchers.Default + SupervisorJob())
    override val defaultIOScope = kotlinx.coroutines.CoroutineScope(Dispatchers.IO + SupervisorJob())
    override val userSessionIOScope = kotlinx.coroutines.CoroutineScope(Dispatchers.IO + SupervisorJob())
    override val defaultDispatcher: CoroutineContext get() = Dispatchers.Default
    override val ioDispatcher: CoroutineContext get() = Dispatchers.IO
}

internal open class DebugLogrDesktop(
    val enabled: Boolean,
    private val tagPrefix: String = ""
) : SystemLogr() {
    override fun systemLog(priority: LogPriority, tag: String?, message: String, fullOutput: String, t: Throwable?) {
        if (!enabled) return
        System.err.println("$priority ${tag ?: tagPrefix}: $fullOutput")
        if (t != null && priority >= LogPriority.WARN) t.printStackTrace()
    }
}

// --- Value formatting (java.text/time port of the Android formatter) ------------

class ValueFormatterDesktop(
    private val appPrefs: AppPrefs
) : IValueFormatter() {

    override val measurementSystem: MeasurementSystemType
        get() = appPrefs.measurementSystem ?: deviceDefaultMeasurementSystem

    override val deviceDefaultMeasurementSystem: MeasurementSystemType
        get() = if (Locale.getDefault().country.uppercase() in setOf("US", "GB", "LR", "MM")) {
            MeasurementSystemType.IMPERIAL
        } else {
            MeasurementSystemType.METRIC
        }

    override fun formatNumber(number: Double, minFractions: Int, maxFractions: Int): String {
        return DecimalFormat.getInstance().apply {
            minimumFractionDigits = minFractions
            maximumFractionDigits = maxFractions
        }.format(number)
    }

    private fun LocalDateTime.fromUTCtoLocal(): java.time.LocalDateTime =
        toJavaLocalDateTime().atZone(ZoneOffset.UTC).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()

    override fun formatTimeOnly(timeUTC: LocalDateTime?, showSeconds: Boolean): String? {
        val local = timeUTC?.fromUTCtoLocal() ?: return null
        return local.format(DateTimeFormatter.ofLocalizedTime(if (showSeconds) FormatStyle.MEDIUM else FormatStyle.SHORT))
    }

    // Desktop JVMs have no ICU skeleton expansion (that's Android-only
    // java.text.DateFormat.getBestDateTimePattern). The skeletons used in
    // common code are field runs like "MMMMdyyyy"; expand them to a
    // space-separated pattern, which matches ICU's en_US output closely
    // enough (no locale comma). Patterns already carrying separators are
    // used as-is.
    private fun skeletonToPattern(pattern: String): String {
        if (pattern.any { it in " ,/:.-" }) return pattern
        val runs = mutableListOf<String>()
        var current = StringBuilder()
        for (c in pattern) {
            if (current.isNotEmpty() && c != current.last()) {
                runs.add(current.toString())
                current = StringBuilder()
            }
            current.append(c)
        }
        if (current.isNotEmpty()) runs.add(current.toString())
        return runs.joinToString(" ")
    }

    override fun formatBestPattern(timeUTC: LocalDateTime, pattern: String): String {
        return timeUTC.fromUTCtoLocal().format(DateTimeFormatter.ofPattern(skeletonToPattern(pattern)))
    }

    override fun formatBestPatternLocal(timeLocal: LocalDateTime, pattern: String): String {
        return timeLocal.toJavaLocalDateTime().format(DateTimeFormatter.ofPattern(skeletonToPattern(pattern)))
    }

    override fun formatWithPattern(timeUTC: LocalDateTime, pattern: String): String {
        return timeUTC.fromUTCtoLocal().format(DateTimeFormatter.ofPattern(pattern))
    }

    override fun formatWithPattern(dateUTC: LocalDate, pattern: String): String {
        return dateUTC.toJavaLocalDate().format(DateTimeFormatter.ofPattern(pattern))
    }

    override fun currentTimeForApi(): String {
        return nowUTC()
            .toLocalDateTime(TimeZone.UTC)
            .toJavaLocalDateTime()
            .format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
    }
}
