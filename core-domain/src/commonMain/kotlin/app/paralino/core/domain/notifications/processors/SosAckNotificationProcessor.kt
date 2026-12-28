package app.paralino.core.domain.notifications.processors

import app.paralino.core.db.AppPrefs
import app.paralino.core.domain.notifications.IPushNotificationPresenter
import app.paralino.core.models.base.asGroupOrSpaceId
import app.paralino.core.models.raw.PushNotificationRaw
import app.paralino.core.repo.base.AccessLogDataSource
import app.paralino.core.repo.group.UserGroupLocalDataSource
import app.paralino.core.utils.extensions.tryParseFromJson
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.minutes

/**
 * "sos_ack" push docs — a circle member tapped "I'm responding" on an SOS
 * alert. Shown to the sender and the rest of the group.
 */
class SosAckNotificationProcessor(
    private val groupRepo: UserGroupLocalDataSource,
    private val accessLogSource: AccessLogDataSource,
    private val appPrefs: AppPrefs,
) : BaseNotificationProcessor(accessLogSource) {

    override suspend fun constructPushPayload(
        push: PushNotificationRaw,
        groupRefreshHook: (suspend (GroupRefreshHookPayload) -> Unit)?
    ): IPushNotificationPresenter.Payload? {
        val payload = push.content?.tryParseFromJson<SosAckNotificationPayload>()
            ?: return null

        try {
            groupRefreshHook?.invoke(
                GroupRefreshHookPayload(
                    groupId = payload.groupId.asGroupOrSpaceId(),
                    cacheTimeDuration = 0.minutes
                )
            )
        } catch (_: Exception) {
        }

        var ownerName: String? = null
        var ackName: String? = null
        try {
            ownerName = groupRepo.getMemberNameOnce(groupId = payload.groupId, userId = payload.memberUserId)
            ackName = groupRepo.getMemberNameOnce(groupId = payload.groupId, userId = payload.ackUserId)
        } catch (_: Exception) {
        }

        val title = when {
            !ackName.isNullOrBlank() && !ownerName.isNullOrBlank() ->
                "$ackName is responding to $ownerName's SOS"
            !ackName.isNullOrBlank() -> "$ackName is responding to an SOS"
            !ownerName.isNullOrBlank() -> "A group member is responding to $ownerName's SOS"
            else -> "A group member is responding to an SOS"
        }

        return IPushNotificationPresenter.Payload(
            notificationId = ("sos_ack_${payload.alertId}_${payload.ackUserId}").hashCode(),
            notificationGroupId = "sos_acks",
            title = title,
            message = null,
            timeMillis = push.createdAt.toEpochMilliseconds(),
            timeInfo = null,
            loggerTag = "sos_ack_notification"
        )
    }

    @Serializable
    private data class SosAckNotificationPayload constructor(
        val alertId: String,
        val memberUserId: String,
        val ackUserId: String,
        val groupId: String,
        val ackAt: String? = null,
    )
}
