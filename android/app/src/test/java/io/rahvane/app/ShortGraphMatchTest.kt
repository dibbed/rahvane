package io.rahvane.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ShortGraphMatchTest {
    private val samples = listOf(36.84, 36.8402, 36.8404).mapIndexed { i, lat ->
        GpsFix(Coordinate(lat, 54.43), 8.0, 1000L + i * 3000L)
    }

    private fun response() = JSONObject("""{"units":"kilometers","alternate_paths":[],"edges":[{"id":42}],"matched_points":[
        {"type":"matched","lat":36.84,"lon":54.43,"edge_index":0,"distance_along_edge":0.1,"distance_from_trace_point":0},
        {"type":"matched","lat":36.8402,"lon":54.43,"edge_index":0,"distance_along_edge":0.5,"distance_from_trace_point":0},
        {"type":"matched","lat":36.8404,"lon":54.43,"edge_index":0,"distance_along_edge":0.9,"distance_from_trace_point":0}
    ]}""")

    @Test fun onlyBoundedShortTraceIsAccepted() {
        assertEquals(3, JSONObject(shortTraceRequest(samples)).getJSONArray("shape").length())
        assertThrows(IllegalArgumentException::class.java) { shortTraceRequest(List(9) { samples.first() }) }
        assertThrows(IllegalArgumentException::class.java) { shortTraceRequest(listOf(samples[0], samples[0], samples[2])) }
        assertThrows(IllegalArgumentException::class.java) {
            shortTraceRequest(samples.mapIndexed { i, fix -> fix.copy(point = Coordinate(36.84 + i * .01, 54.43)) })
        }
    }

    @Test fun rejectsAmbiguityDiscontinuityAndInvalidOffsets() {
        val valid = requireNotNull(parseShortGraphMatch(response().toString(), samples))
        assertEquals(3, valid.samples)
        assertEquals(0.0, valid.maxOffsetM, .01)
        val alternate = response().put("alternate_paths", org.json.JSONArray().put(JSONObject()))
        assertNull(parseShortGraphMatch(alternate.toString(), samples))
        val discontinuity = response()
        discontinuity.getJSONArray("matched_points").getJSONObject(1).put("begin_route_discontinuity", true)
        assertNull(parseShortGraphMatch(discontinuity.toString(), samples))
        val impossible = response()
        impossible.getJSONArray("matched_points").getJSONObject(1).put("edge_index", 999)
        assertNull(parseShortGraphMatch(impossible.toString(), samples))
        val reverse = response()
        reverse.getJSONArray("matched_points").getJSONObject(1).put("distance_along_edge", 0.01)
        assertNull(parseShortGraphMatch(reverse.toString(), samples))
    }
}
