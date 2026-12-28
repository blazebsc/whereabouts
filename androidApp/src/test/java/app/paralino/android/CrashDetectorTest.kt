package app.paralino.android

import app.paralino.core.domain.safety.CrashDetector
import app.paralino.core.domain.safety.CrashSeverity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic driving scenarios for the crash state machine.
 * The roller-coaster case is the one the user explicitly cares about.
 */
class CrashDetectorTest {

    private var now = 0L
    private var escalatedCount = 0
    private val detector = CrashDetector { escalatedCount++ }

    private fun tick(ms: Long) { now += ms }
    private fun speed(mps: Float, lat: Double = 51.0, lng: Double = 5.0) =
        detector.onLocationSample(mps, lat, lng, now)

    private fun accel(g: Float) = detector.onAccelerometerSample(g * CrashDetector.GRAVITY, now)

    private fun driveAt(mps: Float, seconds: Int) {
        repeat(seconds * 2) {
            speed(mps)
            detector.onSpeedSample(mps)
            accel(1.0f) // steady 1g while cruising
            tick(500)
        }
    }

    /** walk-up: never reaches driving speed — must never arm */
    @Test
    fun phoneDropAtWalkingPace_neverArms() {
        repeat(120) { // 60s of walking
            speed(1.5f)
            accel(6.0f) // would be a huge impact if armed
            tick(500)
        }
        assertFalse(detector.isArmed)
        assertEquals(0, escalatedCount)
    }

    /** the flagship false-positive: high G oscillations at speed, sustained
     *  rotation, big altitude swings, and the ride keeps moving —
     *  no delta-v, no stillness, spinning + climbing the whole time */
    @Test
    fun rollerCoaster_doesNotEscalate() {
        driveAt(12f, 35) // arm: ~43 km/h sustained
        assertTrue(detector.isArmed)
        // 60s of coaster: violent G swings (0.2g..4g), spinning hard,
        // climbing/dropping 40m per cycle, while still moving 10-15 m/s
        var g = 1.0f
        var pressure = 101_325f
        repeat(120) {
            g = if (g > 2f) 0.3f else 3.8f // oscillate between near-freefall and 3.8g
            speed(if (g > 2f) 15f else 11f) // ride keeps moving
            accel(g)
            detector.onGyroscopeSample(2.5f, now) // sustained rotation — spinning
            pressure += if (it % 2 == 0) -160f else 160f // ±20m altitude swings
            detector.onPressureSample(pressure, now)
            // position keeps changing fast (ride travels ~10m/500ms)
            tick(500)
            detector.onLocationSample(
                speedMps = if (g > 2f) 15f else 11f,
                lat = 51.0 + (it * 0.0001), // ~10m per sample
                lng = 5.0,
                timeMs = now
            )
        }
        assertEquals(0, escalatedCount)
    }

    /** hard braking: delta-v happens but the car drives on — no stillness */
    @Test
    fun hardBraking_doesNotEscalate() {
        driveAt(14f, 35)
        assertTrue(detector.isArmed)
        // brake hard: 14 -> 3 m/s in 3s, with a jolt
        accel(4.0f); tick(200)
        detector.onSpeedSample(14f)
        speed(3f); tick(1000)
        speed(3f); tick(1000)
        // then keep driving for a while (position drifts fast)
        repeat(40) {
            speed(8f)
            tick(500)
            detector.onLocationSample(8f, 51.0 + (it * 0.0002), 5.0, now)
        }
        assertEquals(0, escalatedCount)
    }

    /** the real thing: impact, sharp velocity drop, then stillness */
    @Test
    fun realCrash_escalates() {
        driveAt(14f, 35) // ~50 km/h
        assertTrue(detector.isArmed)
        // wall: impact jolt
        accel(4.2f); tick(150)
        detector.onSpeedSample(14f)
        // speed collapses
        speed(2f); tick(1000)
        // car sits still (tiny drift) for the stillness window
        var i = 0
        while (!detector.hasEscalated && i < 60) {
            speed(0.5f)
            tick(500)
            detector.onLocationSample(0.5f, 51.0 + (i * 1e-7), 5.0, now) // centimeter drift
            i++
        }
        assertTrue(detector.hasEscalated)
        assertTrue(escalatedCount > 0)
    }

    /** impact at speed but the car keeps rolling (fender bender) — no stillness, no escalation */
    @Test
    fun impactWithoutStillness_doesNotEscalate() {
        driveAt(14f, 35)
        accel(4.5f); tick(150)
        detector.onSpeedSample(14f)
        speed(10f); tick(1000) // barely slowed
        repeat(40) {
            speed(10f)
            tick(500)
            detector.onLocationSample(10f, 51.0 + (it * 0.0002), 5.0, now)
        }
        assertEquals(0, escalatedCount)
    }

