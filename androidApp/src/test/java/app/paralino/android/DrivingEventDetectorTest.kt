package app.paralino.android

import app.paralino.core.domain.location.history.DrivingEventDetector
import app.paralino.core.domain.location.history.DrivingEventType
import app.paralino.core.domain.location.history.DrivingStatsCalculator
import app.paralino.core.domain.location.history.TripSegmenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DrivingEventDetectorTest {

    private fun s(t: Long, lat: Double, lng: Double, speed: Float) =
        DrivingStatsCalculator.Sample(t, lat, lng, speed)

    @Test
    fun harshBrakingAndRapidAccelerationDetected() {
        val samples = listOf(
            s(0, 51.0, 5.0, 12f),
            s(1_000, 51.0001, 5.0, 12f),
            s(2_000, 51.0002, 5.0, 8f), // -4 m/s in 1s
            s(3_000, 51.0003, 5.0, 3f), // -5 m/s in 1s
            s(20_000, 51.0004, 5.0, 3f),
            s(21_000, 51.0005, 5.0, 7f), // +4 m/s in 1s
        )
        val events = DrivingEventDetector.detect(samples)
        assertEquals(1, events.count { it.type == DrivingEventType.HARSH_BRAKING })
        assertEquals(1, events.count { it.type == DrivingEventType.RAPID_ACCELERATION })
    }

    @Test
    fun sharpTurnDetected() {
        val samples = listOf(
            s(0, 51.0, 5.0, 10f),
            s(2_000, 51.0, 5.0004, 10f),      // ~28m east
            s(4_000, 51.0004, 5.0004, 10f),   // ~44m north (90° turn)
        )
        val events = DrivingEventDetector.detect(samples)
        assertEquals(1, events.count { it.type == DrivingEventType.SHARP_TURN })
    }

    @Test
    fun smoothDriveHasNoEvents() {
        val samples = listOf(
            s(0, 51.0, 5.0, 10f),
            s(1_000, 51.0001, 5.0, 10.5f),
            s(2_000, 51.0002, 5.0, 11f),
            s(3_000, 51.0003, 5.0, 10.5f),
        )
        assertTrue(DrivingEventDetector.detect(samples).isEmpty())
    }

    @Test
    fun dataGapIsIgnored() {
        val samples = listOf(
            s(0, 51.0, 5.0, 15f),
            s(60_000, 51.01, 5.0, 0f),
        )
        assertTrue(DrivingEventDetector.detect(samples).isEmpty())
    }

    @Test
    fun tripReportIncludesEvents() {
        val base = 1_700_000_000_000L
        val samples = mutableListOf<DrivingStatsCalculator.Sample>()
        // 5s moving at ~10 m/s (1s samples), then harsh braking, then parked 4 min
        var lat = 51.0
        for (i in 0..5) {
            val speed = if (i < 4) 10f else 3f
            samples.add(s(base + i * 1000L, lat, 5.0, speed))
            lat += 0.0009
        }
        for (i in 1..8) {
            samples.add(s(base + 6_000L + i * 30_000L, lat, 5.0, 0f))
        }
        val trips = TripSegmenter.calculate(samples)
        assertEquals(1, trips.size)
        val trip = trips.single()
        assertTrue("expected a harsh brake event, got ${trip.eventSummary}", trip.harshBraking >= 1)
        assertTrue(trip.avgSpeedKmh > 0)
    }
}
