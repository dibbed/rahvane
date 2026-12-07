package io.rahvane.app

import org.junit.Assert.*
import org.junit.Test

class RouteMonitorTest {
    private val shape = listOf(Coordinate(36.84, 54.43), Coordinate(36.85, 54.43))
    private fun fix(lat: Double, lon: Double, seconds: Long, accuracy: Double = 8.0) =
        GpsFix(Coordinate(lat, lon), accuracy, seconds * 1000)

    @Test fun requiresSustainedDepartureBeforeRerouting() {
        val monitor = RouteMonitor(shape)
        assertEquals(RouteStatus.NEAR_ROUTE, monitor.update(fix(36.841, 54.43, 1), 1000))
        assertEquals(RouteStatus.UNCERTAIN, monitor.update(fix(36.841, 54.4315, 6), 6000))
        assertEquals(RouteStatus.UNCERTAIN, monitor.update(fix(36.842, 54.4315, 9), 9000))
        assertEquals(RouteStatus.OFF_ROUTE, monitor.update(fix(36.843, 54.4315, 12), 12000))
        assertEquals(RouteStatus.NEAR_ROUTE, monitor.update(fix(36.843, 54.43, 18), 18000))
    }

    @Test fun invalidSamplesBreakEvidence() {
        val monitor = RouteMonitor(shape)
        assertEquals(RouteStatus.UNCERTAIN, monitor.update(fix(36.841, 54.4315, 1), 1000))
        assertEquals(RouteStatus.UNCERTAIN, monitor.update(fix(36.841, 54.4315, 4, 80.0), 4000))
        assertEquals(RouteStatus.UNCERTAIN, monitor.update(fix(36.841, 54.4315, 7), 7000))
        assertEquals(RouteStatus.UNCERTAIN, monitor.update(fix(36.841, 54.4315, 10), 21000))
        assertEquals(RouteStatus.UNCERTAIN, monitor.update(fix(36.841, 54.4315, 22), 22000))
    }

    @Test fun rejectsDuplicateAndImplausibleSamples() {
        val monitor = RouteMonitor(shape)
        assertEquals(RouteStatus.NEAR_ROUTE, monitor.update(fix(36.841, 54.43, 1), 1000))
        assertEquals(RouteStatus.UNCERTAIN, monitor.update(fix(36.841, 54.43, 1), 1000))
        assertEquals(RouteStatus.UNCERTAIN, monitor.update(fix(36.90, 54.43, 2), 2000))
    }

    @Test fun segmentInteriorAndDatelineAreHandled() {
        assertTrue(distanceToRoute(Coordinate(36.845, 54.43), shape) < 1)
        assertTrue(distanceToRoute(Coordinate(0.0, 180.0),
            listOf(Coordinate(0.0, 179.99), Coordinate(0.0, -179.99))) < 1)
    }

    @Test fun poorAccuracyDoesNotMeanOffRoute() {
        val monitor = RouteMonitor(shape)
        for (t in listOf(1L, 4L, 7L, 10L)) {
            assertEquals(RouteStatus.UNCERTAIN, monitor.update(fix(36.84, 54.433, t, 40.0), t * 1000))
        }
    }

    @Test fun rerouteGateRequiresFreshEvidenceAndCooldown() {
        val gate = RerouteGate()
        val sample = fix(36.841, 54.4315, 20)
        assertFalse(gate.admit(RouteStatus.UNCERTAIN, sample, 20000))
        assertFalse(gate.admit(RouteStatus.OFF_ROUTE, sample, 31000))
        assertTrue(gate.admit(RouteStatus.OFF_ROUTE, sample, 20000))
        assertFalse(gate.admit(RouteStatus.OFF_ROUTE, fix(36.841, 54.4315, 30), 30000))
        assertTrue(gate.admit(RouteStatus.OFF_ROUTE, fix(36.841, 54.4315, 50), 50000))
    }

    @Test fun expiredPreviewClearsPartialDeviationEvidence() {
        val monitor = RouteMonitor(shape)
        fun outside(seconds: Long) = monitor.update(fix(36.842, 54.4315, seconds), seconds * 1000)
        assertEquals(RouteStatus.UNCERTAIN, outside(1))
        assertEquals(RouteStatus.UNCERTAIN, outside(4))
        monitor.resetEvidence()
        assertEquals(RouteStatus.UNCERTAIN, outside(7))
        assertEquals(RouteStatus.UNCERTAIN, outside(10))
        assertEquals(RouteStatus.OFF_ROUTE, outside(13))
    }

    @Test fun rejoiningClearsDepartureEvidenceBeforeAnotherAttempt() {
        val monitor = RouteMonitor(shape)
        val gate = RerouteGate()

        fun observe(lon: Double, seconds: Long): Pair<RouteStatus, Boolean> {
            val sample = fix(36.842, lon, seconds)
            val now = seconds * 1_000
            val status = monitor.update(sample, now)
            return status to gate.admit(status, sample, now)
        }

        assertEquals(RouteStatus.UNCERTAIN to false, observe(54.4315, 1))
        assertEquals(RouteStatus.UNCERTAIN to false, observe(54.4315, 4))
        assertEquals(RouteStatus.NEAR_ROUTE to false, observe(54.4300, 8))
        assertEquals(RouteStatus.UNCERTAIN to false, observe(54.4315, 12))
        assertEquals(RouteStatus.UNCERTAIN to false, observe(54.4315, 15))
        assertEquals(RouteStatus.OFF_ROUTE to true, observe(54.4315, 18))
    }

    @Test fun freshnessRejectsNonpositiveClocksAndZeroAccuracy() {
        assertFalse(freshFix(fix(36.84, 54.43, 0), 0))
        assertFalse(freshFix(fix(36.84, 54.43, -1), 0))
        assertFalse(freshFix(fix(36.84, 54.43, 1, 0.0), 1000))
        assertFalse(freshFix(GpsFix(Coordinate(36.84, 54.43), 8.0, Long.MIN_VALUE), Long.MAX_VALUE))
        assertTrue(freshFix(fix(36.84, 54.43, 1), 1000))
    }
}
