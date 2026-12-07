package io.rahvane.app

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaceCacheTest {
    @get:Rule val folder = TemporaryFolder()

    private val fixture = """{"source":"openstreetmap","places":[
        {"name":"کوچه ۱۶","aliases":[],"kind":"road","point":{"lat":36.84,"lon":54.43}},
        {"name":"کوچه ۱۶/۱","aliases":[],"kind":"road","point":{"lat":36.84,"lon":54.44}},
        {"name":"پارک شهر","aliases":["City Park"],"kind":"point","point":{"lat":36.85,"lon":54.44}},
        {"name":"پارک شهر","aliases":[],"kind":"point","point":{"lat":36.841,"lon":54.43}},
        {"name":"پارک شهر جدید","aliases":[],"kind":"point","point":{"lat":36.8401,"lon":54.43}}
    ]}"""

    @Test fun normalizedSearchKeepsCompoundNumbersDistinct() {
        val index = parsePlaceIndex(fixture)
        assertEquals(listOf("کوچه ۱۶"), index.search("كوچه ١٦").map { it.name })
        assertEquals(listOf("کوچه ۱۶/۱"), index.search("کوچه ۱۶ / ۱").map { it.name })
        assertEquals("پارک شهر", index.search("CITY park").single().name)
    }

    @Test fun explicitProximityOnlyBreaksNameQualityTies() {
        val index = parsePlaceIndex(fixture)
        val results = index.search("پارك شهر", Coordinate(36.84, 54.43))
        assertEquals(listOf(36.841, 36.85, 36.8401), results.map { it.point.lat })
    }

    @Test fun persistsReopensAndDeletesTheIndex() {
        val cache = PlaceCache(folder.root)
        assertNull(cache.read())
        assertEquals(5, cache.save(fixture))
        assertEquals("پارک شهر", PlaceCache(folder.root).read()!!.search("City Park").single().name)
        cache.delete()
        assertNull(cache.read())
    }

    @Test fun rejectsInvalidUpdatesWithoutReplacingValidData() {
        val cache = PlaceCache(folder.root)
        cache.save(fixture)
        for (invalid in listOf(
            fixture.replace("openstreetmap", "unknown"),
            fixture.replace("36.84,", "91,"),
            fixture.replace("54.43}", "\"54.43\"}"),
            fixture.replace("\"kind\":\"road\"", "\"kind\":\"other\"")
        )) {
            assertThrows(IllegalArgumentException::class.java) { cache.save(invalid) }
        }
        assertEquals("کوچه ۱۶", cache.read()!!.search("کوچه ۱۶").single().name)
    }

    @Test fun recordedAddressesRequireExactAliases() {
        val text = """{"source":"openstreetmap","places":[
            {"name":"خیابان ۱ پلاک ۱۲","aliases":["خیابان ۱ ۱۲"],"kind":"address","point":{"lat":36.84,"lon":54.43}},
            {"name":"خیابان ۱ پلاک ۱","aliases":["خیابان ۱ ۱"],"kind":"address","point":{"lat":36.84,"lon":54.44}}
        ]}"""
        val index = parsePlaceIndex(text)
        assertEquals("خیابان ۱ پلاک ۱", index.search("خيابان ١ پلاک ١").single().name)
        assertTrue(index.search("خیابان ۱").isEmpty())
    }
}
