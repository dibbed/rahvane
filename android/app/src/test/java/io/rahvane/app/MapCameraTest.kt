package io.rahvane.app

import org.junit.Assert.*
import org.junit.Test

class MapCameraTest {
    @Test fun smallMapStillFitsLocalRoute() {
        val points = listOf(Coordinate(43.738293, 7.424532), Coordinate(43.731715, 7.414668))
        val camera = requireNotNull(routeCamera(points, 320f, 160f))
        assertTrue(camera.zoom in 12.0..15.0)
        assertEquals(7.4196, camera.center.lon, 0.00001)
        assertTrue(camera.center.lat in 43.731715..43.738293)
        assertNull(routeCamera(points, 80f, 160f))
    }

    @Test fun rejectsUnsupportedDatelineBounds() {
        assertNull(routeCamera(listOf(Coordinate(0.0, -179.0), Coordinate(0.0, 179.0)), 320f, 160f))
    }
}
