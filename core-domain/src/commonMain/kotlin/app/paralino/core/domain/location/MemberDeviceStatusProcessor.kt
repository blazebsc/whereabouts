package app.paralino.core.domain.location

import app.paralino.core.domain.location.history.SavePendingLocationUseCase
import app.paralino.core.logg
import app.paralino.core.models.base.GroupOrSpaceId
import app.paralino.core.models.location.LocationUpdateDataFromDevice
import app.paralino.core.models.location.MemberDeviceStatus
import app.paralino.core.models.location.MemberDeviceStatusType
import app.paralino.core.models.location.MemberGroupIdForUpload
import app.paralino.core.provider.IOneTimeLocationProvider
import app.paralino.core.repo.LocationSharingManager
import app.paralino.core.repo.api.IFunctionsApi
import app.paralino.core.repo.api.ServerFunction
import app.paralino.core.repo.api.runAndWait
import app.paralino.core.db.AppPrefs
import app.paralino.core.utils.extensions.nowUTC
import app.paralino.core.models.raw.StatusEventPayload
import app.paralino.core.repo.base.BaseRepository
import app.paralino.core.repo.base.RemotePreference
import app.paralino.core.repo.places.PlaceActivityUploadEngine

class MemberDeviceStatusProcessor(
    private val saveLocationUseCase: SaveLocationUseCase,
    private val savePendingLocationUseCase: SavePendingLocationUseCase,
    private val payloadProvider: LocationPayloadProvider,
    private val sharingManager: LocationSharingManager,
    private val oneTimeLocationProvider: IOneTimeLocationProvider,
    private val batteryAlertUploadEngine: BatteryAlertUploadEngine,
    private val placeActivityUploadEngine: PlaceActivityUploadEngine,
    private val functionsApi: IFunctionsApi,
    private val appPrefs: AppPrefs,
) : BaseRepository() {

    suspend fun pushDeviceStatus(groupId: GroupOrSpaceId, location: LocationUpdateDataFromDevice? = null) {
        triggerRemoteMaybe(
            remotePreference = RemotePreference.CACHE(
                key = "device_status",
                timeMillis = 1_000
            )
        ) {
            val lastLocation = oneTimeLocationProvider.getLastLocation(IOneTimeLocationProvider.RequestType.CacheOnly)
            val payload = payloadProvider.getLocationPayload(
                groupId = groupId,
                data = location ?: lastLocation,
                contract = sharingManager.currentSharingContractForGroup(groupId)
            ).payload

            if (payload != null) {
                logg.v("device_status","Update device status in group $groupId with location (${payload.locationData != null})")
                try {
                    saveLocationUseCase.uploadAndSaveCurrentLocation(MemberGroupIdForUpload(payload))
                } finally {
                    savePendingLocationUseCase.saveNewLocations(listOf(payload))

                    // trigger sync for pending data regardless of error
                    batteryAlertUploadEngine.sendBatteryAlert(payloads = listOf(payload))
                    placeActivityUploadEngine.syncPendingEventsInBackground()
                    detectAndUploadStatusChange(groupId, payload.deviceStatus)
                }
            }
        }
    }

    /**
     * Notifies the group when this device's status changes in a way the
     * member list should explain: sharing off, GPS off, permissions revoked —
     * and when it comes back. Rate-limited to one event per status per hour.
     * Life360 parity: their "ls"/"st"/"power_save" push types.
     */
    private suspend fun detectAndUploadStatusChange(groupId: GroupOrSpaceId, status: MemberDeviceStatus?) {
        val statusKey = when (status?.statusType) {
            MemberDeviceStatusType.NOT_SHARING -> KEY_SHARING_OFF
            MemberDeviceStatusType.GPS_OFF -> KEY_GPS_OFF
            MemberDeviceStatusType.MISSING_PERMISSIONS -> KEY_PERMISSIONS_MISSING
            MemberDeviceStatusType.BATTERY_SAVER_ON -> KEY_BATTERY_SAVER
            MemberDeviceStatusType.ACTIVE -> KEY_SHARING_ON
            else -> return
        }

        val now = nowUTC().toEpochMilliseconds()
        if (appPrefs.lastPushedStatus(groupId.id) == statusKey) return
        if (now - appPrefs.lastPushedStatusTime(groupId.id) < 3_600_000L) return

        appPrefs.setLastPushedStatus(groupId.id, statusKey, now)

        try {
            functionsApi.runAndWait(
                function = ServerFunction.EVENT_STATUS,
                data = StatusEventPayload(groupId = groupId.id, statusKey = statusKey)
            )
            logg.i("device_status", "Status change uploaded: $statusKey for $groupId")
        } catch (e: Exception) {
            logg.w("device_status", "Status change upload failed: ${e.message}")
        }
    }

    private companion object {
        const val KEY_SHARING_OFF = "sharing_off"
        const val KEY_GPS_OFF = "gps_off"
        const val KEY_PERMISSIONS_MISSING = "permissions_missing"
        const val KEY_SHARING_ON = "sharing_on"
        const val KEY_BATTERY_SAVER = "battery_saver"
    }
}