package app.paralino.core.provider

import app.paralino.core.models.base.RealtimeResponse
import app.paralino.core.repo.api.IRealtimeApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.Json
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * Realtime subscription over WebSocket. The standalone server does not
 * implement a realtime endpoint (data flows through periodic sync), so a
 * failed connect simply yields no events — same net effect as the SDK's
 * retrying socket against an absent endpoint, minus the log spam.
 */
class RealtimeApiDesktop constructor(
    private val remoteModule: RemoteModuleDesktop
) : IRealtimeApi() {

    override fun subscribeToChannels(
        channels: List<String>
    ): Flow<RealtimeResponse<Map<String, Any>>> {
        return callbackFlow {
            val endpoint = remoteModule.baseUrl
            val wsUrl = endpoint
                .replaceFirst("https://", "wss://")
                .replaceFirst("http://", "ws://")
                .trimEnd('/') + "/realtime?project=" + remoteModule.appConfig.projectId +
                channels.joinToString("") { "&channels[]=${java.net.URLEncoder.encode(it, "UTF-8")}" }

            val request = Request.Builder()
                .url(wsUrl)
                .build()

            val socket = remoteModule.http.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val rows = channels.map { channel ->
                        mapOf(
                            "subscriptionId" to "",
                            "channels" to listOf(channel),
                            "queries" to emptyList<String>()
                        )
                    }
                    webSocket.send(
                        kotlinx.serialization.json.buildJsonObject {
                            put("type", kotlinx.serialization.json.JsonPrimitive("subscribe"))
                            put(
                                "data",
                                kotlinx.serialization.json.JsonArray(
                                    rows.map { row -> row.toJsonElement() }
                                )
                            )
                        }.toString()
                    )
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val parsed = try {
                        Json.parseToJsonElement(text).toAnyValue() as? Map<*, *>
                    } catch (e: Exception) {
                        null
                    } ?: return
                    val data = parsed["data"] as? Map<*, *> ?: return
                    val events = (data["events"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
                    val eventChannels = (data["channels"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
                    if (events.isEmpty() || eventChannels.isEmpty()) return
                    @Suppress("UNCHECKED_CAST")
                    val payload = (data["payload"] as? Map<String, Any>) ?: emptyMap()
                    this@callbackFlow.trySend(
                        RealtimeResponse(
                            events = events,
                            channels = eventChannels,
                            timestamp = data["timestamp"] as? String ?: "",
                            payload = payload
                        )
                    )
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    // no realtime endpoint on the standalone server — stay silent,
                    // periodic sync covers freshness (previous SDK behaviour)
                }
            })

            awaitClose {
                socket.cancel()
            }
        }
    }
}
