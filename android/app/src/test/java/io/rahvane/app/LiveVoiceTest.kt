package io.rahvane.app

import org.junit.Assert.*
import org.junit.Test

class LiveVoiceTest {
    private val a = Coordinate(36.84, 54.43)
    private val corner = Coordinate(36.842, 54.43)
    private val b = Coordinate(36.842, 54.433)
    private val route = Route("valhalla_offline", 490.0, 60.0, listOf(a, corner, b), listOf(
        Maneuver("depart", null, a, 222.0, "", null, 0),
        Maneuver("turn", "right", corner, 268.0, "", null, 1),
        Maneuver("arrive", null, b, 0.0, "", null, 2),
    ))

    private fun state(t: Long, along: Double, path: Route = route) = NavigationSnapshot(
        phase = NavigationPhase.RUNNING, route = path, status = RouteStatus.NEAR_ROUTE,
        progress = ProgressEstimate(along, 490.0 - along, 30.0, null, null),
        heading = 0.0, roadContextChecked = true, fixElapsedMs = t, fixAccuracyM = 5.0,
    )

    @Test fun requiresConsistentMovingEvidenceAndDoesNotRepeat() {
        val guide = LiveVoiceGuide()
        assertNull(guide.next(state(1000, 110.0), 1000))
        val cue = requireNotNull(guide.next(state(4000, 130.0), 4000))
        assertTrue(cue.text.contains("راست"))
        assertTrue(guide.current(cue, state(5000, 140.0), 5000))
        assertNull(guide.next(state(5000, 140.0), 5000))
        assertFalse(guide.current(cue, state(6000, 215.0), 6000))
        assertFalse(guide.current(cue, state(6000, 140.0).copy(status = RouteStatus.UNCERTAIN), 6000))
        assertFalse(guide.current(cue, state(6000, 140.0).copy(phase = NavigationPhase.PAUSED), 6000))
        assertFalse(guide.current(cue, state(5000, 140.0), 12000))
    }

    @Test fun geometryConflictAndMissingRoadContextNeverSpeakTurns() {
        val bad = route.copy(maneuvers = route.maneuvers.map {
            if (it.kind == "turn") it.copy(modifier = "left") else it
        })
        val guide = LiveVoiceGuide()
        assertNull(guide.next(state(1000, 110.0, bad), 1000))
        assertNull(guide.next(state(4000, 130.0, bad), 4000))
        assertNull(guide.next(state(5000, 110.0).copy(roadContextChecked = false), 5000))
        assertNull(guide.next(state(8000, 130.0).copy(roadContextChecked = false), 8000))
        assertNull(guide.next(state(9000, 110.0).copy(heading = 180.0), 9000))
        assertNull(guide.next(state(12000, 130.0).copy(heading = 180.0), 12000))
    }

    @Test fun retiredRouteAndRerouteCancelQueuedTurns() {
        val guide = LiveVoiceGuide()
        guide.next(state(1000, 110.0), 1000)
        val cue = requireNotNull(guide.next(state(4000, 130.0), 4000))
        val computing = state(5000, 130.0).copy(rerouting = true, progress = null)
        assertFalse(guide.current(cue, computing, 5000))
        val notice = requireNotNull(guide.next(computing, 5000))
        assertTrue(notice.text.contains("محاسبه"))
        assertNull(guide.next(computing, 5000))
        assertFalse(guide.current(notice, state(6000, 140.0), 6000))
        assertFalse(guide.current(cue, state(6000, 140.0, route.copy()), 6000))
    }

    @Test fun uncertaintyAndInsufficientMovementResetEvidence() {
        val guide = LiveVoiceGuide()
        assertNull(guide.next(state(1000,110.0),1000))
        assertNull(guide.next(state(3000,112.0),3000))
        assertNull(guide.next(state(5000,130.0).copy(progress = null),5000))
        assertNull(guide.next(state(7000,140.0),7000))
        assertNotNull(guide.next(state(9000,155.0),9000))
    }

    @Test fun unsupportedRoundaboutIsNotSilentlySkipped() {
        val path = route.copy(maneuvers = route.maneuvers.map {
            if (it.kind == "turn") it.copy(kind = "roundabout", modifier = null, exitNumber = 2) else it
        })
        val guide = LiveVoiceGuide()
        assertNull(guide.next(state(1000,110.0,path),1000))
        assertNull(guide.next(state(4000,130.0,path),4000))
    }
}
