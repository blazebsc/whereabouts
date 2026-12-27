package app.paralino.core.repo.api

import app.paralino.core.logg
import app.paralino.core.models.AppBuildConfig
import app.paralino.core.models.raw.FunctionExecutionRaw
import app.paralino.core.provider.IDeviceApiProvider
import app.paralino.core.utils.BaseRemoteModule
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.headers
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlin.time.Duration.Companion.seconds

abstract class BaseFunctionsApi(
    private val deviceApiProvider: IDeviceApiProvider
) {
    private val clientHeaderValue: String = deviceApiProvider.clientHeaderValue
    val clientHeader: Pair<String, String> = "x-paralino-client" to clientHeaderValue

    suspend fun executeFunction(function: ServerFunction, data: String?): FunctionExecutionRaw {
        return try {
            executeFunctionOnce(function, data)
        } catch (e: Exception) {
            // Parity with the SDK path's UnknownHost retry (Android/Desktop
            // wrappers historically did this locally; iOS had none). The
            // exception shapes differ per engine (UnknownHostException on
            // JVM, URLError -1003 wrapped by Ktor-Darwin on iOS), so match
            // on the cause chain's class names/messages.
            if (e.isHostResolutionFailure()) {
                delay(200)
                executeFunctionOnce(function, data)
            } else {
                throw e
            }
        }
    }

    private fun Throwable.isHostResolutionFailure(): Boolean {
        var t: Throwable? = this
        while (t != null) {
            val name = t::class.simpleName.orEmpty()
            val msg = t.message.orEmpty()
            if (name.contains("UnknownHost") || msg.contains("CannotFindHost") ||
                msg.contains("-1003") || msg.contains("failed to resolve", ignoreCase = true)
            ) {
                return true
            }
            t = t.cause
        }
        return false
    }

    private suspend fun executeFunctionOnce(function: ServerFunction, data: String?): FunctionExecutionRaw {
        val client = HttpClient() {
            // Same 20s budget as the platform HTTP clients.
            install(HttpTimeout) {
                requestTimeoutMillis = 20.seconds.inWholeMilliseconds
                connectTimeoutMillis = 20.seconds.inWholeMilliseconds
                socketTimeoutMillis = 20.seconds.inWholeMilliseconds
            }
            if (AppBuildConfig.instance.logToConsole) {
                install(Logging) {
                    logger = object : io.ktor.client.plugins.logging.Logger {
                        override fun log(message: String) {
                            logg.d("HTTP_KTOR", message)
                        }
                    }
                    level = LogLevel.INFO
                }
            }
        }
        // fork: non-SDK calls resolve the public server URL at call time
        // so a user-entered server config applies without restarts of the enum.
        // The Laravel backend mounts everything under /v1 (the SDK path
        // goes through endpoint which already includes it) — without the
        // prefix /login 404s on every platform.
        val baseUrl = if (function.useSdk) {
            function.functionId
        } else {
            AppBuildConfig.instance.apiServerConfig.publicServerUrl
                .trimEnd('/')
                .let { if (it.endsWith("/v1")) it else "$it/v1" }
        }
        try {
            val response = client.request(urlString = baseUrl + function.path) {
                method = HttpMethod.parse(function.method)
                headers {
                    if (data != null) {
                        contentType(ContentType.Text.Plain)
                    }
                    append(clientHeader.first, clientHeader.second)
                }
                if (data != null) {
                    setBody(data)
                }
            }
            return FunctionExecutionRaw(
                id = "",
                functionId = function.functionId + function.path,
                status = "completed",
                statusCode = response.status.value,
                response = response.bodyAsText(),
                errors = ""
            )
        } finally {
            client.close()
        }
    }
}

interface IFunctionsApi {
    suspend fun runAsync(function: ServerFunction, data: String? = null): String
    suspend fun runAndWait(function: ServerFunction, data: String? = null): FunctionExecutionRaw
}

suspend inline fun <reified T> IFunctionsApi.runAndWait(
    function: ServerFunction,
    data: T
): FunctionExecutionRaw {
    return runAndWait(
        function = function,
        data = BaseRemoteModule.formatter.encodeToString(data)
    )
}

suspend inline fun <reified T> IFunctionsApi.runAsync(
    function: ServerFunction,
    data: T
): String {
    return runAsync(
        function = function,
        data = BaseRemoteModule.formatter.encodeToString(data)
    )
}