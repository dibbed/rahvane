package io.rahvane.app

import org.json.JSONObject

internal fun inOfflineRegion(point: Coordinate) =
    GORGAN.contains(point)

internal fun decodeOfflineShape(encoded: String): List<Coordinate> {
    require(encoded.length in 2..2_000_000)
    var position = 0
    fun delta(): Long {
        var value = 0L
        var shift = 0
        while (true) {
            require(position < encoded.length && shift <= 30)
            val chunk = encoded[position++].code - 63
            require(chunk in 0..63)
            value = value or ((chunk and 31).toLong() shl shift)
            if (chunk < 32) return if (value and 1L != 0L) (value shr 1).inv() else value shr 1
            shift += 5
        }
    }
    var lat = 0L
    var lon = 0L
    val points = mutableListOf<Coordinate>()
    while (position < encoded.length) {
        require(points.size < 100_000)
        lat += delta()
        lon += delta()
        points += Coordinate(lat / 1e6, lon / 1e6)
    }
    require(points.size >= 2 && points.distinct().size >= 2)
    return points
}

internal fun offlinePlan(
    trip: JSONObject, origin: Coordinate, destination: Coordinate, region: OfflineRegion = GORGAN,
): Plan {
    require(region.contains(origin) && region.contains(destination) && origin != destination)
    val summary = trip.getJSONObject("summary")
    val distance = summary.getDouble("length") * 1000
    val time = summary.getDouble("time")
    require(distance.isFinite() && distance > 0 && time.isFinite() && time > 0 && time <= 604800)
    val legs = trip.getJSONArray("legs")
    require(legs.length() == 1)
    val points = decodeOfflineShape(legs.getJSONObject(0).getString("shape"))
    require(points.all { region.contains(it, interior = false) })
    require(separation(origin, points.first()) <= 100 && separation(destination, points.last()) <= 100)
    val maneuvers = parseOfflineManeuvers(legs.getJSONObject(0), points)
    val route = Route("valhalla_offline", distance, time, points, maneuvers)
    return Plan(listOf(route), listOf(RankedRoute(0, time)), "only_candidate")
}
