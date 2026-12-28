package app.paralino.core.domain.safety

import kotlinx.serialization.Serializable

/** Body for POST /sos (all fields optional for older servers). */
@Serializable
data class SosRequestPayload(
    val reason: String? = null,
    val severity: String? = null,
)

/** Body for POST /sos/ack — identifies the alert being acknowledged. */
@Serializable
data class SosAckPayload(
    val alertId: String? = null,
    val memberUserId: String? = null,
    val groupId: String? = null,
)
