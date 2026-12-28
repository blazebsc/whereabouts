package app.paralino.android.remote

import android.app.Application
import android.content.Context
import app.paralino.core.db.AppPrefs
import app.paralino.core.domain.user.UserSessionMonitor
import app.paralino.core.provider.isConnectionError
import app.paralino.core.provider.isSocketTimeout
import app.paralino.core.repo.base.AppConfigRepository
import app.paralino.core.presentation.common.NetworkQualityMonitor
import app.paralino.core.utils.exceptions.BaseRemoteException
import app.paralino.core.utils.extensions.NetworkPrivacy
import app.paralino.core.utils.exceptions.RemoteConnectionException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.logging.HttpLoggingInterceptor
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * HTTP transport for the self-hosted server (the fork's standalone Go
 * backend, served on /v1): sessions are plain cookies persisted in
 * SharedPreferences, responses are parsed into the same Map shapes the
 * core raw parsers have always consumed.
 */
class RemoteModule(
    private val app: Application,
    val appConfig: AppConfigRepository,
    val sessionMonitor: UserSessionMonitor,
    val networkQualityMonitor: NetworkQualityMonitor
) {

    /** Base URL including the /v1 prefix (ApiServerConfig.endpoint). */
    val baseUrl: String = appConfig.endpoint.trimEnd('/')

    private val appPrefs: AppPrefs = AppPrefs.instance

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(PersistentCookieJar(app))
            .proxy(NetworkPrivacy.proxy(appPrefs))
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .apply {
                if (appConfig.logToConsole) {
                    addInterceptor(
                        HttpLoggingInterceptor().apply {
                            level = HttpLoggingInterceptor.Level.BASIC
                        }
                    )
                }
            }
            .build()
    }

    suspend inline fun <T> execute(
        forceLogoutOnError: Boolean = false,
        action: suspend RemoteModule.() -> T
    ): T {
        val key = UUID.randomUUID().toString()
        networkQualityMonitor.addEntry(key)
        try {
            val result = try {
                action(this)
            } catch (e: Exception) {
                if (e is UnknownHostException) {
                    delay(200)
                    action(this)
                } else {
                    throw e
                }
            }

            networkQualityMonitor.stopEntry(key = key, errorType = null)

            return result
        } catch (e: Exception) {
            if (e.isSocketTimeout()) {
                networkQualityMonitor.stopEntry(key = key, errorType = NetworkQualityMonitor.NetworkRequestErrorType.TIMEOUT)
            } else if (e.isConnectionError()) {
                networkQualityMonitor.stopEntry(key = key, errorType = NetworkQualityMonitor.NetworkRequestErrorType.UNKNOWN_HOST)
            } else {
                networkQualityMonitor.stopEntry(key = key, errorType = NetworkQualityMonitor.NetworkRequestErrorType.OTHER)
            }

            throw mapException(e, forceLogoutOnError).also {
                sessionMonitor.processNetworkError(it)
            }
        }
    }

    /**
     * One JSON request against the server. [path] is relative to the /v1
     * base (e.g. "/account", "/tablesdb/db/tables/x/rows/y"). Returns the
     * response JSON object converted to plain Kotlin values (objects →
     * LinkedHashMap, arrays → List, integral numbers → Long, others →
     * Double) — the shapes the core raw parsers expect.
     */
    suspend fun requestJson(
        method: String,
        path: String,
        body: Map<String, Any?>? = null,
        query: List<Pair<String, String>> = emptyList()
    ): Map<String, Any> = withContext(Dispatchers.IO) {
        val url = baseUrl.toHttpUrl().newBuilder().apply {
            path.trim('/').split('/').filter { it.isNotEmpty() }.forEach { addPathSegment(it) }
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()

        val builder = Request.Builder()
            .url(url)
            .header("accept", "application/json")

        val jsonBody = body?.let { buildJsonObject { it.forEach { (k, v) -> put(k, v.toJsonElement()) } }.toString() }
        when (method.uppercase()) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete(jsonBody?.toRequestBody(JSON_MEDIA_TYPE))
            "POST" -> builder.post((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            "PUT" -> builder.put((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            "PATCH" -> builder.patch((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            else -> builder.method(method.uppercase(), jsonBody?.toRequestBody(JSON_MEDIA_TYPE))
        }

        http.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, parseErrorType(text), text)
            }
            if (text.isBlank()) return@withContext emptyMap()
            val element = Json.parseToJsonElement(text)
            (element.toAnyValue() as? Map<String, Any>) ?: emptyMap()
        }
    }

    suspend fun requestBytes(
        method: String,
        path: String,
        query: List<Pair<String, String>> = emptyList()
    ): ByteArray = withContext(Dispatchers.IO) {
        val url = baseUrl.toHttpUrl().newBuilder().apply {
            path.trim('/').split('/').filter { it.isNotEmpty() }.forEach { addPathSegment(it) }
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val builder = Request.Builder().url(url).header("accept", "*/*")
        when (method.uppercase()) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            else -> builder.method(method.uppercase(), "".toRequestBody(JSON_MEDIA_TYPE))
        }
        http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                val text = response.body?.string().orEmpty()
                throw HttpStatusException(response.code, parseErrorType(text), text)
            }
            response.body?.bytes() ?: ByteArray(0)
        }
    }

    private fun parseErrorType(text: String): String? = try {
        val obj = Json.parseToJsonElement(text) as? JsonObject ?: return null
        (obj["type"] as? JsonPrimitive)?.contentOrNull
    } catch (e: Exception) {
        null
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun mapException(exception: Exception, forceLogoutOnError: Boolean): Exception {
            return (exception as? HttpStatusException)?.let {
                BaseRemoteException.fromCode(
                    code = it.code,
                    message = it.message ?: "HTTP ${it.code}",
                    cause = Throwable(it.response),
                    type = it.type ?: if (forceLogoutOnError) UserSessionMonitor.unauthorizedTypes.firstOrNull() else null,
                )
            } ?: let {
                if (exception is UnknownHostException) {
                    RemoteConnectionException(exception.message, code = null, exception)
                } else exception
            }
        }
    }
}

