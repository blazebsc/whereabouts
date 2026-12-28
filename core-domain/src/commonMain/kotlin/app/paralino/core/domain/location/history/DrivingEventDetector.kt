package app.paralino.core.domain.location.history

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class DrivingEventType {
    HARSH_BRAKING,
    RAPID_ACCELERATION,
    SHARP_TURN,
}

data class DrivingEvent(
    val type: DrivingEventType,
    val timeMs: Long,
    val magnitude: Float,
)

data class DrivingEventSummary(
    val harshBraking: Int,
    val rapidAcceleration: Int,
    val sharpTurns: Int,
) {
    val total: Int get() = harshBraking + rapidAcceleration + sharpTurns

    val summaryText: String?
        get() {
            if (total == 0) return null
            return buildList {
                if (harshBraking > 0) add("$harshBraking harsh brake" + if (harshBraking > 1) "s" else "")
                if (rapidAcceleration > 0) add("$rapidAcceleration rapid accel")
                if (sharpTurns > 0) add("$sharpTurns sharp turn" + if (sharpTurns > 1) "s" else "")
            }.joinToString(", ")
        }
}

/**
 * On-device harsh-driving detection from GPS history points (no extra sensor
 * permission, works on every platform). Event thresholds are deliberately
 * conservative so ordinary city traffic and GPS jitter don't trigger them.
 */
object DrivingEventDetector {

    private const val MAX_PAIR_GAP_MS = 8_000L
    private const val BRAKE_THRESHOLD_MPS2 = 3.0f
    private const val ACCEL_THRESHOLD_MPS2 = 2.5f
    private const val MIN_BRAKE_DROP_MPS = 4f
    private const val MIN_ACCEL_GAIN_MPS = 3f
    private const val MIN_EVENT_SPEED_MPS = 4.5f
    private const val TURN_MIN_DEGREES = 45f
    private const val TURN_MIN_SPEED_MPS = 5f
    private const val TURN_MIN_SEGMENT_M = 15.0
    private const val MAX_TURN_GAP_MS = 12_000L
    private const val EVENT_COOLDOWN_MS = 8_000L

    fun detect(samples: List<DrivingStatsCalculator.Sample>): List<DrivingEvent> {
        val sorted = samples
            .filter { !it.lat.isNaN() && !it.lng.isNaN() }
            .sortedBy { it.timeMs }
        if (sorted.size < 2) return emptyList()

        val events = mutableListOf<DrivingEvent>()
        val lastEventAt = mutableMapOf<DrivingEventType, Long>()
        var lastBearing: Float? = null
        var lastBearingAt = 0L

        fun emit(type: DrivingEventType, timeMs: Long, magnitude: Float) {
            val previous = lastEventAt[type]
            if (previous != null && timeMs - previous < EVENT_COOLDOWN_MS) return
            lastEventAt[type] = timeMs
            events.add(DrivingEvent(type, timeMs, magnitude))
        }

        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val cur = sorted[i]
            val gapMs = cur.timeMs - prev.timeMs
            if (gapMs <= 0 || gapMs > MAX_PAIR_GAP_MS) {
                lastBearing = null
                continue
            }
            val dt = gapMs / 1000f
            val vPrev = prev.speedMps
            val vCur = cur.speedMps
            if (vPrev != null && vCur != null) {
                val dv = vCur - vPrev
                val accel = dv / dt
                if (accel <= -BRAKE_THRESHOLD_MPS2 &&
                    dv <= -MIN_BRAKE_DROP_MPS && vPrev >= MIN_EVENT_SPEED_MPS) {
                    emit(DrivingEventType.HARSH_BRAKING, cur.timeMs, -accel)
                } else if (accel >= ACCEL_THRESHOLD_MPS2 &&
                    dv >= MIN_ACCEL_GAIN_MPS && vCur >= MIN_EVENT_SPEED_MPS) {
                    emit(DrivingEventType.RAPID_ACCELERATION, cur.timeMs, accel)
                }
            }

            val segmentMeters = haversineMeters(prev, cur)
            val speedForTurn = cur.speedMps ?: ((segmentMeters / (gapMs / 1000.0)).toFloat())
            if (segmentMeters >= TURN_MIN_SEGMENT_M && speedForTurn >= TURN_MIN_SPEED_MPS) {
                val bearing = bearingDegrees(prev.lat, prev.lng, cur.lat, cur.lng)
                val previousBearing = lastBearing
                if (previousBearing != null && cur.timeMs - lastBearingAt <= MAX_TURN_GAP_MS) {
                    var delta = bearing - previousBearing
                    while (delta > 180f) delta -= 360f
                    while (delta < -180f) delta += 360f
                    if (abs(delta) >= TURN_MIN_DEGREES) {
                        emit(DrivingEventType.SHARP_TURN, cur.timeMs, abs(delta))
                    }
                }
                lastBearing = bearing
                lastBearingAt = cur.timeMs
            }
        }
        return events
    }

    fun summarize(events: List<DrivingEvent>): DrivingEventSummary = DrivingEventSummary(
        harshBraking = events.count { it.type == DrivingEventType.HARSH_BRAKING },
        rapidAcceleration = events.count { it.type == DrivingEventType.RAPID_ACCELERATION },
        sharpTurns = events.count { it.type == DrivingEventType.SHARP_TURN },
    )

    private fun bearingDegrees(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
        val phi1 = lat1 * PI / 180.0
        val phi2 = lat2 * PI / 180.0
        val dLng = (lng2 - lng1) * PI / 180.0
        val y = sin(dLng) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLng)
        return ((atan2(y, x) * 180.0 / PI) + 360.0).toFloat() % 360f
    }

    private fun haversineMeters(a: DrivingStatsCalculator.Sample, b: DrivingStatsCalculator.Sample): Double {
        val r = 6_371_000.0
        val dLat = (b.lat - a.lat) * PI / 180.0
        val dLng = (b.lng - a.lng) * PI / 180.0
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(a.lat * PI / 180.0) * cos(b.lat * PI / 180.0) *
            sin(dLng / 2) * sin(dLng / 2)
        return 2 * r * atan2(sqrt(h), sqrt(1 - h))
    }
}
