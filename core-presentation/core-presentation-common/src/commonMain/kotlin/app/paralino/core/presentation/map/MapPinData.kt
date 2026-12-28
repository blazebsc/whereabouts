package app.paralino.core.presentation.map

import androidx.compose.runtime.Stable
import app.paralino.core.models.base.GroupOrSpaceId
import app.paralino.core.models.base.ImageModel
import app.paralino.core.models.data
import app.paralino.core.models.location.LocationHistoryPointLocationModel
import app.paralino.core.models.location.LocationHistoryPointState
import app.paralino.core.models.location.MemberLocation
import kotlin.math.pow
import kotlin.math.roundToInt

enum class MapSpeedTone { WALK, BIKE, DRIVE, FAST, OVER_LIMIT }

private const val SPEED_LIMIT_TOLERANCE_KMH = 5f

private const val MIN_ZOOMED_FOCUSED_PIN_SIZE = 60

@Stable
data class MapPinData constructor(
    val groupOrSpaceId: GroupOrSpaceId,
    val markerId: String,
    val pinType: MapPinType,
    val markerStyle: MapMarkerStyle,
    val focused: Boolean,
    val active: Boolean,
    val obsolete: Boolean,
    val hidden: Boolean,
    val image: ImageModel?,
    val lat: Double,
    val lng: Double,
    val isApproximate: Boolean,
    val title: String? = null,
    val timeInfo: String? = null,
    val accuracy: Float = 0f,
    val shouldShowApproximateCircle: Boolean,
    val speedMps: Float? = null,
    val speedText: String? = null,
    val speedLimitKmh: Int? = null,
) {
    val speedLimitLabel: String?
        get() = speedLimitKmh?.takeIf { it > 0 }?.toString()

    // speed bubble tone next to the avatar while moving (hidden when stationary / stale)
    val speedTone: MapSpeedTone?
        get() {
            if (obsolete || hidden) return null
            val mps = speedMps ?: return null
            val kmh = mps * 3.6f
            if (kmh < 3.6f) return null
            val limit = speedLimitKmh
            if (limit != null && limit > 0 && kmh > limit + SPEED_LIMIT_TOLERANCE_KMH) {
                return MapSpeedTone.OVER_LIMIT
            }
            return when {
                kmh < 8f -> MapSpeedTone.WALK
                kmh < 25f -> MapSpeedTone.BIKE
                kmh < 80f -> MapSpeedTone.DRIVE
                else -> MapSpeedTone.FAST
            }
        }

    constructor(
        location: MemberLocation,
        name: String?,
        image: ImageModel?,
        timeInfo: String?
    ) : this(
        groupOrSpaceId = location.groupOrSpaceId,
        markerId = location.id,
        pinType = MapPinType.MEMBER,
        markerStyle = if(location.locationData.data?.isAccurateForPinType == true) MapMarkerStyle.PIN else MapMarkerStyle.CIRCLE,
        focused = false,
        active = location.isPinActive,
        obsolete = location.isLocationAvailableButOld,
        hidden = location.isLocationAvailableButOld,
        title = name,
        image = image,
        timeInfo = timeInfo,
        lat = location.locationData.data!!.lat,
        lng = location.locationData.data!!.lng,
        accuracy = location.locationData.data?.accuracy ?: 0f,
        isApproximate = location.locationData.data?.isApproximate == true,
        shouldShowApproximateCircle = location.locationData.data?.shouldShowApproximateCircle ?: false
    )

    constructor(
        id: String,
        groupId: GroupOrSpaceId,
        location: LocationHistoryPointLocationModel,
        name: String?,
        image: ImageModel?,
        timeInfo: String?
    ) : this(
        groupOrSpaceId = groupId,
        markerId = id,
        pinType = MapPinType.MEMBER,
        markerStyle = if(location.acc < 100) MapMarkerStyle.PIN else MapMarkerStyle.CIRCLE,
        focused = false,
        active = true,
        obsolete = false,
        hidden = false,
        title = name,
        image = image,
        timeInfo = timeInfo,
        lat = location.lat,
        lng = location.lng,
        accuracy = location.acc,
        isApproximate = false,
        shouldShowApproximateCircle = location.acc > 5
    )

    constructor(
        id: String,
        groupId: GroupOrSpaceId,
        cluster: LocationHistoryPointState.Cluster,
        name: String?,
        image: ImageModel?,
        timeInfo: String?
    ) : this(
        groupOrSpaceId = groupId,
        markerId = id,
        pinType = MapPinType.MEMBER,
        markerStyle = MapMarkerStyle.CIRCLE,
        focused = false,
        active = true,
        obsolete = false,
        hidden = false,
        title = name,
        image = image,
        timeInfo = timeInfo,
        lat = cluster.lat,
        lng = cluster.lng,
        accuracy = cluster.accuracy,
        isApproximate = false,
        shouldShowApproximateCircle = cluster.accuracy > 5
    )

    @Stable
    fun getPinSize(): Int {
        return when (pinType) {
            MapPinType.MEMBER -> {
                when {
                    focused -> when (markerStyle) {
                        MapMarkerStyle.PIN -> 110
                        MapMarkerStyle.CIRCLE -> 90
                    }

                    active -> when (markerStyle) {
                        MapMarkerStyle.PIN -> 80
                        MapMarkerStyle.CIRCLE -> 60
                    }

                    else -> when (markerStyle) {
                        MapMarkerStyle.PIN -> 40
                        MapMarkerStyle.CIRCLE -> 40
                    }
                }
            }

            MapPinType.PLACE -> {
                when {
                    focused -> 50
                    else -> 30
                }
            }

            MapPinType.PRIVACY_ZONE -> {
                when {
                    focused -> 50
                    else -> 30
                }
            }
        }
    }

    // focused member avatar shrinks as the map zooms in (min 60dp; z<=14 keeps full size)
    fun getPinSizeForZoom(zoom: Double): Int {
        val base = getPinSize()
        if (!focused || pinType != MapPinType.MEMBER) return base
        val scale = 2.0.pow((14.0 - zoom) / 4.0).coerceIn(0.5, 1.0)
        return maxOf(MIN_ZOOMED_FOCUSED_PIN_SIZE, (base * scale).roundToInt())
    }

    fun asFocusedMarker(): FocusedMarkerData {
        return FocusedMarkerData(markerId = this.markerId, type = this.pinType)
    }
}

enum class MapPinType {
    MEMBER, PLACE, PRIVACY_ZONE
}

enum class MapMarkerStyle {
    PIN, CIRCLE
}

data class FocusedMarkerData constructor(
    val markerId: String,
    val type: MapPinType
)