    /** GPS dies at impact (damaged phone/tunnel): accelerometer stillness escalates. */
    @Test
    fun realCrashWithGpsLoss_escalatesViaAccelerometerStillness() {
        driveAt(14f, 35)
        assertTrue(detector.isArmed)
        accel(4.2f) // impact while moving
        var i = 0
        while (!detector.hasEscalated && i < 200) {
            tick(50)
            accel(1.0f) // phone at rest after collision; no GPS samples arrive
            i++
        }
        assertTrue(detector.hasEscalated)
        assertTrue(escalatedCount > 0)
    }

    /** GPS keeps updating at speed after a pothole/bump: never escalates. */
    @Test
    fun potholeWithGpsStillDriving_doesNotEscalate() {
        driveAt(14f, 35)
        accel(4.2f)
        repeat(20) {
            tick(500)
            accel(1.0f)
            detector.onLocationSample(14f, 51.0 + it * 0.0002, 5.0, now)
        }
        assertFalse(detector.hasEscalated)
        assertEquals(0, escalatedCount)
    }

    /** Impact with GPS loss but car still moving/vibrating: rejected. */
    @Test
    fun gpsLossButVehicleStillVibrating_doesNotEscalate() {
        driveAt(14f, 35)
        accel(4.2f)
        var i = 0
        while (i < 160) {
            tick(50)
            accel(if (i % 2 == 0) 0.6f else 1.6f) // road/engine motion
            i++
        }
        assertFalse(detector.hasEscalated)
        assertEquals(0, escalatedCount)
    }

    /** Poor-accuracy fixes are ignored: never arm from junk. */
    @Test
    fun badAccuracyFixes_neverArm() {
        repeat(80) {
            detector.onSpeedSample(12f)
            detector.onLocationSample(12f, 51.0, 5.0, now, accuracyMeters = 120f)
            accel(1.0f)
            tick(500)
        }
        assertFalse(detector.isArmed)
        assertEquals(0, escalatedCount)
    }

    /** A bad post-impact fix must not cancel the accelerometer fallback. */
    @Test
    fun badAccuracyFixAfterImpact_doesNotCancelStillnessFallback() {
        driveAt(14f, 35)
        assertTrue(detector.isArmed)
        accel(4.5f)
        // garbage fix 1 degree away with poor accuracy would look like drift if trusted
        detector.onLocationSample(14f, 52.0, 6.0, now, accuracyMeters = 200f)
        var i = 0
        while (!detector.hasEscalated && i < 200) {
            tick(50)
            accel(1.0f)
            i++
        }
        assertTrue(detector.hasEscalated)
        assertEquals(1, escalatedCount)
    }

    @Test
    fun twoWheelerMode_armsAtLowerSpeedAndEscalates() {
        val bike = CrashDetector { escalatedCount++ }
        bike.twoWheelerMode = true
        var t = 0L
        repeat(30) { // 15s at ~21.6 km/h
            t += 500
            bike.onLocationSample(6f, 51.0, 5.0, t)
            bike.onAccelerometerSample(CrashDetector.GRAVITY, t)
        }
        assertTrue(bike.isArmed)
        bike.onAccelerometerSample(2.8f * CrashDetector.GRAVITY, t)
        var i = 0
        while (!bike.hasEscalated && i < 40) {
            t += 500
            bike.onLocationSample(0.5f, 51.0, 5.0, t)
            bike.onAccelerometerSample(CrashDetector.GRAVITY, t)
            i++
        }
        assertTrue(bike.hasEscalated)
        assertEquals(1, escalatedCount)
        org.junit.Assert.assertEquals(CrashSeverity.MINOR, bike.lastCrashSeverity)
    }

    @Test
    fun severeCrash_reportsSeverity() {
        driveAt(20f, 35) // ~72 km/h
        accel(6.5f)
        var i = 0
        while (!detector.hasEscalated && i < 40) {
            tick(500)
            speed(0.5f)
            accel(1.0f)
            i++
        }
        assertTrue(detector.hasEscalated)
        org.junit.Assert.assertEquals(CrashSeverity.SEVERE, detector.lastCrashSeverity)
    }

    @Test
    fun noisyPreImpactBaseline_rejectsImpactCandidate() {
        driveAt(14f, 35)
        assertTrue(detector.isArmed)
        // rattling / rough baseline well above 3.5g (alternating 0.5g and 2.5g)
        repeat(30) {
            tick(50)
            accel(if (it % 2 == 0) 0.5f else 2.5f)
        }
        // now a strong spike does not open an impact window
        accel(4.5f)
        repeat(40) {
            tick(500)
            speed(0.5f)
            accel(1.0f)
        }
        assertFalse(detector.hasEscalated)
        assertEquals(0, escalatedCount)
    }

    private fun assertEquals(expected: Int, actual: Int) =
        org.junit.Assert.assertEquals(expected, actual)
}
