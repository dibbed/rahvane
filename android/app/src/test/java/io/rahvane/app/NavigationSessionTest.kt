package io.rahvane.app

import org.junit.Assert.*
import org.junit.Test

class NavigationSessionTest {
    private val a = Coordinate(36.84, 54.43)
    private val b = Coordinate(36.85, 54.43)
    private val route = Route("valhalla_offline", 1100.0, 120.0, listOf(a, b))
    private fun fix(lat: Double, time: Long, lon: Double = a.lon, accuracy: Double = 8.0) =
        GpsFix(Coordinate(lat, lon), accuracy, time)

    @Test fun pauseResumeAndEndDiscardOldEvidence() {
        val session = NavigationSession()
        session.start(route, 1000, false)
        session.update(fix(36.845, 2000), 2000)
        assertEquals(NavigationPhase.RUNNING, session.snapshot.phase)
        assertNotNull(session.snapshot.progress)
        session.pause()
        assertEquals(NavigationPhase.PAUSED, session.snapshot.phase)
        assertNull(session.snapshot.progress)
        session.update(fix(36.846, 3000), 3000)
        assertNull(session.snapshot.progress)
        assertFalse(session.resume(route.copy(), 4000))
        assertTrue(session.resume(route, 4000))
        session.update(fix(36.846, 3000), 4000)
        assertNull(session.snapshot.progress)
        session.update(fix(36.846, 5000), 5000)
        assertNotNull(session.snapshot.progress)
        session.stop()
        assertEquals(NavigationPhase.IDLE, session.snapshot.phase)
        assertNull(session.snapshot.route)
    }

    @Test fun probableArrivalNeedsFreshConsistentEvidenceAndDisablesTracking() {
        val session = NavigationSession()
        session.start(route, 1000, false)
        session.update(fix(36.8499, 2000), 2000)
        session.update(fix(36.8499, 5000), 5000)
        assertEquals(NavigationPhase.RUNNING, session.snapshot.phase)
        session.update(fix(36.8499, 8000), 8000)
        assertEquals(NavigationPhase.ARRIVED, session.snapshot.phase)
        assertNull(session.snapshot.progress)
        session.update(fix(36.84, 9000), 9000)
        assertEquals(NavigationPhase.ARRIVED, session.snapshot.phase)
    }

    @Test fun uncertainOrExpiredFixClearsArrivalEvidence() {
        val session = NavigationSession()
        session.start(route, 1000, false)
        session.update(fix(36.8499, 2000), 2000)
        session.update(fix(36.8499, 5000), 5000)
        session.invalidate()
        session.update(fix(36.8499, 8000), 8000)
        assertEquals(NavigationPhase.RUNNING, session.snapshot.phase)
        session.update(fix(36.8499, 11000, accuracy = 40.0), 11000)
        assertNull(session.snapshot.progress)
        session.update(fix(36.8499, 14000), 14000)
        assertEquals(NavigationPhase.RUNNING, session.snapshot.phase)
    }

    @Test fun rerouteIsBoundToCurrentSessionAndPauseDoesNotRearmIt() {
        val session = NavigationSession()
        session.start(route, 1000, true)
        for (t in listOf(2000L, 5000L, 8000L)) session.update(fix(36.845, t, 54.432), t)
        val pending = requireNotNull(session.snapshot.pending)
        assertSame(route, pending.first)
        session.pause()
        assertNull(session.snapshot.pending)
        assertTrue(session.resume(route, 9000))
        for (t in listOf(10000L, 13000L, 16000L)) session.update(fix(36.845, t, 54.432), t)
        assertNull(session.snapshot.pending)
        session.stop()
        session.start(route, 17000, true)
        for (t in listOf(18000L, 21000L, 24000L)) session.update(fix(36.845, t, 54.432), t)
        assertNotNull(session.snapshot.pending)
        session.invalidate()
        assertNull(session.snapshot.pending)
    }

    @Test fun arrivalAtLoopCrossingDoesNotGuess() {
        val loop = route.copy(geometry = listOf(a, b, Coordinate(36.85, 54.44), a))
        val session = NavigationSession()
        session.start(loop, 1000, false)
        for (t in listOf(2000L, 5000L, 8000L)) session.update(fix(a.lat, t), t)
        assertEquals(NavigationPhase.RUNNING, session.snapshot.phase)
        assertNull(session.snapshot.progress)
    }
}
