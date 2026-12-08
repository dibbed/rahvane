package io.rahvane.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GuidanceTest {
    private fun payload(side: String = "right") = JSONObject("""
        {"routes":[{"provider":"valhalla","distance_m":1700,"duration_s":180,
        "geometry":[[54.43,36.84],[54.44,36.85]],"guidance":{
        "country":"IR","driving_side":"$side","steps":[
        {"kind":"depart","modifier":null,"location":[54.43,36.84],"distance_m":900,"duration_s":90,"road_name":"","exit_number":null},
        {"kind":"turn","modifier":"left","location":[54.435,36.845],"distance_m":800,"duration_s":90,"road_name":"خیابان جامی","exit_number":null},
        {"kind":"arrive","modifier":null,"location":[54.44,36.85],"distance_m":0,"duration_s":0,"road_name":"","exit_number":null}
        ]}}],"ranking":{"scores":[{"route_index":0,"cost_s":180}]}}
    """.trimIndent())

    @Test fun keepsQualifiedManeuverPreview() {
        val steps = parsePlan(payload()).routes.single().maneuvers
        assertEquals(3, steps.size)
        assertEquals(Coordinate(36.845, 54.435), steps[1].location)
        assertEquals("به چپ بپیچید", maneuverLabel(steps[1]))
        assertEquals("خیابان جامی", steps[1].roadName)
    }

    @Test fun wrongDrivingSideDoesNotInventInstructions() {
        assertTrue(parsePlan(payload("left")).routes.single().maneuvers.isEmpty())
    }

    @Test fun unknownTurnModifierHasNoDirection() {
        val maneuver = Maneuver("turn", "unknown", Coordinate(36.84, 54.43), 20.0, "", null)
        assertEquals("دستور این مرحله قابل نمایش نیست", maneuverLabel(maneuver))
    }

    @Test fun roundaboutExitComesFromEngine() {
        val maneuver = Maneuver("roundabout", null, Coordinate(36.84, 54.43), 20.0, "", 3)
        assertEquals("در میدان از خروجی 3 خارج شوید", maneuverLabel(maneuver))
    }
    @Test fun roadNameChangeIsNotATurn() {
        val step = Maneuver("new name", "left", Coordinate(36.84, 54.43), 20.0, "خیابان", null)
        assertEquals("نام معبر تغییر می‌کند", maneuverLabel(step))
        assertEquals("از میدان خارج شوید", maneuverLabel(step.copy(kind = "exit rotary")))
    }

    @Test fun speechPreviewOnlyUsesKnownManeuverLabels() {
        val step = parsePlan(payload()).routes.single().maneuvers[1]
        assertEquals(maneuverLabel(step), maneuverSpeechText(step))
        assertEquals(maneuverSpeechText(step), maneuverSpeechText(step.copy(roadName = "private road")))
        assertNull(maneuverSpeechText(step.copy(modifier = "unknown")))
    }

    @Test fun onlyInstalledOfflinePersianVoiceIsEligible() {
        assertTrue(isPreviewVoice("fa", false, false))
        assertFalse(isPreviewVoice("fa", true, false))
        assertFalse(isPreviewVoice("fa", false, true))
        assertFalse(isPreviewVoice("en", false, false))
    }

    private fun anchoredPayload(): JSONObject {
        val data = payload()
        val route = data.getJSONArray("routes").getJSONObject(0)
        route.put("geometry", org.json.JSONArray("[[54.43,36.84],[54.435,36.845],[54.44,36.85]]"))
        val steps = route.getJSONObject("guidance").getJSONArray("steps")
        for (i in 0 until steps.length()) steps.getJSONObject(i).put("shape_index", i)
        return data
    }

    @Test fun exactShapeAnchorsSurviveRouteParsing() {
        val steps = parsePlan(anchoredPayload()).routes.single().maneuvers
        assertEquals(listOf(0, 1, 2), steps.map { it.shapeIndex })
        assertEquals(90.0, steps[1].durationSeconds!!, 0.0)
    }

    @Test fun invalidOrPartialAnchorsAreDiscardedWithoutLosingPreview() {
        for (bad in listOf(JSONObject.NULL, -1, 0, 2, 1.5, 999, "1", true)) {
            val data = anchoredPayload()
            data.getJSONArray("routes").getJSONObject(0).getJSONObject("guidance")
                .getJSONArray("steps").getJSONObject(1).put("shape_index", bad)
            val steps = parsePlan(data).routes.single().maneuvers
            assertEquals(3, steps.size)
            assertTrue(steps.all { it.shapeIndex == null })
        }
        val data = anchoredPayload()
        data.getJSONArray("routes").getJSONObject(0).getJSONObject("guidance")
            .getJSONArray("steps").getJSONObject(1).put("location", org.json.JSONArray("[54.436,36.845]"))
        assertTrue(parsePlan(data).routes.single().maneuvers.all { it.shapeIndex == null })
    }
}
