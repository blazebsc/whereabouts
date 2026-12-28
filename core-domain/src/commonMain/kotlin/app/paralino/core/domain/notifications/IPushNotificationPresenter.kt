package app.paralino.core.domain.notifications

import app.paralino.core.provider.InAppLogger

abstract class IPushNotificationPresenter(
    private val inAppLogger: InAppLogger
) {
    protected abstract fun showPushNotification(payload: Payload)

    fun notify(payload: Payload) {
        inAppLogger.logNotificationPayload(payload)
        showPushNotification(payload)
    }

    data class Payload(
        val notificationId: Int,
        val notificationGroupId: String?,
        val title: String,
        val message: String?,
        val timeMillis: Long?,
        val timeInfo: String?,
        val loggerTag: String? = null,
        val actions: List<Action> = emptyList()
    ) {
        data class Action(
            val id: String,
            val title: String,
            val type: String = TYPE_SOS_ACK,
            val alertId: String? = null,
            val memberUserId: String? = null,
            val groupId: String? = null,
        ) {
            companion object {
                const val TYPE_SOS_ACK = "sos_ack"
            }
        }

        // Swift-friendly accessors (avoid bridging the actions List in Swift).
        val hasSosAckAction: Boolean get() = sosAckAlertId != null
        val sosAckAlertId: String? get() = actions.firstOrNull { it.type == Action.TYPE_SOS_ACK }?.alertId
        val sosAckMemberUserId: String? get() = actions.firstOrNull { it.type == Action.TYPE_SOS_ACK }?.memberUserId
        val sosAckGroupId: String? get() = actions.firstOrNull { it.type == Action.TYPE_SOS_ACK }?.groupId
    }

    companion object {
        val notificationGroupSystem = "system_messages"
    }
}

abstract class IInfoMessagesNotificationPresenter(inAppLogger: InAppLogger) :
    IPushNotificationPresenter(inAppLogger)

abstract class IPlaceActivityNotificationPresenter(inAppLogger: InAppLogger) :
    IPushNotificationPresenter(inAppLogger)

abstract class ISosNotificationPresenter(inAppLogger: InAppLogger) :
    IPushNotificationPresenter(inAppLogger)

abstract class IGroupActivityNotificationPresenter(inAppLogger: InAppLogger) :
    IPushNotificationPresenter(inAppLogger)
