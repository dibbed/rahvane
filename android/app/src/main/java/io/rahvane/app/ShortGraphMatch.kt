package io.rahvane.app

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max

internal data class ShortGraphMatch(val samples: Int, val maxOffsetM: Double)

internal fun shortTraceRequest(samples: List<GpsFix>): String {
    require(samples.size in 3..8)
    require(samples.all { it.accuracyM.isFinite() && it.accuracyM in 1.0..30.0 && it.elapsedMs > 0 })
    var total = 0.0
    for ((a, b) in samples.zipWithNext()) {
        val interval = b.elapsedMs - a.elapsedMs
        val metres = separation(a.point, b.point)
        require(interval in 1000..10_000 && metres >= 5 &&
            metres <= interval / 1000.0 * 55 + a.accuracyM + b.accuracyM)
        total += metres
    }
    require(total in 20.0..350.0 && samples.last().elapsedMs - samples.first().elapsedMs <= 60_000)
    val accuracy = samples.maxOf { it.accuracyM }
    return JSONObject().put("shape", JSONArray(samples.map { it.point.json() }))
        .put("costing", "auto").put("shape_match", "map_snap").put("units", "kilometers")
        .put("trace_options", JSONObject().put("gps_accuracy", accuracy)
            .put("search_radius", max(30.0, accuracy * 2)))
        .put("filters", JSONObject().put("action", "include").put("attributes", JSONArray(listOf(
            "edge.id", "matched.point", "matched.type", "matched.edge_index",
            "matched.distance_along_edge", "matched.distance_from_trace_point",
            "matched.begin_route_discontinuity", "matched.end_route_discontinuity",
        )))).toString()
}

internal fun parseShortGraphMatch(text: String, samples: List<GpsFix>): ShortGraphMatch? = runCatching {
    shortTraceRequest(samples)
    require(text.toByteArray(Charsets.UTF_8).size <= 512_000)
    val data = JSONObject(text)
    require(data.getString("units") == "kilometers")
    require(data.getJSONArray("alternate_paths").length() == 0)
    val edges = data.getJSONArray("edges")
    val matches = data.getJSONArray("matched_points")
    require(edges.length() in 1..128 && matches.length() == samples.size)
    var previousIndex = -1
    var previousFraction = 0.0
    var maxOffset = 0.0
    for ((i, sample) in samples.withIndex()) {
        val point = matches.getJSONObject(i)
        require(point.getString("type") == "matched")
        for (key in listOf("begin_route_discontinuity", "end_route_discontinuity")) {
            require(!point.has(key) || point.get(key) == false)
        }
        val index = point.get("edge_index")
        require(index is Number && index.toDouble() == index.toInt().toDouble() && index.toInt() in 0 until edges.length())
        val edgeIndex = index.toInt()
        val fraction = point.get("distance_along_edge")
        require(fraction is Number && fraction.toDouble().isFinite() && fraction.toDouble() in 0.0..1.0)
        require(edgeIndex > previousIndex || (edgeIndex == previousIndex && fraction.toDouble() >= previousFraction))
        previousIndex = edgeIndex
        previousFraction = fraction.toDouble()
        val edgeId = edges.getJSONObject(edgeIndex).get("id")
        require(edgeId is Number && edgeId.toString().matches(Regex("[0-9]{1,20}")))
        val lat = point.get("lat")
        val lon = point.get("lon")
        val distance = point.get("distance_from_trace_point")
        require(lat is Number && lon is Number && distance is Number && distance.toDouble().isFinite() &&
            distance.toDouble() in 0.0..60.0)
        val offset = separation(sample.point, Coordinate(lat.toDouble(), lon.toDouble()))
        require(offset <= max(15.0, 2 * sample.accuracyM) && abs(offset - distance.toDouble()) <= 2)
        maxOffset = max(maxOffset, offset)
    }
    ShortGraphMatch(samples.size, maxOffset)
}.getOrNull()
