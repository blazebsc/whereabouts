package app.paralino.core.domain.location.history

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Driving/travel summary computed on-device from E2E-decrypted history
 * points. No backend, no routing service.
 *
 * A "moving segment" is the gap between two consecutive points where the
 * device actually travelled (speed above [WALK_SPEED_MPS] and the points
 * are more than [MIN_SEGMENT_METERS] apart — GPS jitter at rest is ignored).
 */
data class DrivingStats(
    val distanceKm: Float,
    val maxSpeedKmh: Int,
    val movingMinutes: Int,
) {
    val hasData: Boolean get() = distanceKm > 0.1f || maxSpeedKmh > 0
    val summaryText: String
        get() = buildString {
            if (distanceKm >= 0.1f) {
                val tenthKm = (distanceKm * 10).roundToInt()
                append("${tenthKm / 10}.${tenthKm % 10} km")
            }
            if (maxSpeedKmh > 0) {
                if (isNotEmpty()) append(" · ")
                append("max $maxSpeedKmh km/h")
            }
            if (movingMinutes > 0) {
                if (isNotEmpty()) append(" · ")
                append("$movingMinutes min moving")
            }
        }
}

object DrivingStatsCalculator {

    data class Sample(val timeMs: Long, val lat: Double, val lng: Double, val speedMps: Float?)

    fun calculate(samples: List<Sample>): DrivingStats {
        val sorted = samples
            .filter { !it.lat.isNaN() && !it.lng.isNaN() }
            .sortedBy { it.timeMs }
        if (sorted.size < 2) return DrivingStats(0f, 0, 0)

        var distanceM = 0.0
        var movingMs = 0L
        var maxSpeed = 0f

        for (sample in sorted) {
            sample.speedMps?.let { if (it > maxSpeed) maxSpeed = it }
        }

        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val cur = sorted[i]
            val gapMs = cur.timeMs - prev.timeMs
            if (gapMs <= 0 || gapMs > MAX_GAP_MS) continue // break in the data — don't bridge hours

            val segMeters = distanceMetersDouble(prev, cur)
            val segSpeed = if (gapMs > 0) (segMeters / gapMs * 1000).toFloat() else 0f
            // reported speed wins over displacement — jitter inflates distance
            val effective = cur.speedMps ?: segSpeed

            // only count as travel if actually moving (jitter at rest ignored)
            if (effective >= WALK_SPEED_MPS && segMeters >= MIN_SEGMENT_METERS) {
                distanceM += segMeters
                movingMs += gapMs
            }
        }

        return DrivingStats(
            distanceKm = (distanceM / 1000.0).toFloat(),
            maxSpeedKmh = (maxSpeed * 3.6f).toInt(),
            movingMinutes = (movingMs / 60_000L).toInt()
        )
    }

    private fun distanceMeters(a: Sample, b: Sample): Float {
        val r = 6_371_000.0
        val dLat = (b.lat - a.lat) * PI / 180.0
        val dLng = (b.lng - a.lng) * PI / 180.0
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(a.lat * PI / 180.0) * cos(b.lat * PI / 180.0) *
            sin(dLng / 2) * sin(dLng / 2)
        return (2 * r * atan2(sqrt(h), sqrt(1 - h))).toFloat()
    }

    private fun distanceMetersDouble(a: Sample, b: Sample): Double {
        val r = 6_371_000.0
        val dLat = (b.lat - a.lat) * PI / 180.0
        val dLng = (b.lng - a.lng) * PI / 180.0
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(a.lat * PI / 180.0) * cos(b.lat * PI / 180.0) *
            sin(dLng / 2) * sin(dLng / 2)
        return 2 * r * atan2(sqrt(h), sqrt(1 - h))
    }

    private const val WALK_SPEED_MPS = 1.2f   // ~4.3 km/h
    private const val MIN_SEGMENT_METERS = 25f
    internal const val MAX_GAP_MS = 10 * 60_000L
}

/**
 * Segments history points into trips, using Life360's trip-engine movement
 * rules: a trip starts on sustained movement and ends when the device stays
 * near-stationary (or the data gaps out). Trips under MIN_TRIP_KM are
 * discarded (GPS jitter around home isn't a "trip").
 */
object TripSegmenter {

    data class Trip(
        val startMs: Long,
        val endMs: Long,
        val distanceKm: Float,
        val maxSpeedKmh: Int
    ) {
        val durationMin: Int get() = ((endMs - startMs) / 60_000L).toInt()
        val isReal: Boolean get() = distanceKm >= MIN_TRIP_KM
    }

    fun calculate(samples: List<DrivingStatsCalculator.Sample>): List<Trip> {
        val sorted = samples
            .filter { !it.lat.isNaN() && !it.lng.isNaN() }
            .sortedBy { it.timeMs }
        if (sorted.size < 3) return emptyList()

        val trips = mutableListOf<Trip>()
        var tripStart = 0L
        var tripDistance = 0.0
        var maxSpeed = 0f
        var inTrip = false
        var stationarySince = 0L

        fun endTrip(endMs: Long) {
            if (inTrip) {
                trips.add(
                    Trip(
                        startMs = tripStart,
                        endMs = endMs,
                        distanceKm = (tripDistance / 1000.0).toFloat(),
                        maxSpeedKmh = (maxSpeed * 3.6f).toInt()
                    )
                )
            }
            inTrip = false
            tripDistance = 0.0
            maxSpeed = 0f
        }

        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val cur = sorted[i]
            val gapMs = cur.timeMs - prev.timeMs
            if (gapMs <= 0 || gapMs > DrivingStatsCalculator.MAX_GAP_MS) {
                endTrip(cur.timeMs)
                continue
            }

            val segMeters = haversineMeters(prev, cur)
            val segSpeedMps = (segMeters / (gapMs / 1000.0)).toFloat()
            // trust the GPS-reported speed when present — displacement alone
            // inflates under jitter. Fall back to displacement-derived speed
            // only for fixes without one.
            val effectiveSpeed = cur.speedMps ?: segSpeedMps
            val moving = effectiveSpeed >= WALK_SPEED_MPS && segMeters >= MIN_MOVE_METERS

            if (!inTrip && moving) {
                inTrip = true
                tripStart = prev.timeMs
                tripDistance = 0.0
                maxSpeed = 0f
                stationarySince = 0L
            }

            if (!inTrip) continue

            tripDistance += segMeters
            cur.speedMps?.let { if (it > maxSpeed) maxSpeed = it }
            if (segSpeedMps > maxSpeed) maxSpeed = segSpeedMps

            if (!moving) {
                if (stationarySince == 0L) stationarySince = prev.timeMs
                if (cur.timeMs - stationarySince >= STOP_SUSTAIN_MS) {
                    endTrip(prev.timeMs)
                }
            } else {
                stationarySince = 0L
            }
        }

        if (inTrip) endTrip(sorted.last().timeMs)

        return trips.filter { it.isReal }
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

    private const val WALK_SPEED_MPS = 1.2f
    private const val MIN_MOVE_METERS = 25
    private const val STOP_SUSTAIN_MS = 3 * 60_000L
    private const val MIN_TRIP_KM = 0.3f
}
