package io.rahvane.app

import org.junit.Assert.*
import org.junit.Test

class SmartRerouteTest {
    private val a = Coordinate(36.84, 54.43)
    private val b = Coordinate(36.85, 54.43)
    private val old = Route("valhalla_offline", 1100.0, 120.0, listOf(a,b))
    private fun fix(t: Long, lon: Double = 54.432) = GpsFix(Coordinate(36.845, lon), 8.0, t)
    private fun departure(session: NavigationSession, t: Long) {
        for (offset in listOf(0L,3000L,6000L)) session.update(fix(t+offset), t+offset)
    }

    @Test fun replacesRouteWithoutStoppingSessionAndAllowsLaterDeparture() {
        val session = NavigationSession()
        session.start(old, 1000, true)
        departure(session, 2000)
        val pending = requireNotNull(session.snapshot.pending)
        val ticket = requireNotNull(session.beginReroute(pending, 8000))
        assertTrue(session.snapshot.rerouting)
        assertSame(old, session.snapshot.route)
        val next = Route("valhalla_offline", 800.0, 90.0, listOf(fix(8000).point,b))
        assertTrue(session.finishReroute(ticket, next, b, 9000))
        assertSame(next, session.snapshot.route)
        assertEquals(NavigationPhase.RUNNING, session.snapshot.phase)
        assertFalse(session.snapshot.rerouting)
        for (t in listOf(12000L,15000L,18000L,40000L,43000L,46000L)) {
            session.update(fix(t, 54.434), t)
        }
        assertNotNull(session.snapshot.pending)
    }

    @Test fun failedAndRetiredResultsPreserveOldRoute() {
        val session = NavigationSession()
        session.start(old, 1000, true)
        departure(session, 2000)
        val first = requireNotNull(session.beginReroute(requireNotNull(session.snapshot.pending), 8000))
        assertFalse(session.finishReroute(first, null, b, 9000))
        assertSame(old, session.snapshot.route)
        assertFalse(session.snapshot.rerouting)
        departure(session, 10000)
        assertNull(session.snapshot.pending)
        departure(session, 40000)
        val second = requireNotNull(session.beginReroute(requireNotNull(session.snapshot.pending), 46000))
        session.pause()
        assertFalse(session.finishReroute(second, old.copy(), b, 47000))
        assertSame(old, session.snapshot.route)
        assertEquals(NavigationPhase.PAUSED, session.snapshot.phase)
    }

    @Test fun returningToRouteOrStaleEvidenceInvalidatesReplacement() {
        val session = NavigationSession()
        session.start(old, 1000, true)
        departure(session, 2000)
        val ticket = requireNotNull(session.beginReroute(requireNotNull(session.snapshot.pending), 8000))
        session.update(fix(13000,54.43), 13000)
        assertFalse(session.finishReroute(ticket, old.copy(), b, 14000))
        assertSame(old,session.snapshot.route)
        assertFalse(session.snapshot.rerouting)
    }

    @Test fun retryBudgetAndBackoffAreBounded() {
        val gate = ReroutePolicy(true)
        assertTrue(gate.reserve(1000))
        gate.failed(2000)
        assertFalse(gate.reserve(31000))
        assertTrue(gate.reserve(32000))
        gate.failed(33000)
        assertFalse(gate.reserve(92000))
        assertTrue(gate.reserve(93000))
        gate.failed(94000)
        assertFalse(gate.reserve(213000))
        assertTrue(gate.reserve(214000))
        gate.succeeded(215000)
        assertTrue(gate.reserve(245000))
        gate.succeeded(246000)
        assertTrue(gate.reserve(276000))
        gate.succeeded(277000)
        assertFalse(gate.reserve(1000000))
        assertFalse(ReroutePolicy(false).reserve(1000))
    }

    @Test fun staleFixAndWrongDestinationCannotReplaceRoute() {
        val session = NavigationSession()
        session.start(old, 1000, true)
        departure(session, 2000)
        val first = requireNotNull(session.beginReroute(requireNotNull(session.snapshot.pending), 8000))
        val replacement = old.copy(geometry = listOf(fix(8000).point, b))
        assertFalse(session.finishReroute(first, replacement, b, 19000))
        assertSame(old, session.snapshot.route)
        departure(session, 50000)
        val second = requireNotNull(session.beginReroute(requireNotNull(session.snapshot.pending), 56000))
        val wrong = replacement.copy(geometry = listOf(fix(8000).point, Coordinate(36.85,54.44)))
        assertFalse(session.finishReroute(second, wrong, b, 57000))
        assertSame(old, session.snapshot.route)
    }
}
