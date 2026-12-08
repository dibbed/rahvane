package io.rahvane.app

import org.json.JSONObject
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/** A bounded, undirected road-line index. It can veto ambiguous route estimates, not prove a street. */
internal class RoadAmbiguityIndex private constructor(
    private val cells: Map<Pair<Int, Int>, List<Segment>>,
) {
    private data class Segment(val a: Coordinate, val b: Coordinate, val heading: Double)

    companion object {
        private const val CELL = 0.002
        private fun cell(value: Double) = floor(value / CELL).toInt()

        fun fromMap(map: RoadMap): RoadAmbiguityIndex {
            val features = JSONObject(map.geojson).getJSONArray("features")
            val lines = (0 until features.length()).asSequence().map { i ->
                val points = features.getJSONObject(i).getJSONObject("geometry").getJSONArray("coordinates")
                (0 until points.length()).map { j ->
                    val pair = points.getJSONArray(j)
                    Coordinate(pair.getDouble(1), pair.getDouble(0))
                }
            }
            return build(lines.asIterable())
        }

        fun build(lines: Iterable<List<Coordinate>>): RoadAmbiguityIndex {
            val grid = mutableMapOf<Pair<Int, Int>, MutableList<Segment>>()
            var segments = 0
            var entries = 0
            for (line in lines) for (i in 0 until line.lastIndex) {
                val a = line[i]
                val b = line[i + 1]
                if (separation(a, b) < 2) continue
                require(a.lat in -70.0..70.0 && b.lat in -70.0..70.0)
                val west = cell(minOf(a.lon, b.lon))
                val east = cell(maxOf(a.lon, b.lon))
                val south = cell(minOf(a.lat, b.lat))
                val north = cell(maxOf(a.lat, b.lat))
                require(east - west <= 20 && north - south <= 20)
                require(++segments <= 60_000)
                val segment = Segment(a, b, bearing(a, b))
                for (x in west..east) for (y in south..north) {
                    require(++entries <= 200_000)
                    grid.getOrPut(x to y) { mutableListOf() }.add(segment)
                }
            }
            require(segments > 0)
            return RoadAmbiguityIndex(grid)
        }
    }

    fun competingRoad(fix: GpsFix, routePoint: Coordinate, routeHeading: Double): Boolean {
        val x = cell(fix.point.lon)
        val y = cell(fix.point.lat)
        // At supported latitudes adjacent cells cover the 38 m maximum query radius.
        for (i in x - 1..x + 1) for (j in y - 1..y + 1) {
            for (segment in cells[i to j].orEmpty()) {
                val angle = headingDifference(segment.heading, routeHeading)
                if (min(angle, 180 - angle) > 25) continue
                val projection = projectSegment(fix.point, segment.a, segment.b)
                if (projection.distanceM > fix.accuracyM + 8) continue
                val other = interpolate(segment.a, segment.b, projection.fraction)
                // Nearby distinct parallel geometry is enough to withhold, not to choose that road.
                val lateral = separation(other, routePoint) *
                    sin(Math.toRadians(headingDifference(bearing(routePoint, other), routeHeading)))
                if (lateral >= 10) return true
            }
        }
        return false
    }
}
