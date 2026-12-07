package io.rahvane.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OfflineGuidanceTest {
    private val points = listOf(Coordinate(36.84, 54.43), Coordinate(36.841, 54.43),
        Coordinate(36.842, 54.431))
    private fun leg() = JSONObject("""{"maneuvers":[
        {"type":1,"begin_shape_index":0,"end_shape_index":1,"length":0.1},
        {"type":15,"begin_shape_index":1,"end_shape_index":2,"length":0.2,"street_names":["خیابان"]},
        {"type":4,"begin_shape_index":2,"end_shape_index":2,"length":0}
    ]}""")

    @Test fun recognizesDeclaredTurnsAndBindsThemToGeometry() {
        val steps = parseOfflineManeuvers(leg(), points)
        assertEquals(3, steps.size)
        assertEquals(points[1], steps[1].location)
        assertEquals(1, steps[1].shapeIndex)
        assertEquals("به چپ بپیچید", maneuverSpeechText(steps[1]))
    }

    @Test fun invalidIndicesSuppressGuidanceButUnknownTypesDoNotInventDirection() {
        val invalid = leg()
        invalid.getJSONArray("maneuvers").getJSONObject(1).put("begin_shape_index", 0)
        assertTrue(parseOfflineManeuvers(invalid, points).isEmpty())
        val unknown = leg()
        unknown.getJSONArray("maneuvers").getJSONObject(1).put("type", 99)
        assertNull(maneuverSpeechText(parseOfflineManeuvers(unknown, points)[1]))
    }
}
