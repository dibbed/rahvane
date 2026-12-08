package io.rahvane.app

import org.junit.Assert.*
import org.junit.Test

class GpsIntelligenceTest {
    private val a = Coordinate(36.84, 54.43)
    private val b = Coordinate(36.85, 54.43)
    private val route = Route("valhalla_offline", 1100.0, 120.0, listOf(a, b))
    private fun fix(lat: Double, time: Long, lon: Double = a.lon, accuracy: Double = 8.0) =
        GpsFix(Coordinate(lat, lon), accuracy, time)

    @Test fun stationaryJitterIsSmoothedWithoutInventingHeading() {
        val track = GpsTrack()
        assertNull(track.accept(fix(36.845, 1000), 1000)!!.heading)
        val raw = fix(36.84504, 3000)
        val result = requireNotNull(track.accept(raw, 3000))
        assertNull(result.heading)
        assertTrue(separation(result.position, raw.point) > 0)
        assertTrue(separation(result.position, raw.point) <= raw.accuracyM)
        assertEquals(raw, result.raw)
        assertNull(track.accept(raw, 3000))
        assertNull(track.accept(fix(36.90, 4000), 4000))
        assertNull(track.accept(fix(36.845, 5000, accuracy = 80.0), 5000))
    }

    @Test fun headingRequiresMotionAboveUncertaintyAndRejectsOppositeProgress() {
        val track = GpsTrack()
        track.accept(fix(36.846, 1000), 1000)
        val north = requireNotNull(track.accept(fix(36.8464, 4000), 4000))
        assertTrue(headingDifference(north.heading!!, 0.0) < 1)
        assertNotNull(RouteProgress(route).estimate(north.raw, 4000, RouteStatus.NEAR_ROUTE, north))
        val south = requireNotNull(track.accept(fix(36.8460, 7000), 7000))
        assertTrue(headingDifference(south.heading!!, 180.0) < 1)
        assertNull(RouteProgress(route).estimate(south.raw, 7000, RouteStatus.NEAR_ROUTE, south))
        track.reset()
        assertNull(track.accept(fix(36.847, 20000), 20000)!!.heading)
    }

    @Test fun nearbyParallelRoadSuppressesProgressButCrossingDoesNot() {
        val road = listOf(Coordinate(36.84, 54.4302), Coordinate(36.85, 54.4302))
        val parallel = RoadAmbiguityIndex.build(listOf(road))
        val crossing = RoadAmbiguityIndex.build(listOf(listOf(
            Coordinate(36.845, 54.429), Coordinate(36.845, 54.431))))
        val sample = fix(36.845, 1000, 54.43010, 12.0)
        val progress = RouteProgress(route)
        assertNotNull(progress.estimate(sample, 1000, RouteStatus.NEAR_ROUTE, roads = crossing))
        assertNull(progress.estimate(sample, 1000, RouteStatus.NEAR_ROUTE, roads = parallel))
    }

    @Test fun qualifiedSegmentTimesReplaceUniformEtaAndBadTotalsFallBack() {
        val middle = Coordinate(36.845, 54.43)
        val steps = listOf(
            Maneuver("depart", null, a, 550.0, "", null, 0, 100.0),
            Maneuver("turn", "left", middle, 550.0, "", null, 1, 20.0),
            Maneuver("arrive", null, b, 0.0, "", null, 2, 0.0),
        )
        val timed = route.copy(geometry = listOf(a, middle, b), maneuvers = steps)
        val sample = fix(36.845, 1000)
        val result = requireNotNull(RouteProgress(timed).estimate(sample, 1000, RouteStatus.NEAR_ROUTE))
        assertTrue(result.segmentBased)
        assertEquals(20.0, result.remainingSeconds, 0.1)
        assertNull(result.nextStep) // Native instructions remain pre-departure only.
        val bad = timed.copy(maneuvers = steps.map { it.copy(durationSeconds = 1.0) })
        val fallback = requireNotNull(RouteProgress(bad).estimate(sample, 1000, RouteStatus.NEAR_ROUTE))
        assertFalse(fallback.segmentBased)
        assertEquals(60.0, fallback.remainingSeconds, 0.1)
    }

    @Test fun sessionDoesNotRetainStaleHeadingOrProgressDuringSignalLoss() {
        val session = NavigationSession()
        session.start(route, 1000, false)
        session.update(fix(36.845, 2000), 2000)
        session.update(fix(36.8454, 5000), 5000)
        assertNotNull(session.snapshot.progress)
        assertNotNull(session.snapshot.heading)
        session.invalidate()
        assertNull(session.snapshot.heading)
        assertNull(session.snapshot.progress)
        session.update(fix(36.846, 18000), 18000)
        assertNull(session.snapshot.heading)
    }
}
