package app.paralino.android.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import app.paralino.core.domain.safety.SosAckPayload
import app.paralino.core.logg
import app.paralino.core.repo.api.IFunctionsApi
import app.paralino.core.repo.api.ServerFunction
import app.paralino.core.repo.api.runAndWait
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/** Handles the "I'm responding" action on an SOS notification. */
class SosAckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alertId = intent.getStringExtra(EXTRA_ALERT_ID) ?: return
        val memberUserId = intent.getStringExtra(EXTRA_MEMBER_USER_ID)
        val groupId = intent.getStringExtra(EXTRA_GROUP_ID)
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val api = GlobalContext.get().get<IFunctionsApi>()
                api.runAndWait(
                    function = ServerFunction.SOS_ACK,
                    data = SosAckPayload(alertId = alertId, memberUserId = memberUserId, groupId = groupId),
                )
                logg.i("sos_notification", "Acknowledged SOS $alertId")
                if (notificationId != 0) {
                    NotificationManagerCompat.from(context).cancel(notificationId)
                }
            } catch (e: Exception) {
                logg.w("sos_notification", "SOS acknowledgement failed: ${e.message}")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_ALERT_ID = "alertId"
        const val EXTRA_MEMBER_USER_ID = "memberUserId"
        const val EXTRA_GROUP_ID = "groupId"
        const val EXTRA_NOTIFICATION_ID = "notificationId"
    }
}
