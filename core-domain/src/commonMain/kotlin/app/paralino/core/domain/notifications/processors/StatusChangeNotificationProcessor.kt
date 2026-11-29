package app.paralino.core.domain.notifications.processors

import app.paralino.core.db.AppPrefs
import app.paralino.core.domain.notifications.IPushNotificationPresenter
import app.paralino.core.models.base.asGroupOrSpaceId
import app.paralino.core.models.raw.PushNotificationRaw
import app.paralino.core.provider.localizedString
import app.paralino.core.repo.base.AccessLogDataSource
import app.paralino.core.repo.group.UserGroupLocalDataSource
import app.paralino.core.resources.moko.*
import app.paralino.core.utils.extensions.tryParseFromJson
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.minutes

/**
 * "status_change" push docs — a member's device state changed in a way the
 * group should know about: location sharing turned off, GPS off, permissions
 * revoked, battery saver on, or sharing back on.
 */
class StatusChangeNotificationProcessor(
    private val groupRepo: UserGroupLocalDataSource,
    private val accessLogSource: AccessLogDataSource,
    private val appPrefs: AppPrefs,
) : BaseNotificationProcessor(accessLogSource) {

    override suspend fun constructPushPayload(
        push: PushNotificationRaw,
        groupRefreshHook: (suspend (GroupRefreshHookPayload) -> Unit)?
    ): IPushNotificationPresenter.Payload? {

        val payload = push.content?.tryParseFromJson<StatusChangeNotificationPayload>()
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

        var name: String? = null
        try {
            name = groupRepo.getMemberNameOnce(groupId = payload.groupId, userId = payload.memberUserId)
        } catch (_: Exception) {
        }

        val changeText = when (payload.statusKey) {
            KEY_SHARING_OFF -> MR.strings.status_change_sharing_off.localizedString()
            KEY_GPS_OFF -> MR.strings.status_change_gps_off.localizedString()
            KEY_PERMISSIONS_MISSING -> MR.strings.status_change_permissions_missing.localizedString()
            KEY_SHARING_ON -> MR.strings.status_change_sharing_on.localizedString()
            KEY_BATTERY_SAVER -> MR.strings.status_change_battery_saver.localizedString()
            else -> payload.statusKey
        }

        val title = if (name.isNullOrBlank()) {
            changeText.replaceFirstChar { it.uppercase() }
        } else {
            MR.strings.status_change_notification.localizedString(name, changeText)
        }

        return IPushNotificationPresenter.Payload(
            notificationId = ("status_${payload.memberUserId}_${payload.statusKey}").hashCode(),
            notificationGroupId = "status_changes",
            title = title,
            message = null,
            timeMillis = push.createdAt.toEpochMilliseconds(),
            timeInfo = null,
            loggerTag = "status_change_notification"
        )
    }

    @Serializable
    private data class StatusChangeNotificationPayload constructor(
        val memberUserId: String,
        val groupId: String,
        val statusKey: String,
        val triggerAt: String? = null
    )

    companion object {
        const val KEY_SHARING_OFF = "sharing_off"
        const val KEY_GPS_OFF = "gps_off"
        const val KEY_PERMISSIONS_MISSING = "permissions_missing"
        const val KEY_SHARING_ON = "sharing_on"
        const val KEY_BATTERY_SAVER = "battery_saver"
    }
}
