package dev.tvsopen.analytics

import org.junit.Assert.*
import org.junit.Test

class RouteTraceAndRideTest {

    @Test
    fun stationaryWaypointsDoNotDivideByZero() {
        val pts = listOf(
            RideWaypointEntity(1, 1L, 1000L, 12.9745, 77.5471, 0f),
            RideWaypointEntity(2, 1L, 4000L, 12.9745, 77.5471, 0f)
        )
        val norm = normalizeWaypoints(pts, 300f, 200f, 20f)
        assertEquals(2, norm.size)
        assertFalse(norm[0].x.isNaN())
        assertFalse(norm[0].y.isNaN())
        assertEquals(150f, norm[0].x, 0.1f)
        assertEquals(100f, norm[0].y, 0.1f)
    }

    @Test
    fun rideTrackerLifecycleAndFuelCost() {
        val tracker = RideTrackerManager()
        assertNull(tracker.onTelemetryTick(true, 0f, 1000f, false, 48f, 0L))
        assertNull(tracker.activeRideStartMs)

        assertNull(tracker.onTelemetryTick(true, 25f, 1000f, false, 48f, 1_000L))
        assertNotNull(tracker.activeRideStartMs)

        assertNull(tracker.onTelemetryTick(true, 40f, 1012f, false, 48f, 10_000L))

        val session = tracker.onTelemetryTick(false, 0f, 1012f, false, 48f, 11_000L)
        assertNotNull(session)
        assertEquals(12.0f, session!!.distanceKm, 0.01f)
        assertEquals(0.25f, session.estimatedFuelLiters, 0.01f)
        assertTrue(session.estimatedCostInr > 0f)
        assertTrue(session.ecoScore in 0..100)
    }
}
