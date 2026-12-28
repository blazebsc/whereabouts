package app.paralino.core.domain.safety

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class CrashSeverity(val label: String) {
    MINOR("minor"),
    MODERATE("moderate"),
    SEVERE("severe"),
}

/**
 * Crash detection state machine (shared by Android and iOS).
 *
 * Feed it accelerometer/gyro/barometer samples and GPS fixes; it emits one
 * verdict per incident via [onSuspectedCrash].
 *
 * False-positive guards:
 *  - ARMED only while driving for a sustained period above the arm speed.
 *  - GPS accuracy gate: poor fixes are ignored for arming/confirmation.
 *  - Pre-impact noise gate: a rough baseline (rattling phone, off-road
 *    vibration) rejects impact candidates.
 *  - DELTA-V + STILLNESS + GPS-loss accelerometer stillness fallback.
 *  - Gyroscope rotation and barometer altitude swings reject coaster rides.
 *  - Human confirmation via the caller's countdown.
 */
class CrashDetector(
    private val onSuspectedCrash: () -> Unit,
) {
    /** Cycle/motorcycle mode: lower arm speed/impact/delta-v thresholds. */
    var twoWheelerMode: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            disarm()
        }

    // arming
    private var drivingSince = 0L
    private var armed = false
    private var lastAbovePark = 0L

    // impact in progress
    private var impactAt = 0L
    private var impactLat = Double.NaN
    private var impactLng = Double.NaN
    private var speedBeforeImpact = 0f
    private var impactPeakMps2 = 0f

    private var escalated = false

    /** Gyroscope |ω| in rad/s — sustained rotation during the confirm window rejects (coaster). */
    private var rotationActiveAt = 0L

    /** Pressure samples (Pa) across the confirm window — altitude swing rejects (coaster hills). */
    private var pressureAtImpact = Float.NaN

    /** Latest good GPS timestamp (same clock domain as accelerometer samples). */
    private var lastGoodLocationAt = 0L

    /** Start of the current quiet-accelerometer run while an impact is pending. */
    private var accelStillSince = 0L

    /** Result of the last confirmed crash, for countdown/notification context. */
    var lastCrashSeverity: CrashSeverity? = null
        private set

    /** Estimated velocity change (m/s) of the last confirmed crash. */
    var lastCrashDeltaV: Float = 0f
        private set

    fun lastCrashSeverityLabel(): String? = lastCrashSeverity?.label

    // rolling pre-impact magnitude baseline for the noise gate
    private val baselineMags = FloatArray(PRE_IMPACT_BASELINE_SAMPLES)
    private var baselinePos = 0
    private var baselineCount = 0

    /** GPS speed + position sample (unknown accuracy: NaN). */
    fun onLocationSample(speedMps: Float, lat: Double, lng: Double, timeMs: Long) {
        onLocationSample(speedMps, lat, lng, timeMs, Float.NaN)
    }

    /**
     * GPS speed + position with horizontal accuracy in meters. Non-positive or
     * NaN accuracy is treated as unknown; accuracy worse than
     * [MAX_ACCURACY_METERS] is ignored for arming and confirmation.
     */
    fun onLocationSample(
        speedMps: Float,
        lat: Double,
        lng: Double,
        timeMs: Long,
        accuracyMeters: Float,
    ) {
        if (!accuracyMeters.isNaN() && accuracyMeters > 0f && accuracyMeters > MAX_ACCURACY_METERS) {
            return
        }
        lastGoodLocationAt = timeMs
        lastSpeed = speedMps
        if (escalated) return

        // faster than highway — not driving (plane, train); disarm
        if (speedMps > MAX_SPEED_MPS) {
            disarm()
            return
        }

        // impact pending: confirm via delta-v + stillness
        if (impactAt != 0L) {
            val sinceImpact = timeMs - impactAt
            if (sinceImpact > CONFIRM_WINDOW_MS) {
                resetImpact()
                return
            }

            // sustained rotation since the impact — coaster ride, not a crash
            if (timeMs - rotationActiveAt < ROTATION_SUSTAIN_MS) {
                resetImpact()
                return
            }

            if (!impactLat.isNaN()) {
                val drift = distanceMeters(impactLat, impactLng, lat, lng)
                if (drift > STILLNESS_DRIFT_M) {
                    // still moving away — not a crash site (braking, coaster)
                    resetImpact()
                    return
                }
            }

            if (sinceImpact >= DELTA_V_DELAY_MS) {
                val minDeltaV = if (twoWheelerMode) TWO_WHEELER_DELTA_V_MIN_MPS else DELTA_V_MIN_MPS
                val deltaV = speedBeforeImpact - speedMps
                if (deltaV < minDeltaV) {
                    // speed did not collapse — coaster / braking / fender bender
                    resetImpact()
                    return
                }
            }

            if (impactLat.isNaN()) {
                impactLat = lat
                impactLng = lng
            }

            if (sinceImpact >= STILLNESS_WINDOW_MS) {
                finishEscalation(deltaV = (speedBeforeImpact - speedMps).coerceAtLeast(0f))
            }
            return
        }

        // no impact pending: arming + drift bookkeeping
        if (speedMps >= PARK_SPEED_MPS) lastAbovePark = timeMs

        val armSpeed = if (twoWheelerMode) TWO_WHEELER_ARM_SPEED_MPS else ARM_SPEED_MPS
        val armDuration = if (twoWheelerMode) TWO_WHEELER_ARM_DURATION_MS else ARM_DURATION_MS

        if (armed) {
            // disarm when clearly parked for a while
            if (speedMps < PARK_SPEED_MPS && timeMs - lastAbovePark > PARK_DURATION_MS) {
                disarm()
            }
            return
        }

        if (speedMps >= armSpeed) {
            if (drivingSince == 0L) drivingSince = timeMs
            if (timeMs - drivingSince >= armDuration) {
                armed = true
                drivingSince = 0L
            }
        } else {
            drivingSince = 0L
        }
    }

    /**
     * Gyroscope magnitude |ω| in rad/s. Sustained rotation across the
     * confirmation window rejects the impact — coaster loops/spins keep
     * rotating; a car impact doesn't.
     */
    fun onGyroscopeSample(angularSpeedRadPerS: Float, timeMs: Long) {
        rotationActiveAt = if (angularSpeedRadPerS > ROTATION_RAD_PER_S) timeMs else 0L
    }

    /** Barometer sample in Pa. Altitude swing across the confirm window rejects (coaster hills). */
    fun onPressureSample(pressurePa: Float, timeMs: Long) {
        if (impactAt == 0L) {
            if (pressurePa.isNaN() || pressurePa <= 0) return
            pressureAtImpact = pressurePa
            return
        }
        if (pressureAtImpact.isNaN() || pressurePa <= 0) return

        // ~8 Pa per meter near sea level; > 12m of altitude swing in the
        // confirm window = not a car on a road
        val altitudeDeltaM = (pressureAtImpact - pressurePa) / 8.0f
        if (abs(altitudeDeltaM) > ALTITUDE_SWING_M) {
            resetImpact()
        }
    }

    /**
     * Accelerometer magnitude (m/s²) including gravity, ~20-50Hz.
     * Opens an impact window on a large spike or free-fall, unless the
     * pre-impact signal is too noisy for a reliable comparison.
     */
    fun onAccelerometerSample(magnitude: Float, timeMs: Long) {
        if (escalated) return

        if (impactAt != 0L) {
            if (magnitude > impactPeakMps2) impactPeakMps2 = magnitude
            // GPS-loss fallback: a crash often kills the fix (damaged phone,
            // tunnel, dead GPS). If no good location sample arrived after the
            // impact and the accelerometer settles at rest, escalate once the
            // stillness has lasted long enough.
            if (abs(magnitude - GRAVITY) > ACCEL_STILL_BAND_G * GRAVITY) {
                accelStillSince = 0L
            } else if (accelStillSince == 0L) {
                accelStillSince = timeMs
            }
            if (lastGoodLocationAt <= impactAt &&
                timeMs - impactAt >= ACCEL_FALLBACK_AFTER_MS &&
                accelStillSince != 0L && timeMs - accelStillSince >= ACCEL_STILL_MS) {
                // no GPS fix after impact — assume the vehicle stopped
                finishEscalation(deltaV = speedBeforeImpact)
            }
            return
        }

        val noisy = isPreImpactNoisy()
        addBaselineSample(magnitude)
        if (!armed || noisy) return

        val impactThreshold = (if (twoWheelerMode) TWO_WHEELER_IMPACT_G else IMPACT_G) * GRAVITY
        if (magnitude >= impactThreshold || magnitude <= FREEFALL_G * GRAVITY) {
            impactAt = timeMs
            speedBeforeImpact = lastSpeed
            impactLat = Double.NaN
            impactLng = Double.NaN
            pressureAtImpact = Float.NaN
            accelStillSince = 0L
            impactPeakMps2 = magnitude
        }
    }

    /** Latest speed, kept to measure delta-v across an impact. */
    fun onSpeedSample(speedMps: Float) {
        lastSpeed = speedMps
    }

    fun disarm() {
        armed = false
        drivingSince = 0L
        lastAbovePark = 0L
        resetImpact()
    }

    fun resetAfterEscalation() {
        escalated = false
        lastCrashSeverity = null
        lastCrashDeltaV = 0f
        disarm()
    }

    val isArmed: Boolean get() = armed
    val hasEscalated: Boolean get() = escalated

    private var lastSpeed = 0f

    private fun finishEscalation(deltaV: Float) {
        val peakG = impactPeakMps2 / GRAVITY
        val speedKmh = speedBeforeImpact * 3.6f
        lastCrashDeltaV = deltaV
        lastCrashSeverity = when {
            peakG >= SEVERE_IMPACT_G || deltaV >= SEVERE_DELTA_V_MPS || speedKmh >= SEVERE_SPEED_KMH -> CrashSeverity.SEVERE
            peakG >= MODERATE_IMPACT_G || deltaV >= MODERATE_DELTA_V_MPS || speedKmh >= MODERATE_SPEED_KMH -> CrashSeverity.MODERATE
            else -> CrashSeverity.MINOR
        }
        escalated = true
        onSuspectedCrash()
    }

    private fun isPreImpactNoisy(): Boolean {
        if (baselineCount < 10) return false
        var sum = 0f
        for (i in 0 until baselineCount) sum += baselineMags[i]
        val mean = sum / baselineCount
        var variance = 0f
        for (i in 0 until baselineCount) {
            val d = baselineMags[i] - mean
            variance += d * d
        }
        val std = sqrt(variance / baselineCount)
        return std > PRE_IMPACT_NOISE_STD_MPS2
    }

    private fun addBaselineSample(magnitude: Float) {
        baselineMags[baselinePos] = magnitude
        baselinePos = (baselinePos + 1) % baselineMags.size
        if (baselineCount < baselineMags.size) baselineCount++
    }

    private fun resetImpact() {
        impactAt = 0L
        impactLat = Double.NaN
        impactLng = Double.NaN
        speedBeforeImpact = 0f
        pressureAtImpact = Float.NaN
        rotationActiveAt = 0L
        accelStillSince = 0L
        impactPeakMps2 = 0f
    }

    private fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
        val r = 6_371_000.0
        val dLat = (lat2 - lat1) * PI / 180.0
        val dLng = (lng2 - lng1) * PI / 180.0
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(lat1 * PI / 180.0) * cos(lat2 * PI / 180.0) *
            sin(dLng / 2) * sin(dLng / 2)
        return (2 * r * atan2(sqrt(a), sqrt(1 - a))).toFloat()
    }

    companion object {
        // arming
        const val ARM_SPEED_MPS = 8f          // ~29 km/h — driving, not cycling
        const val ARM_DURATION_MS = 30_000L   // sustained driving before armed
        const val TWO_WHEELER_ARM_SPEED_MPS = 4.5f  // ~16 km/h — e-bike / moped
        const val TWO_WHEELER_ARM_DURATION_MS = 12_000L
        const val PARK_SPEED_MPS = 2f
        const val PARK_DURATION_MS = 60_000L
        const val MAX_SPEED_MPS = 53.6f       // ~120 mph — faster than that isn't driving

        // GPS quality / pre-impact noise
        const val MAX_ACCURACY_METERS = 50f
        const val PRE_IMPACT_NOISE_STD_MPS2 = 4.0f
        private const val PRE_IMPACT_BASELINE_SAMPLES = 60

        // impact
        const val IMPACT_G = 3.5f             // |a| >= 3.5g — well above potholes/curbs
        const val TWO_WHEELER_IMPACT_G = 2.5f
        const val FREEFALL_G = 0.4f           // brief weightlessness (tumble)
        const val DELTA_V_MIN_MPS = 5f        // ~18 km/h velocity drop across impact
        const val TWO_WHEELER_DELTA_V_MIN_MPS = 3f
        const val DELTA_V_DELAY_MS = 1_500L
        const val CONFIRM_WINDOW_MS = 10_000L

        // severity thresholds
        private const val SEVERE_IMPACT_G = 6.0f
        private const val MODERATE_IMPACT_G = 4.5f
        private const val SEVERE_DELTA_V_MPS = 14f
        private const val MODERATE_DELTA_V_MPS = 8f
        private const val SEVERE_SPEED_KMH = 100f
        private const val MODERATE_SPEED_KMH = 55f

        // stillness
        const val STILLNESS_WINDOW_MS = 6_000L
        const val STILLNESS_DRIFT_M = 25f

        // GPS-loss fallback: impact confirmed by accelerometer stillness when
        // no good location fix arrives after the impact
        const val ACCEL_STILL_BAND_G = 0.2f    // | |a| - 1g | below this = quiet
        const val ACCEL_FALLBACK_AFTER_MS = 4_000L
        const val ACCEL_STILL_MS = 2_500L

        // anti-coaster discriminators
        const val ROTATION_RAD_PER_S = 1.0f   // sustained |ω| above this = spinning
        const val ROTATION_SUSTAIN_MS = 3_000L
        const val ALTITUDE_SWING_M = 12f      // barometer swing across confirm window

        const val GRAVITY = 9.81f
    }
}
