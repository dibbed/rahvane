package io.rahvane.app

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RoadCacheTest {
    @get:Rule val folder = TemporaryFolder()

    private val map = """{"type":"FeatureCollection","features":[
        {"type":"Feature","properties":{},"geometry":{"type":"LineString",
         "coordinates":[[54.43,36.84],[54.44,36.85]]}}]}""".trimIndent()

    @Test fun persistsMapAcrossInstancesAndDeletesIt() {
        val cache = RoadCache(folder.root)
        assertNull(cache.read())
        cache.save(parseRoadMap(map))
        val reopened = RoadCache(folder.root).read()!!
        assertEquals(54.43, reopened.west, 0.00001)
        assertEquals(36.85, reopened.north, 0.00001)
        assertEquals(map, reopened.geojson)
        cache.delete()
        assertNull(cache.read())
    }

    @Test fun rejectsWrongGeometryAndOutOfRangeCoordinates() {
        for (invalid in listOf(map.replace("LineString", "Point"),
            map.replace("54.43", "190"), map.replace("36.84", "91"),
            map.replace("54.43", "true"), map.replace("[54.43,36.84],", ""))) {
            assertThrows(IllegalArgumentException::class.java) { parseRoadMap(invalid) }
        }
    }

    @Test fun rejectsOversizedCacheWithoutReadingIt() {
        val file = folder.root.resolve("roads.geojson")
        java.io.RandomAccessFile(file, "rw").use { it.setLength(8_000_001) }
        assertThrows(IllegalArgumentException::class.java) { RoadCache(folder.root).read() }
    }
}
