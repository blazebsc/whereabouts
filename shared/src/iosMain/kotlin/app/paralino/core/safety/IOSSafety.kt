package app.paralino.core.safety

import app.paralino.core.domain.safety.SosAckPayload
import app.paralino.core.domain.safety.SosRequestPayload
import app.paralino.core.logg
import app.paralino.core.provider.KoinIOS
import app.paralino.core.repo.api.ServerFunction
import app.paralino.core.repo.api.runAndWait
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Swift-friendly bridge for SOS trigger/ack network calls. */
object IOSSafety {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun sendSos(reason: String?, severity: String?) {
        scope.launch {
            try {
                KoinIOS.Instances.functionsApi.runAndWait(
                    function = ServerFunction.SOS,
                    data = SosRequestPayload(reason = reason, severity = severity),
                )
                logg.i("sos", "SOS sent (reason=$reason severity=$severity)")
            } catch (e: Exception) {
                logg.w("sos", "SOS failed: ${e.message}")
            }
        }
    }

    fun sendSosAck(alertId: String, memberUserId: String?, groupId: String?) {
        scope.launch {
            try {
                KoinIOS.Instances.functionsApi.runAndWait(
                    function = ServerFunction.SOS_ACK,
                    data = SosAckPayload(alertId = alertId, memberUserId = memberUserId, groupId = groupId),
                )
                logg.i("sos", "SOS acknowledged: $alertId")
            } catch (e: Exception) {
                logg.w("sos", "SOS ack failed: ${e.message}")
            }
        }
    }
}
