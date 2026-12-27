package app.paralino.android.safety

import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.sqrt
import kotlin.math.atan2

/**
 * Crash detection state machine. Pure — feed it samples, it emits one verdict
 * per incident via [onSuspectedCrash].
 *
 * Designed against the false-positive patterns the major implementations
 * (Google Personal Safety, Apple crash detection) filter for:
 *
 *  - ARMED only while driving: sustained GPS speed above the arm threshold.
 *    A phone dropped at home or on stairs is never armed.
 *  - IMPACT: accelerometer magnitude leaving the normal driving band
 *    (far above 1g or in free-fall). A single sample never qualifies —
 *    confirmation needs velocity change + stillness.
 *  - DELTA-V: GPS speed must drop sharply across the impact. A roller
 *    coaster produces big G-forces but keeps moving fast afterwards —
 *    no velocity drop, no crash.
 *  - STILLNESS: after the impact the device must stay near-stationary.
 *    Coasters keep moving; hard braking keeps driving — both rejected.
 *  - HUMAN CONFIRMATION: the caller shows a countdown; escalation only
 *    happens if the user does not respond.
 *
 * Feed [onLocationSample] with GPS speed/position (20s poll cadence is fine)
 * and [onAccelerometerSample] with |a| including gravity (~9.81 at rest).
 * All thresholds live in [Companion] — tune with the tests.
 */
class CrashDetector(
    private val onSuspectedCrash: () -> Unit,
) {
    // arming
    private var drivingSince = 0L
    private var armed = false
    private var lastAbovePark = 0L

    // impact in progress
    private var impactAt = 0L
    private var impactLat = Double.NaN
    private var impactLng = Double.NaN
    private var speedBeforeImpact = 0f

    private var escalated = false

    /** Gyroscope |ω| in rad/s — sustained rotation during the confirm window rejects (coaster). */
    private var rotationActiveAt = 0L

    /** Pressure samples (Pa) across the confirm window — altitude swing rejects (coaster hills). */
    private var pressureAtImpact = Float.NaN

    /** Latest GPS timestamp (same clock domain as accelerometer samples). */
    private var lastLocationAt = 0L

    /** Start of the current quiet-accelerometer run while an impact is pending. */
    private var accelStillSince = 0L

    /** GPS speed + position sample. Drives arming, delta-v and stillness. */
    fun onLocationSample(speedMps: Float, lat: Double, lng: Double, timeMs: Long) {
        lastLocationAt = timeMs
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
                val deltaV = speedBeforeImpact - speedMps
                if (deltaV < DELTA_V_MIN_MPS) {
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
                escalated = true
                onSuspectedCrash()
            }
            return
        }

        // no impact pending: arming + drift bookkeeping
        if (speedMps >= PARK_SPEED_MPS) lastAbovePark = timeMs

        if (armed) {
            // disarm when clearly parked for a while
            if (speedMps < PARK_SPEED_MPS && timeMs - lastAbovePark > PARK_DURATION_MS) {
                disarm()
            }
            return
        }

        if (speedMps >= ARM_SPEED_MPS) {
            if (drivingSince == 0L) drivingSince = timeMs
            if (timeMs - drivingSince >= ARM_DURATION_MS) {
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
        if (kotlin.math.abs(altitudeDeltaM) > ALTITUDE_SWING_M) {
            resetImpact()
        }
    }

    /**
     * Accelerometer magnitude (m/s²) including gravity, ~20-50Hz.
     * A sample far outside the driving band opens an impact window;
     * [onLocationSample] then confirms or rejects it.
     */
    fun onAccelerometerSample(magnitude: Float, timeMs: Long) {
        if (escalated) return

        if (impactAt != 0L) {
            // GPS-loss fallback: a crash often kills the fix (damaged phone,
            // tunnel, dead GPS). If no location sample arrived after the
            // impact and the accelerometer settles at rest, escalate once the
            // stillness has lasted long enough.
            if (kotlin.math.abs(magnitude - GRAVITY) > ACCEL_STILL_BAND_G * GRAVITY) {
                accelStillSince = 0L
            } else if (accelStillSince == 0L) {
                accelStillSince = timeMs
            }
            if (lastLocationAt <= impactAt &&
                timeMs - impactAt >= ACCEL_FALLBACK_AFTER_MS &&
                accelStillSince != 0L && timeMs - accelStillSince >= ACCEL_STILL_MS) {
                escalated = true
                onSuspectedCrash()
            }
            return
        }

        if (!armed) return

        if (magnitude >= IMPACT_G * GRAVITY || magnitude <= FREEFALL_G * GRAVITY) {
            impactAt = timeMs
            speedBeforeImpact = lastSpeed
            impactLat = Double.NaN
            impactLng = Double.NaN
            pressureAtImpact = Float.NaN
            accelStillSince = 0L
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
        disarm()
    }

    val isArmed: Boolean get() = armed
    val hasEscalated: Boolean get() = escalated

    private var lastSpeed = 0f

    private fun resetImpact() {
        impactAt = 0L
        impactLat = Double.NaN
        impactLng = Double.NaN
        speedBeforeImpact = 0f
        pressureAtImpact = Float.NaN
        rotationActiveAt = 0L
        accelStillSince = 0L
    }

    private fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
        // haversine — pure math so the detector stays JVM-unit-testable
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2) * sin(dLng / 2)
        return (2 * r * atan2(sqrt(a), sqrt(1 - a))).toFloat()
    }

    companion object {
        // arming
        const val ARM_SPEED_MPS = 8f          // ~29 km/h — driving, not cycling
        const val ARM_DURATION_MS = 30_000L   // sustained driving before armed
        const val PARK_SPEED_MPS = 2f         // below this = not driving
        const val PARK_DURATION_MS = 60_000L
        const val MAX_SPEED_MPS = 53.6f       // ~120 mph — faster than that isn't driving

        // impact
        const val IMPACT_G = 3.5f             // |a| >= 3.5g — well above potholes/curbs
        const val FREEFALL_G = 0.4f           // brief weightlessness (tumble)
        const val DELTA_V_MIN_MPS = 5f        // ~18 km/h velocity drop across impact
        const val DELTA_V_DELAY_MS = 1_500L
        const val CONFIRM_WINDOW_MS = 10_000L

        // stillness
        const val STILLNESS_WINDOW_MS = 6_000L
        const val STILLNESS_DRIFT_M = 25f

        // GPS-loss fallback: impact confirmed by accelerometer stillness when
        // no location fix arrives after the impact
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