class HttpStatusException(
    val code: Int,
    val type: String?,
    val response: String
) : Exception("HTTP $code: $response")

/** Persists session cookies per host in SharedPreferences (survives restarts). */
class PersistentCookieJar(private val context: Context) : CookieJar {

    private val prefs = context.getSharedPreferences("remote_cookies", Context.MODE_PRIVATE)

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val stored = load(url.host).toMutableMap()
        cookies.forEach { cookie ->
            if (cookie.expiresAt == 0L || cookie.value.isEmpty()) {
                stored.remove(cookie.name)
            } else {
                stored[cookie.name] = cookie.value
            }
        }
        prefs.edit()
            .putString(url.host, stored.entries.joinToString("; ") { "${it.key}=${it.value}" })
            .apply()
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        load(url.host).mapNotNull { (name, value) -> Cookie.parse(url, "$name=$value") }

    private fun load(host: String): Map<String, String> {
        val raw = prefs.getString(host, null) ?: run {
            migrateLegacySdkCookies(host)
            prefs.getString(host, null) ?: return emptyMap()
        }
        return raw.split(';').map { it.trim() }.mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null else pair.substring(0, idx).trim() to pair.substring(idx + 1).trim()
        }.toMap()
    }

    /**
     * One-time migration from the vendored SDK's cookie jar ("myCookie"
     * prefs, JSON array per URL) so existing sessions survive the SDK
     * removal instead of forcing a re-login on upgrade.
     */
    private fun migrateLegacySdkCookies(host: String) {
        try {
            val legacy = context.getSharedPreferences("myCookie", Context.MODE_PRIVATE)
            val migrated = mutableMapOf<String, String>()
            legacy.all.forEach { (key, value) ->
                val legacyHost = runCatching { java.net.URL(key).host }.getOrNull() ?: key
                if (legacyHost != host) return@forEach
                val array = value as? String ?: return@forEach
                val parsed = Json.parseToJsonElement(array) as? JsonArray ?: return@forEach
                parsed.forEach { element ->
                    val obj = element as? JsonObject ?: return@forEach
                    val name = (obj["name"] as? JsonPrimitive)?.contentOrNull
                    val cookieValue = (obj["value"] as? JsonPrimitive)?.contentOrNull
                    if (!name.isNullOrBlank() && !cookieValue.isNullOrBlank()) {
                        migrated[name] = cookieValue
                    }
                }
            }
            if (migrated.isNotEmpty()) {
                prefs.edit()
                    .putString(host, migrated.entries.joinToString("; ") { "${it.key}=${it.value}" })
                    .apply()
            }
        } catch (e: Exception) {
            // migration is best-effort — worst case the user logs in again
        }
    }
}

/** Converts plain Kotlin values (maps/lists/scalars) to a JsonElement tree. */
internal fun Any?.toJsonElement(): JsonElement = when (this) {
    null -> JsonNull
    is JsonElement -> this
    is Map<*, *> -> buildJsonObject {
        this@toJsonElement.forEach { (k, v) -> put(k.toString(), v.toJsonElement()) }
    }
    is List<*> -> JsonArray(map { it.toJsonElement() })
    is String -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is Number -> JsonPrimitive(this)
    else -> JsonPrimitive(toString())
}

/** Converts a parsed JSON tree to plain Kotlin values (Long for integral numbers). */
internal fun JsonElement.toAnyValue(): Any? = when (this) {
    is JsonNull -> null
    is JsonPrimitive -> when {
        isString -> content
        booleanOrNull != null -> boolean
        else -> longOrNull ?: doubleOrNull ?: content
    }
    is JsonArray -> map { it.toAnyValue() }
    is JsonObject -> entries.associate { (k, v) -> k to v.toAnyValue() }
}
