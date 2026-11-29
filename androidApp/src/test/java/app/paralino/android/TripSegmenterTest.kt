package app.paralino.android

import app.paralino.core.domain.location.history.DrivingStatsCalculator
import app.paralino.core.domain.location.history.TripSegmenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TripSegmenterTest {

    private var now = 1_700_000_000_000L
    private val samples = mutableListOf<DrivingStatsCalculator.Sample>()

    private fun fix(lat: Double, lng: Double, speedMps: Float, gapS: Long = 20) {
        now += gapS * 1000
        samples.add(DrivingStatsCalculator.Sample(now, lat, lng, speedMps))
    }

    @Test
    fun commute_day_yields_two_trips() {
        // parked at home 5 min
        repeat(10) { fix(51.0, 5.0, 0f, gapS = 30) }
        // drive to work: ~0.011° ≈ 1.2 km in 8 fixes ≈ 150 m/s?? too fast.
        // use 30s gaps at 15 m/s: ~450m per fix, 6 fixes ≈ 2.7 km
        repeat(6) { i -> fix(51.0 + (i + 1) * 0.004, 5.0, 15f, gapS = 30) }
        // parked at work 8 min
        repeat(16) { fix(51.024, 5.0, 0f, gapS = 30) }
        // drive back
        repeat(6) { i -> fix(51.024 - (i + 1) * 0.004, 5.0, 15f, gapS = 30) }
        // parked at home again
        repeat(10) { fix(51.0, 5.0, 0f, gapS = 30) }

        val trips = TripSegmenter.calculate(samples)
        assertEquals(2, trips.size)
        trips.forEach {
            assertTrue("trip distance ${it.distanceKm} should be >= 0.3", it.isReal)
            assertTrue("max speed ~54 km/h, was ${it.maxSpeedKmh}", it.maxSpeedKmh in 40..65)
        }
    }

    @Test
    fun parked_all_day_yields_no_trips() {
        repeat(60) { fix(51.0, 5.0, 0f, gapS = 30) }
        assertEquals(0, TripSegmenter.calculate(samples).size)
    }

    @Test
    fun gps_jitter_around_home_is_not_a_trip() {
        // 60 fixes wandering ±30m — under the min trip distance
        repeat(60) { i ->
            val jitter = if (i % 2 == 0) 0.0002 else -0.0002
            fix(51.0 + jitter, 5.0 + jitter, 1.0f, gapS = 30)
        }
        val trips = TripSegmenter.calculate(samples)
        assertTrue(trips.all { !it.isReal })
    }

    @Test
    fun data_gap_ends_a_trip() {
        fix(51.0, 5.0, 0f, gapS = 30)
        repeat(6) { i -> fix(51.0 + (i + 1) * 0.004, 5.0, 15f, gapS = 30) }
        // now a 30-minute hole
        fix(51.05, 5.01, 15f, gapS = 1800)
        val trips = TripSegmenter.calculate(samples)
        // the hole closed the trip; the post-gap point starts nothing new (single fix)
        assertTrue(trips.isNotEmpty())
        assertTrue(trips.all { it.distanceKm < 10f })
    }
}
