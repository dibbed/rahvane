package io.rahvane.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RerouteReplayTest {
    @Test fun onlyConsentedSustainedDepartureRequestsARealRoute() {
        // Public Monaco fixture endpoints; the samples and monotonic clock are synthetic.
        val near = Coordinate(43.738293, 7.4234)
        val parallel = Coordinate(43.738293, 7.42395)
        val departure = Coordinate(43.738293, 7.424532)
        val destination = Coordinate(43.731715, 7.414668)
        val monitor = RouteMonitor(listOf(Coordinate(43.735, 7.4234), Coordinate(43.741, 7.4234)))
        val gate = RerouteGate()
        val api = RouteApi("http://10.0.2.2:8000", "android-ci", true)
        val attemptedOrigins = mutableListOf<Coordinate>()
        var allowed = false

        fun emit(point: Coordinate, seconds: Long, nowSeconds: Long = seconds): RouteStatus {
            val sample = GpsFix(point, 8.0, seconds * 1000)
            val now = nowSeconds * 1000
            val status = monitor.update(sample, now)
            if (allowed && gate.admit(status, sample, now)) {
                attemptedOrigins += point
                val result = api.plan(point, destination, 0)
                assertTrue(result.routes.any { it.provider == "valhalla" && it.geometry.size >= 2 })
            }
            return status
        }

        assertEquals(RouteStatus.NEAR_ROUTE, emit(near, 1))
        assertEquals(RouteStatus.UNCERTAIN, emit(parallel, 3))
        assertEquals(RouteStatus.UNCERTAIN, emit(departure, 5))
        assertEquals(RouteStatus.UNCERTAIN, emit(departure, 8))
        assertEquals(RouteStatus.OFF_ROUTE, emit(departure, 11))
        assertTrue("No routing request before opt-in", attemptedOrigins.isEmpty())

        assertEquals(RouteStatus.NEAR_ROUTE, emit(near, 14))
        allowed = true
        assertEquals(RouteStatus.UNCERTAIN, emit(parallel, 16))
        assertEquals(RouteStatus.UNCERTAIN, emit(departure, 18))
        assertEquals(RouteStatus.UNCERTAIN, emit(departure, 21))
        assertTrue("Ambiguity and early departure do not trigger", attemptedOrigins.isEmpty())
        assertEquals(RouteStatus.OFF_ROUTE, emit(departure, 24))
        assertEquals(RouteStatus.OFF_ROUTE, emit(departure, 27))
        assertEquals(RouteStatus.UNCERTAIN, emit(departure, 29, nowSeconds = 41))
        assertEquals("Stale fixes and the cooldown cannot fire another request", listOf(departure), attemptedOrigins)
    }
}
