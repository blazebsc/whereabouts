package app.paralino.android

import app.paralino.core.domain.location.history.DrivingStatsCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrivingStatsCalculatorTest {

    private var now = 1_700_000_000_000L

    private fun sample(lat: Double, lng: Double, speedMps: Float? = null): DrivingStatsCalculator.Sample {
        now += 30_000 // 30s between samples
        return DrivingStatsCalculator.Sample(now, lat, lng, speedMps)
    }

    @Test
    fun drive_away_and_back_gives_distance_and_speed() {
        // ~1.1 km drive north at ~13 m/s
        val samples = (0..10).map { i ->
            val s = sample(51.0 + i * 0.0001 * 10, 5.0, 13f)
            s
        } + (0..3).map { sample(51.0011, 5.0, 0f) } // parked
        val stats = DrivingStatsCalculator.calculate(samples)
        assertTrue("distance should be > 1 km, was ${stats.distanceKm}", stats.distanceKm > 1f)
        assertTrue("max speed should be ~47 km/h, was ${stats.maxSpeedKmh}", stats.maxSpeedKmh in 44..50)
        assertTrue("moving time > 4 min, was ${stats.movingMinutes}", stats.movingMinutes >= 4)
        assertTrue(stats.summaryText.contains("km"))
    }

    @Test
    fun sitting_at_home_gives_no_data() {
        val samples = (0..20).map { sample(51.0, 5.0, 0f) } // GPS jitter only, same spot
        val stats = DrivingStatsCalculator.calculate(samples)
        assertFalse(stats.hasData)
    }

    @Test
    fun hours_old_gap_is_not_bridged() {
        // two points an hour apart at the same place — no fake 4000 km segment
        val a = DrivingStatsCalculator.Sample(1_700_000_000_000L, 51.0, 5.0, 0f)
        val b = DrivingStatsCalculator.Sample(1_700_003_600_000L, 52.0, 6.0, 30f)
        val stats = DrivingStatsCalculator.calculate(listOf(a, b))
        assertEquals(0f, stats.distanceKm)
    }

    @Test
    fun single_point_gives_no_data() {
        val stats = DrivingStatsCalculator.calculate(listOf(sample(51.0, 5.0, 20f)))
        assertFalse(stats.hasData)
    }
}
