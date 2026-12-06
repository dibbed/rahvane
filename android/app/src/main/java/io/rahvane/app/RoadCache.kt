package io.rahvane.app

import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.max
import kotlin.math.min

data class RoadMap(val geojson: String, val west: Double, val south: Double, val east: Double, val north: Double)

private const val MAX_ROAD_BYTES = 8_000_000

fun parseRoadMap(text: String): RoadMap {
    require(text.toByteArray(Charsets.UTF_8).size <= MAX_ROAD_BYTES)
    val data = JSONObject(text)
    require(data.getString("type") == "FeatureCollection")
    val rows = data.getJSONArray("features")
    require(rows.length() in 1..100_000)
    var west = 180.0
    var east = -180.0
    var south = 90.0
    var north = -90.0
    var vertices = 0
    for (i in 0 until rows.length()) {
        val feature = rows.getJSONObject(i)
        require(feature.getString("type") == "Feature")
        val geometry = feature.getJSONObject("geometry")
        require(geometry.getString("type") == "LineString")
        val line = geometry.getJSONArray("coordinates")
        require(line.length() >= 2 && line.length() <= 250_000 - vertices)
        vertices += line.length()
        for (j in 0 until line.length()) {
            val pair = line.getJSONArray(j)
            require(pair.length() == 2 && pair.get(0) is Number && pair.get(1) is Number)
            val point = Coordinate(pair.getDouble(1), pair.getDouble(0))
            west = min(west, point.lon)
            east = max(east, point.lon)
            south = min(south, point.lat)
            north = max(north, point.lat)
        }
    }
    return RoadMap(text, west, south, east, north)
}

class RoadCache(private val directory: File) {
    private val file = directory.resolve("roads.geojson")

    fun read(): RoadMap? {
        if (!file.exists()) return null
        require(file.length() <= MAX_ROAD_BYTES)
        return parseRoadMap(boundedRead(file.inputStream(), MAX_ROAD_BYTES))
    }

    fun save(map: RoadMap) {
        val checked = parseRoadMap(map.geojson)
        val temporary = File.createTempFile("roads-", ".tmp", directory)
        try {
            temporary.outputStream().use {
                it.write(checked.geojson.toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }

    fun delete() {
        Files.deleteIfExists(file.toPath())
    }
}
