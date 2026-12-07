package io.rahvane.app

import org.junit.Assert.*
import org.junit.Test

class OfflineRegionTest {
    private val catalog = """{"schema":1,"regions":[{"id":"gorgan-261205","directory":"gorgan",
        "name":"گرگان","date":"2026-12-05","bounds":[54.32,36.75,54.55,36.93],
        "margin":0.01,"assetBytes":2000000}]}"""

    @Test fun catalogReportsBoundedRegionAndSize() {
        val region = parseRegions(catalog).single()
        assertTrue(region.contains(Coordinate(36.84, 54.43)))
        assertFalse(region.contains(Coordinate(36.75, 54.32)))
        assertTrue(region.contains(Coordinate(36.75, 54.32), interior = false))
        assertEquals(2_000_000L, region.assetBytes)
    }

    @Test fun rejectsTraversalAndDuplicateDirectories() {
        assertThrows(IllegalArgumentException::class.java) {
            parseRegions(catalog.replace("\"directory\":\"gorgan\"", "\"directory\":\"../gorgan\""))
        }
        val row = catalog.substringAfter("[{").substringBeforeLast("}]")
        assertThrows(IllegalArgumentException::class.java) {
            parseRegions("""{"schema":1,"regions":[{$row},{$row}]}""")
        }
    }
}
