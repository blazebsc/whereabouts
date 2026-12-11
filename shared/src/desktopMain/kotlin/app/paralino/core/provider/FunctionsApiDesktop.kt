package app.paralino.core.provider

import app.paralino.core.logg
import app.paralino.core.models.raw.FunctionExecutionRaw
import app.paralino.core.provider.IDeviceApiProvider
import app.paralino.core.repo.api.BaseFunctionsApi
import app.paralino.core.repo.api.IFunctionsApi
import app.paralino.core.repo.api.ServerFunction
import kotlinx.coroutines.delay
import java.net.UnknownHostException

class FunctionsApiDesktop constructor(
    private val remoteModule: RemoteModuleDesktop,
    deviceApiProvider: IDeviceApiProvider
) : BaseFunctionsApi(deviceApiProvider), IFunctionsApi {

    override suspend fun runAsync(function: ServerFunction, data: String?): String {
        logg.d("server_function", "Call: ${function.functionId}${function.path} - (sync: false, sdk: ${function.useSdk})")
        return remoteModule.execute {
            createExecution(function, data, async = true)["\$id"] as? String ?: ""
        }
    }

    override suspend fun runAndWait(function: ServerFunction, data: String?): FunctionExecutionRaw {

        logg.d("server_function", "Call: ${function.functionId}${function.path} - (sync: false, sdk: ${function.useSdk})")

        if (!function.useSdk) {
            try {
                return executeFunction(function, data)
            } catch (e: Exception) {
                if (e is UnknownHostException) {
                    delay(200)
                    return executeFunction(function, data)
                } else {
                    throw e
                }
            }
        }

        return remoteModule.execute {
            val execution = createExecution(function, data, async = false)

            logg.d("server_function", "Response: ${execution["responseStatusCode"]} ${function.functionId}${function.path} - (sync: false, sdk: ${function.useSdk})")

            FunctionExecutionRaw(
                id = execution["\$id"] as? String ?: "",
                functionId = execution["resourceId"] as? String ?: function.functionId,
                status = execution["status"] as? String ?: "completed",
                statusCode = (execution["responseStatusCode"] as? Number)?.toInt() ?: 0,
                response = execution["responseBody"] as? String ?: "",
                errors = execution["errors"] as? String ?: ""
            )
        }
    }

    /** POST /functions/{id}/executions — the server unwraps this into the inner route. */
    private suspend fun createExecution(
        function: ServerFunction,
        data: String?,
        async: Boolean
    ): Map<String, Any> {
        return remoteModule.requestJson(
            method = "POST",
            path = "/functions/${function.functionId}/executions",
            body = mapOf(
                "body" to data,
                "async" to async,
                "path" to function.path,
                "method" to function.method,
                "headers" to mapOf(clientHeader.first to clientHeader.second)
            )
        )
    }
}
