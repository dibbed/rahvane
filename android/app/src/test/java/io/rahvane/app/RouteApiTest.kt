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

    private fun rankedPayload(): JSONObject {
        val route = JSONObject("""{"provider":"valhalla","distance_m":1700,"duration_s":180,
            "geometry":[[54.43,36.84],[54.44,36.85]]}""")
        val alternate = JSONObject(route.toString()).put("duration_s", 200)
        return JSONObject().put("routes", org.json.JSONArray(listOf(route, alternate)))
            .put("ranking", JSONObject("""{"scores":[
                {"route_index":0,"cost_s":180,"reported_eta_s":180,"distance_penalty_s":0},
                {"route_index":1,"cost_s":200,"reported_eta_s":200,"distance_penalty_s":0}],
                "selection":{"route_index":0,"runner_up_index":1,"cost_margin_s":20,"reason":"lowest_cost"}}"""))
    }

    @Test fun validatesRecommendationAgainstRankedCosts() {
        val payload = rankedPayload()
        assertEquals("lowest_cost", parsePlan(payload).selectionReason)
        payload.getJSONObject("ranking").getJSONObject("selection").put("route_index", 1)
        assertThrows(IllegalArgumentException::class.java) { parsePlan(payload) }
    }

    @Test fun rejectsUnsortedScoresEvenWithoutRecommendation() {
        val payload = rankedPayload()
        val ranking = payload.getJSONObject("ranking")
        val scores = ranking.getJSONArray("scores")
        ranking.remove("selection")
        ranking.put("scores", org.json.JSONArray(listOf(scores.get(1), scores.get(0))))
        assertThrows(IllegalArgumentException::class.java) { parsePlan(payload) }
    }

    @Test fun legacyServerDoesNotInventRecommendationReason() {
        val payload = rankedPayload()
        payload.getJSONObject("ranking").remove("selection")
        assertNull(parsePlan(payload).selectionReason)
    }

    @Test fun routeUnitsUsePersianDigits() {
        assertEquals("۳ دقیقه", formatEta(180.0))
        assertEquals("کمتر از یک دقیقه", formatEta(30.0))
        assertEquals("۱٫۷ کیلومتر", formatDistance(1700.0))
        assertEquals("۵۰۰ متر", formatDistance(500.0))
    }
}
