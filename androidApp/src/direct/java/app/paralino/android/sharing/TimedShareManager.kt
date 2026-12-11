package app.paralino.android.sharing

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.paralino.android.R
import app.paralino.android.tracking.LocationInitHandler
import app.paralino.core.crypto.CryptoCore
import app.paralino.core.db.AppPrefs
import app.paralino.core.logg
import app.paralino.core.models.Payload
import app.paralino.core.repo.api.IFunctionsApi
import app.paralino.core.repo.api.ServerFunction
import app.paralino.core.repo.api.runAndWait
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Timed shares: publish an encrypted live-location trail under an expiring
 * capability link. The decryption key rides in the link's URL fragment and is
 * never sent to the server; the server stores only ciphertext + expiry and
 * deletes the share when it lapses.
 *
 * The recipient opens the link in any browser — no app, no account.
 */
class TimedShareManager(
    private val context: Context,
    private val locationInitHandler: LocationInitHandler,
    private val functionsApi: IFunctionsApi,
    private val cryptoCore: CryptoCore,
    private val appPrefs: AppPrefs,
    private val scopeProvider: app.paralino.core.provider.ICoroutineScopeProvider,
) {

    @Serializable
    data class ShareLinkData(
        val e: String,   // Appwrite endpoint
        val p: String,   // project id
        val s: String,   // share id
        val k: String    // share key (base64url)
    )

    @Serializable
    private data class TimedShareLocationPayload(
        val lat: Double,
        val lng: Double,
        val t: Long,
        val acc: Float? = null
    )

    data class ActiveShare(
        val shareId: String,
        val link: String,
        val untilEpochMs: Long
    ) {
        fun untilFormatted(): String =
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(untilEpochMs))
    }

    private val _state = MutableStateFlow<ActiveShare?>(null)
    val state: StateFlow<ActiveShare?> = _state

    private var shareJob: Job? = null

    init {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Timed location sharing", NotificationManager.IMPORTANCE_LOW)
        )
    }

    companion object {
        const val WEB_SHARE_BASE = "https://whereabouts.blake7.eu.org/share"
        const val MAX_SHARE_MS = 24 * 3600 * 1000L
        const val CHANNEL_ID = "timed_share"
        const val NOTIFICATION_ID = 4244
        private val json = Json { ignoreUnknownKeys = true }

        fun decodeLinkData(fragment: String): ShareLinkData? {
            return runCatching {
                val raw = android.util.Base64.decode(
                    fragment.trim().removePrefix("#"),
                    android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                )
                json.decodeFromString<ShareLinkData>(String(raw))
            }.getOrNull()
        }
    }

    fun start(durationMinutes: Int) {
        if (_state.value != null) return
        scopeProvider.defaultIOScope.launch { startInternal(durationMinutes) }
    }

    private suspend fun startInternal(durationMinutes: Int) {
        val until = System.currentTimeMillis() + durationMinutes * 60_000L

        val shareKey = cryptoCore.getNewSymmetricKey()
        val placeholder = encryptLocation(0.0, 0.0, System.currentTimeMillis(), null, shareKey)

        val response = functionsApi.runAndWait(
            function = ServerFunction.TIMED_SHARE_CREATE,
            data = mapOf("payload" to placeholder, "expiresAt" to SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US
            ).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(Date(until)))
        )

        if (!response.isSuccess) {
            logg.w("timed_share", "Share creation failed: ${response.remoteException.message}")
            return
        }

        val shareId = response.responseDataMap?.get("shareId") as? String ?: return
        val linkData = ShareLinkData(
            e = appConfigEndpoint(),
            p = appConfigProject(),
            s = shareId,
            k = shareKey
        )
        val linkDataB64 = android.util.Base64.encodeToString(
            json.encodeToString(linkData).toByteArray(),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
        )
        val link = "$WEB_SHARE_BASE#$linkDataB64"

        _state.value = ActiveShare(shareId = shareId, link = link, untilEpochMs = until)
        showNotification(until)

        shareJob = scopeProvider.defaultIOScope.launch {
            // stream fresh locations into the encrypted share payload until
            // expiry or stop
            val collector = launch {
                locationInitHandler.currentLocation.collectLatest { payload ->
                    val loc = (payload as? Payload.Success)?.data ?: return@collectLatest
                    val state = _state.value ?: return@collectLatest
                    val cipher = encryptLocation(loc.lat, loc.lng, System.currentTimeMillis(), loc.rawHorizontalAccuracy.takeIf { it > 0 }, shareKey)
                    runCatching {
                        functionsApi.runAndWait(
                            function = ServerFunction.TIMED_SHARE_UPDATE,
                            data = mapOf("shareId" to state.shareId, "payload" to cipher)
                        )
                    }
                }
            }
            while (isActive && System.currentTimeMillis() < until) {
                delay(30_000)
                if (System.currentTimeMillis() >= until) stopInternal(notify = false)
            }
            collector.cancel()
            stopInternal(notify = false)
        }
        logg.i("timed_share", "Share active until ${ActiveShare(shareId, link, until).untilFormatted()}")
    }

    fun stop() {
        shareJob?.cancel()
        stopInternal(notify = true)
    }

    private fun stopInternal(notify: Boolean) {
        val state = _state.value ?: return
        scopeProvider.defaultIOScope.launch {
            runCatching {
                functionsApi.runAndWait(
                    function = ServerFunction.TIMED_SHARE_STOP,
                    data = mapOf("shareId" to state.shareId)
                )
            }
        }
        _state.value = null
        if (notify) dismissNotification()
        logg.i("timed_share", "Share stopped")
    }

    private suspend fun encryptLocation(lat: Double, lng: Double, time: Long, accuracy: Float?, shareKey: String): String {
        val payload = TimedShareLocationPayload(lat = lat, lng = lng, t = time, acc = accuracy)
        return cryptoCore.encryptDataWithKey(
            data = json.encodeToString(payload),
            key = shareKey
        )
    }

    private fun appConfigEndpoint(): String =
        (appPrefs.selfHostServerUrl.ifBlank { "https://syd.cloud.appwrite.io" }).removeSuffix("/v1")

    private fun appConfigProject(): String = appPrefs.selfHostProjectId

    private fun showNotification(until: Long) {
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        val untilStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(until))
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle("Sharing location temporarily")
            .setContentText("Visible via link until $untilStr")
            .setSmallIcon(R.drawable.ic_notification_icon)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    private fun dismissNotification() {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

}
