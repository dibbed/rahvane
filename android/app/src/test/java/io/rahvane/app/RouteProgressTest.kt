package io.rahvane.app

import org.junit.Assert.*
import org.junit.Test

class RouteProgressTest {
    private val a = Coordinate(36.84, 54.43)
    private val b = Coordinate(36.843, 54.43)
    private val c = Coordinate(36.846, 54.43)
    private val steps = listOf(
        Maneuver("depart", null, a, 333.0, "", null, 0),
        Maneuver("turn", "right", b, 333.0, "", null, 1),
        Maneuver("arrive", null, c, 0.0, "", null, 2)
    )

    private fun fix(lat: Double, time: Long, lon: Double = 54.43) =
        GpsFix(Coordinate(lat, lon), 5.0, time)

    @Test fun requiresForwardMovementAndReportsNextAnchoredStep() {
        val tracker = RouteProgress(listOf(a, b, c), steps)
        assertNull(tracker.update(fix(36.8401, 1000), 1000, RouteStatus.NEAR_ROUTE))
        val cue = tracker.update(fix(36.8403, 3000), 3000, RouteStatus.NEAR_ROUTE)
        assertEquals(1, cue?.index)
        assertTrue(cue!!.remainingM in 290.0..310.0)
    }

    @Test fun pausesWhenLocationIsUncertainOrAroundATurn() {
        val tracker = RouteProgress(listOf(a, b, c), steps)
        tracker.update(fix(36.8425, 1000), 1000, RouteStatus.NEAR_ROUTE)
        assertNull(tracker.update(fix(36.84295, 4000), 4000, RouteStatus.NEAR_ROUTE))
        assertNull(tracker.update(fix(36.8434, 6000), 6000, RouteStatus.UNCERTAIN))
        assertNull(tracker.update(fix(36.8435, 8000), 8000, RouteStatus.NEAR_ROUTE))
    }

    @Test fun loopWithAmbiguousPositionDoesNotProduceCue() {
        val loop = listOf(a, b, c, b, a)
        val anchors = listOf(steps[0], steps[1], steps[2].copy(kind = "turn"),
            steps[1].copy(shapeIndex = 3), steps[0].copy(kind = "arrive", shapeIndex = 4))
        val tracker = RouteProgress(loop, anchors)
        tracker.update(fix(36.841, 1000), 1000, RouteStatus.NEAR_ROUTE)
        assertNull(tracker.update(fix(36.8413, 3000), 3000, RouteStatus.NEAR_ROUTE))
    }

    @Test fun missingOrInconsistentAnchorsDisableProgress() {
        val tracker = RouteProgress(listOf(a, b, c), steps.map { it.copy(shapeIndex = null) })
        tracker.update(fix(36.8401, 1000), 1000, RouteStatus.NEAR_ROUTE)
        assertNull(tracker.update(fix(36.8403, 3000), 3000, RouteStatus.NEAR_ROUTE))
        val wrong = RouteProgress(listOf(a, b, c), steps.map { it.copy(shapeIndex = 1) })
        wrong.update(fix(36.8401, 1000), 1000, RouteStatus.NEAR_ROUTE)
        assertNull(wrong.update(fix(36.8403, 3000), 3000, RouteStatus.NEAR_ROUTE))
    }

    @Test fun backwardsMovementDoesNotAdvanceInstructions() {
        val tracker = RouteProgress(listOf(a, b, c), steps)
        tracker.update(fix(36.841, 1000), 1000, RouteStatus.NEAR_ROUTE)
        assertNotNull(tracker.update(fix(36.8413, 3000), 3000, RouteStatus.NEAR_ROUTE))
        assertNull(tracker.update(fix(36.841, 5000), 5000, RouteStatus.NEAR_ROUTE))
    }

    @Test fun crossingHidesCueUntilForwardEvidenceReturns() {
        val shape = listOf(
            Coordinate(36.840, 54.428), Coordinate(36.840, 54.432),
            Coordinate(36.842, 54.430), Coordinate(36.838, 54.430)
        )
        val anchors = listOf(
            steps[0].copy(location = shape[0]),
            steps[1].copy(location = shape[1]),
            steps[2].copy(location = shape[3], shapeIndex = 3)
        )
        val tracker = RouteProgress(shape, anchors)

        fun at(lon: Double, time: Long) =
            tracker.update(fix(36.840, time, lon), time, RouteStatus.NEAR_ROUTE)

        assertNull(at(54.4285, 1_000))
        assertEquals(1, at(54.4289, 3_000)?.index)
        // The crossing has two nearby projections at very different route distances.
        assertNull(at(54.4300, 7_000))
        assertNull(at(54.4307, 10_000))
        val recovered = at(54.4312, 12_000)
        assertEquals(1, recovered?.index)
        assertTrue(recovered!!.remainingM in 65.0..80.0)
    }
}
