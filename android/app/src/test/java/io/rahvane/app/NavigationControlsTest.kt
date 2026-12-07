package io.rahvane.app

import org.junit.Assert.*
import org.junit.Test
import java.net.ConnectException
import javax.net.ssl.SSLHandshakeException

class NavigationControlsTest {
    private val a = Coordinate(36.84, 54.43)
    private val b = Coordinate(36.85, 54.43)
    private val route = Route("valhalla", 1100.0, 120.0, listOf(a, b))
    private fun fix(lat: Double, lon: Double = a.lon, time: Long = 1000) =
        GpsFix(Coordinate(lat, lon), 8.0, time)

    @Test fun remainingDistanceAndTimeAreOnlyProportionalEstimates() {
        val progress = RouteProgress(route)
        val result = requireNotNull(progress.estimate(fix(36.845), 1000, RouteStatus.NEAR_ROUTE))
        assertEquals(550.0, result.remainingM, 1.0)
        assertEquals(60.0, result.remainingSeconds, 0.1)
        assertNull(progress.estimate(fix(36.845), 1000, RouteStatus.UNCERTAIN))
        assertNull(progress.estimate(fix(36.845), 12000, RouteStatus.NEAR_ROUTE))
    }

    @Test fun crossingRouteDoesNotGuessProgress() {
        val loop = route.copy(geometry = listOf(a, b, Coordinate(36.85, 54.44), b, a))
        assertNull(RouteProgress(loop).estimate(fix(36.845), 1000, RouteStatus.NEAR_ROUTE))
    }

    @Test fun nextStepIsBoundToRouteGeometry() {
        val turn = Maneuver("turn", "left", Coordinate(36.846, 54.43), 400.0, "", null)
        val guided = route.copy(maneuvers = listOf(
            Maneuver("depart", null, a, 660.0, "", null),
            turn,
            Maneuver("arrive", null, b, 0.0, "", null),
        ))
        val result = requireNotNull(RouteProgress(guided).estimate(fix(36.842), 1000, RouteStatus.NEAR_ROUTE))
        assertEquals(turn, result.nextStep)
        assertEquals(440.0, result.metresToNext!!, 1.0)
    }

    @Test fun rerouteRequiresConsentFreshnessAndForegroundAndFiresOnce() {
        val sample = fix(36.845)
        val gate = OneShotRerouteGate(true)
        assertFalse(gate.accept(RouteStatus.UNCERTAIN, sample, 1000, true))
        assertFalse(gate.accept(RouteStatus.OFF_ROUTE, sample, 1000, false))
        assertFalse(gate.accept(RouteStatus.OFF_ROUTE, sample, 12000, true))
        assertTrue(gate.accept(RouteStatus.OFF_ROUTE, sample, 1000, true))
        assertFalse(gate.accept(RouteStatus.OFF_ROUTE, sample, 1000, true))
        assertFalse(OneShotRerouteGate(false).accept(RouteStatus.OFF_ROUTE, sample, 1000, true))
        assertEquals(5000L, gpsIntervalMs(true))
        assertEquals(5f, gpsDistanceM(true), 0.0f)
    }

    @Test fun hybridFallbackNeverMasksAuthenticationOrTlsFailures() {
        val plan = Plan(listOf(route), listOf(RankedRoute(0, 120.0)))
        val local = { plan.copy(routes = listOf(route.copy(provider = "valhalla_offline"))) }
        assertTrue(planWithFallback(true, GORGAN, a, b, { throw ConnectException() }, local).usedFallback)
        assertFalse(planWithFallback(true, GORGAN, a, b, { plan }, local).usedFallback)
        assertThrows(ApiFailure::class.java) {
            planWithFallback(true, GORGAN, a, b, { throw ApiFailure(401) }, local)
        }
        assertThrows(SSLHandshakeException::class.java) {
            planWithFallback(true, GORGAN, a, b, { throw SSLHandshakeException("fixture") }, local)
        }
        assertThrows(ConnectException::class.java) {
            planWithFallback(false, GORGAN, a, b, { throw ConnectException() }, local)
        }
        assertThrows(ConnectException::class.java) {
            planWithFallback(true, GORGAN, a, Coordinate(35.0, 51.0), { throw ConnectException() }, local)
        }
    }
}
