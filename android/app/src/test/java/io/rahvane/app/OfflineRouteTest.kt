package io.rahvane.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OfflineRouteTest {
    @Test fun decodesPolylineSixWithSignedDeltas() {
        assertEquals(
            listOf(Coordinate(38.5, -120.2), Coordinate(40.7, -120.95), Coordinate(43.252, -126.453)),
            decodeOfflineShape("_izlhA~rlgdF_{geC~ywl@_kwzCn`{nI"),
        )
    }

    @Test fun rejectsTruncatedOrTooShortShape() {
        assertThrows(IllegalArgumentException::class.java) { decodeOfflineShape("_") }
        assertThrows(IllegalArgumentException::class.java) { decodeOfflineShape("??") }
    }

    @Test fun restrictsOfflineEndpointsToGorganInterior() {
        assertTrue(inOfflineRegion(Coordinate(36.84, 54.43)))
        assertFalse(inOfflineRegion(Coordinate(35.6892, 51.389)))
        assertFalse(inOfflineRegion(Coordinate(36.75, 54.32)))
    }

    @Test fun parsesNativeResponseAsSingleUncalibratedRoute() {
        val trip = JSONObject("""{"summary":{"length":1.7,"time":180},
            "legs":[{"shape":"_y||eA_xp{fB??"}]}""")
        // Test a valid encoded public shape, rather than relying on a native library in JVM tests.
        trip.getJSONArray("legs").getJSONObject(0).put("shape", encodeFixture())
        val plan = offlinePlan(trip, Coordinate(36.84, 54.43), Coordinate(36.85, 54.44))
        assertEquals("valhalla_offline", plan.routes.single().provider)
        assertEquals(1700.0, plan.routes.single().distance, 0.001)
        assertEquals(180.0, plan.routes.single().duration, 0.001)
        assertTrue(plan.routes.single().maneuvers.isEmpty())
        assertEquals("only_candidate", plan.selectionReason)
    }

    private fun encodeFixture(): String {
        fun encode(value: Int): String {
            var n = if (value < 0) (value shl 1).inv() else value shl 1
            return buildString {
                while (n >= 32) {
                    append(((n and 31) or 32).plus(63).toChar())
                    n = n ushr 5
                }
                append((n + 63).toChar())
            }
        }
        return listOf(36840000, 54430000, 10000, 10000).joinToString("") { encode(it) }
    }
}
