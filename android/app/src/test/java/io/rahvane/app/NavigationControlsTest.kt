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
        val local = plan.copy(routes = listOf(route.copy(provider = "valhalla_offline")))
        fun request(error: Exception, allow: Boolean = true, penalty: Int = 0,
                    regions: List<OfflineRegion> = listOf(GORGAN), end: Coordinate = b): HybridResult =
            planWithFallback(allow, GORGAN, a, end, penalty, { regions },
                { throw error }, { local })

        assertEquals(GORGAN, request(ConnectException()).fallbackRegion)
        val online = planWithFallback(true, GORGAN, a, b, 0,
            { error("Offline packages must not be checked on online success") }, { plan },
            { error("Offline planner must not run on online success") })
        assertNull(online.fallbackRegion)
        assertSame(plan, online.plan)
        for (error in listOf(ApiFailure(401), ApiFailure(429), ApiFailure(503),
            SSLHandshakeException("fixture"), IllegalArgumentException("fixture"),
            java.util.concurrent.CancellationException())) {
            assertSame(error, runCatching { request(error) }.exceptionOrNull())
        }
        val tlsTimeout = java.net.SocketTimeoutException("fixture").apply {
            initCause(SSLHandshakeException("fixture"))
        }
        assertSame(tlsTimeout, runCatching { request(tlsTimeout) }.exceptionOrNull())
        val transport = ConnectException()
        assertSame(transport, runCatching { request(transport, allow = false) }.exceptionOrNull())
        assertSame(transport, runCatching { request(transport, penalty = 50) }.exceptionOrNull())
        assertSame(transport, runCatching { request(transport, regions = emptyList()) }.exceptionOrNull())
        assertSame(transport, runCatching { request(transport, end = Coordinate(35.0, 51.0)) }.exceptionOrNull())
    }

    @Test fun hybridFallbackSelectsOneInstalledRegionForBothEndpoints() {
        val other = GORGAN.copy(id = "other", directory = "other", west = 54.7, east = 55.0)
        val start = Coordinate(36.84, 54.8)
        val end = Coordinate(36.85, 54.9)
        val local = Plan(listOf(route.copy(provider = "valhalla_offline")), listOf(RankedRoute(0, 120.0)))
        var attempts = 0
        val error = ConnectException()
        val result = planWithFallback(true, GORGAN, start, end, 0, { listOf(GORGAN, other) },
            { throw error }, { region ->
                assertEquals(other, region)
                attempts++
                local
            })
        assertEquals(other, result.fallbackRegion)
        assertSame(local, result.plan)
        assertEquals(1, attempts)
        assertSame(error, runCatching {
            planWithFallback(true, GORGAN, a, end, 0, { listOf(GORGAN, other) },
                { throw error }, { error("Do not combine disconnected graphs") })
        }.exceptionOrNull())
    }

}
