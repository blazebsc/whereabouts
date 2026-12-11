package app.paralino.core.provider

import app.paralino.core.db.AppPrefs
import app.paralino.core.domain.location.LocationCacheRepository
import app.paralino.core.domain.notifications.IGroupActivityNotificationPresenter
import app.paralino.core.domain.notifications.IInfoMessagesNotificationPresenter
import app.paralino.core.domain.notifications.IPlaceActivityNotificationPresenter
import app.paralino.core.domain.notifications.IPushNotificationPresenter
import app.paralino.core.domain.notifications.ISosNotificationPresenter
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
import kotlinx.coroutines.flow.first
import org.maplibre.spatialk.units.extensions.inMeters
import kotlinx.coroutines.SupervisorJob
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
        get() = batterysys()?.first ?: 100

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

    override suspend fun isNetworkAvailable(): Boolean = true
    override suspend fun getNetworkType(): NetworkType? = null
    override suspend fun getSignalStrength(): Int? = null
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

    // Set from the desktop Window (presentation host) so portal
    // permission dialogs get a parent window.
    @Volatile
    var portalWindow: org.maplibre.compose.location.XdgPortalWindow? = null

    private var cachedPortalProvider: org.maplibre.compose.location.LocationProvider? = null
    private var cachedPortalWindow: org.maplibre.compose.location.XdgPortalWindow? = null
    private var portalWindowSeen = false

    private fun portalProvider(): org.maplibre.compose.location.LocationProvider {
        // Recreate once the real window arrives (first fetch can race
        // window creation with a null parent).
        if (cachedPortalProvider != null && (!portalWindowSeen || cachedPortalWindow == portalWindow)) {
            return cachedPortalProvider!!
        }
        cachedPortalProvider?.close()
        return org.maplibre.compose.location.desktop.linux.LinuxPortalLocationProvider(portalWindow)
            .also {
                it.requestPermission()
                cachedPortalProvider = it
                cachedPortalWindow = portalWindow
                portalWindowSeen = portalWindow != null
            }
    }

    @Volatile
    private var portalUnavailableUntilMs: Long = 0

    override suspend fun fetchLastLocation(requestType: RequestType.Fetch): LocationUpdateDataFromDevice? {
        portalFix()?.let { return it }
        return envStubFix()
    }

    // Real fixes via the XDG Location portal (GeoClue2 behind it; works
    // on host and in the Flatpak sandbox). ponytail: 8s wait then back
    // off for 5 minutes — permission prompts/timeouts must not stall
    // every 30s feed cycle — falling back to the env stub below.
    private suspend fun portalFix(): LocationUpdateDataFromDevice? {
        if (System.currentTimeMillis() < portalUnavailableUntilMs) return null
        return try {
            val fix = kotlinx.coroutines.withTimeoutOrNull(8_000) {
                val provider = portalProvider()
                // Wait briefly for a granted permission (dialog may be
                // showing); NotGranted/timeout falls through to the
                // updates flow, which completes empty -> backoff.
                kotlinx.coroutines.withTimeoutOrNull(3_000) {
                    provider.permission.first {
                        it is org.maplibre.compose.location.LocationPermission.Granted
                    }
                }
                val event = provider
                    .updates(org.maplibre.compose.location.LocationRequest.Standard)
                    .let { flow ->
                        flow.first {
                            it is org.maplibre.compose.location.LocationEvent.Update
                        }
                    } as org.maplibre.compose.location.LocationEvent.Update
                val measurement = event.measurement
                LocationUpdateDataFromDevice(
                    lat = measurement.position.latitude,
                    lng = measurement.position.longitude,
                    rawHorizontalAccuracy = measurement.horizontalAccuracy
                        ?.inMeters?.toFloat() ?: 50f,
                    timeUTC = measurement.measuredAt.toLocalDateTime(TimeZone.UTC).toString(),
                    speed = null,
                    altitude = null,
                    provider = LocationProviderType.FUSED,
                    isLikelyInaccurate = false,
                )
            }
            if (fix == null) {
                logg.w(tag = "location_service", message = "Portal location timed out, falling back to env stub")
                portalUnavailableUntilMs = System.currentTimeMillis() + 5 * 60_000
            }
            fix
        } catch (e: Exception) {
            logg.w(tag = "location_service", message = "Portal location unavailable (${e.message}), falling back to env stub")
            portalUnavailableUntilMs = System.currentTimeMillis() + 5 * 60_000
            null
        }
    }

    // ponytail: env coordinates + GPS-like jitter (real fixes never
    // repeat bit-identically, and the upload filter would otherwise
    // treat a perfectly static fix as no-change forever). Used only
    // when the portal is unavailable/denied.
    private fun envStubFix(): LocationUpdateDataFromDevice? {
        val baseLat = System.getenv("PARALINO_LAT")?.toDoubleOrNull() ?: 64.18097463676938
        val baseLng = System.getenv("PARALINO_LNG")?.toDoubleOrNull() ?: -21.87029427813266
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

// --- Platform services -----------------------------------------------------------

class PlatformUrlHandlerDesktop : IPlatformUrlHandler {
    override fun openUrl(url: String) {
        if (Desktop.isDesktopSupported()) {
            Desktop.getDesktop().browse(URI(url))
        }
    }
}

class PushProviderManagerDesktop : IPushProviderManager {
    override fun syncPushToken() = Unit
    override fun syncPushNotifications() = Unit
    override suspend fun logout() = Unit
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
        logg.i("notification", "place activity: ${payload.title} ${payload.message ?: ""}")
    }
}

class GroupActivityNotificationPresenterDesktop(inAppLogger: InAppLogger) :
    IGroupActivityNotificationPresenter(inAppLogger) {
    override fun showPushNotification(payload: Payload) {
        logg.i("notification", "group activity: ${payload.title} ${payload.message ?: ""}")
    }
}

class InfoMessagesNotificationPresenterDesktop(inAppLogger: InAppLogger) :
    IInfoMessagesNotificationPresenter(inAppLogger) {
    override fun showPushNotification(payload: Payload) {
        logg.i("notification", "info: ${payload.title} ${payload.message ?: ""}")
    }
}

class SosNotificationPresenterDesktop(inAppLogger: InAppLogger) :
    ISosNotificationPresenter(inAppLogger) {
    override fun showPushNotification(payload: Payload) {
        logg.w("notification", "SOS: ${payload.title} ${payload.message ?: ""}")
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
        if (priority == LogPriority.ERROR) {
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

    // ponytail: skeleton patterns are used as-is on desktop (Android converts
    // skeletons via ICU) — desktop dates may render skeletons literally.
    override fun formatBestPattern(timeUTC: LocalDateTime, pattern: String): String {
        return timeUTC.fromUTCtoLocal().format(DateTimeFormatter.ofPattern(pattern))
    }

    override fun formatBestPatternLocal(timeLocal: LocalDateTime, pattern: String): String {
        return timeLocal.toJavaLocalDateTime().format(DateTimeFormatter.ofPattern(pattern))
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
