package io.rahvane.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RouteApiTest {
    @Test fun coordinatesAcceptPersianDigits() {
        assertEquals(Coordinate(36.84, 54.43), parseCoordinate("۳۶٫۸۴، ۵۴٫۴۳"))
        assertNull(parseCoordinate("91,54"))
        assertNull(parseCoordinate("NaN,54"))
        assertNull(parseCoordinate("36,54,1"))
    }

    @Test fun cleartextLimitedToDebugLoopback() {
        assertEquals("http://10.0.2.2:8000", validateOrigin("http://10.0.2.2:8000/", true))
        assertEquals("https://example.org", validateOrigin("https://example.org/", false))
        for (url in listOf("http://example.org", "https://user@example.org", "https://example.org/path",
            "https://example.org?token=x", "http://127.0.0.1:8000")) {
            assertThrows(IllegalArgumentException::class.java) { validateOrigin(url, false) }
        }
    }

    @Test fun readsRouteGeometryInLonLatOrder() {
        val plan = parsePlan(JSONObject("""
            {"routes":[{"provider":"valhalla","distance_m":1700,"duration_s":180,
            "geometry":[[54.43,36.84],[54.44,36.85]]}],
            "ranking":{"scores":[{"route_index":0,"cost_s":180}]}}
        """.trimIndent()))
        assertEquals(Coordinate(36.84, 54.43), plan.routes.single().geometry.first())
        assertEquals(0, plan.ranking.single().index)
    }

    @Test fun oversizedResponseRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            boundedRead("12345".byteInputStream(), 4)
        }
    }
}
