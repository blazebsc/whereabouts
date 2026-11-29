package app.paralino.core.domain.location

import app.paralino.core.db.AppPrefs
import app.paralino.core.models.base.GroupOrSpaceId
import app.paralino.core.models.location.LocationPerformanceType
import app.paralino.core.models.location.LocationSharingContract
import app.paralino.core.models.location.MemberDeviceStatus
import app.paralino.core.models.location.MemberDeviceStatusType
import app.paralino.core.provider.IDeviceApiProvider
import app.paralino.core.provider.NetworkType
import app.paralino.core.provider.IValueFormatter
import app.paralino.core.repo.LocationSharingManager
import app.paralino.core.repo.location.LocationPerformanceManager
import app.paralino.core.utils.extensions.nowUTC
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt

class MemberDeviceStatusProvider(
    private val locationSharingManager: LocationSharingManager,
    private val deviceApiProvider: IDeviceApiProvider,
    private val locationPerformanceManager: LocationPerformanceManager,
    private val valueFormatter: IValueFormatter,
    private val appPrefs: AppPrefs
) {

    private suspend fun getStatusType(
        groupId: GroupOrSpaceId,
        contract: LocationSharingContract?
    ): MemberDeviceStatusType {
        val locationStatus = deviceApiProvider.locationStatusProvider.currentStatus
        val isSharingActive = contract?.asValidContract()?.groupOrSpaceId == groupId ||
                locationSharingManager.isSharingActiveForGroup(groupId)
        val shareDeviceStatus = contract?.shareDeviceStatus ?: false

        // if app was not launched from foreground and we are missing background location permission
        val missingBackgroundPermission = !locationStatus.isBackgroundPermissionAllowed
                && !deviceApiProvider.appLifecycleState.value.current.activeOrInactive
                && !deviceApiProvider.appLifecycleState.value.wasEverActive

        return when {
            !isSharingActive -> {
                if (shareDeviceStatus) MemberDeviceStatusType.NOT_SHARING
                else MemberDeviceStatusType.INACTIVE
            }

            !locationStatus.isAnyLocationPermissionAllowed -> {
                if (shareDeviceStatus) MemberDeviceStatusType.MISSING_PERMISSIONS
                else MemberDeviceStatusType.INACTIVE
            }

            missingBackgroundPermission -> {
                if (shareDeviceStatus) MemberDeviceStatusType.MISSING_PERMISSIONS
                else MemberDeviceStatusType.INACTIVE
            }

            !locationStatus.isGpsOn -> {
                if (shareDeviceStatus) MemberDeviceStatusType.GPS_OFF
                else MemberDeviceStatusType.INACTIVE
            }

            locationPerformanceManager.locationPerformanceType.value.isThrottlingVeryHighRequest -> MemberDeviceStatusType.TOO_MANY_REQUESTS
            locationPerformanceManager.locationPerformanceType.value.isBatterySaverOn -> {
                if (shareDeviceStatus) MemberDeviceStatusType.BATTERY_SAVER_ON
                else MemberDeviceStatusType.IDLE
            }

            locationPerformanceManager.locationPerformanceType.value.isThrottlingPerformance -> MemberDeviceStatusType.THROTTLING
            locationPerformanceManager.locationPerformanceType.value.isSlow -> MemberDeviceStatusType.IDLE
            else -> MemberDeviceStatusType.ACTIVE
        }
    }

    suspend fun getStatus(
        groupId: GroupOrSpaceId,
        contract: LocationSharingContract? = null,
        currentSpeedMps: Float? = null
    ): MemberDeviceStatus {
        val sharingContract = contract ?: locationSharingManager.getUnfilteredContractForGroupOnce(groupId)
        val validContract = sharingContract?.asValidContract()
        val sharingBattery = validContract?.shareBattery == true
        val sharingNetwork = validContract?.shareNetwork == true
        val connectionStatusProvider = deviceApiProvider.connectionStatusProvider
        val networkType = if (sharingNetwork) connectionStatusProvider.initAndGetStatus().networkType else null
        val isDriving = updateDrivingSamples(currentSpeedMps)
        return MemberDeviceStatus(
            timeUTC = valueFormatter.currentTimeForApi(),
            tz = TimeZone.currentSystemDefault().offsetAt(nowUTC()).toString(),
            batteryLevel = if (sharingBattery) deviceApiProvider.batteryLevel else null,
            isCharging = if (sharingBattery) deviceApiProvider.isCharging.takeIf { sharingBattery } else null,
            network = networkType?.key,
            signal = if (sharingNetwork) connectionStatusProvider.getSignalStrength() else null,
            wifiSsid = if (sharingNetwork && networkType == NetworkType.WIFI) {
                connectionStatusProvider.getConnectedWifi()?.ssid
            } else null,
            carrier = if (sharingNetwork && networkType != null && networkType != NetworkType.WIFI) {
                connectionStatusProvider.getCarrierName()
            } else null,
            checkIn = appPrefs.checkInText.takeIf { it.isNotBlank() && appPrefs.checkInUntil > nowUTC().toEpochMilliseconds() },
            isDriving = isDriving,
            status = getStatusType(groupId, sharingContract).fullKey
        )
    }

    /**
     * Sustained-speed driving detection from the last 10 minutes of GPS fixes:
     * driving = at least [DRIVING_SAMPLES_REQUIRED] of the last
     * [DRIVING_SAMPLES_WINDOW] fixes above [DRIVING_SPEED_MPS].
     */
    private fun updateDrivingSamples(currentSpeedMps: Float?): Boolean {
        // constants: 15 mph ≈ 6.7 m/s driving threshold; Life360 arms trips at
        // 15 mph sustained over 5 location points (automotiveTripStart config)
        val now = nowUTC().toEpochMilliseconds()
        val samples = appPrefs.drivingSpeedSamples.split(",")
            .mapNotNull {
                val pair = it.split(":")
                if (pair.size == 2) {
                    val ts = pair[0].toLongOrNull() ?: return@mapNotNull null
                    val spd = pair[1].toFloatOrNull() ?: return@mapNotNull null
                    ts to spd
                } else null
            }
            .filter { (ts, _) -> now - ts < 10 * 60_000L }
            .toMutableList()

        if (currentSpeedMps != null) {
            samples.add(now to currentSpeedMps)
        }

        val pruned = samples.sortedBy { it.first }.takeLast(10)
        appPrefs.drivingSpeedSamples = pruned.joinToString(",") { "${it.first}:${it.second}" }

        val moving = pruned.count { it.second >= DRIVING_SPEED_MPS }
        return pruned.size >= DRIVING_SAMPLES_REQUIRED && moving >= DRIVING_SAMPLES_REQUIRED
    }

    companion object {
        const val DRIVING_SPEED_MPS = 6.7f
        const val DRIVING_SAMPLES_REQUIRED = 4
    }
}
