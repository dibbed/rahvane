package io.rahvane.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfflinePackStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val files = mapOf("config.json" to "config", "roads.geojson" to "roads",
        "places.json" to "places", "tiles/0/001.gph" to "graph")
    private val region = GORGAN.copy(assetBytes = files.values.sumOf { it.length }.toLong())
    private val manifest = JSONObject().put("region", region.id).put("files", JSONObject(
        files.mapValues { (_, text) ->
            JSONObject().put("bytes", text.length).put("sha256",
                MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) })
        }
    )).toString()

    private fun archive(entries: Map<String, String> = files): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { zip ->
                for ((name, value) in entries) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(value.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()

    @Test fun importsTrustedArchiveAndRemovesOnlyLocalCopy() {
        val store = OfflinePackStore(folder.root, { Long.MAX_VALUE })
        val trust = TrustedPack.parse(region, manifest)
        assertFalse(store.installed(region))
        store.install(trust, ByteArrayInputStream(archive()))
        assertTrue(store.installed(region))
        assertEquals("graph", store.read(trust, "tiles/0/001.gph")!!.decodeToString())
        store.remove(region)
        assertFalse(store.installed(region))
        assertNull(store.read(trust, "tiles/0/001.gph"))
    }

    @Test fun rejectsTamperingAndPreservesPreviousCopy() {
        val store = OfflinePackStore(folder.root, { Long.MAX_VALUE })
        val trust = TrustedPack.parse(region, manifest)
        store.install(trust, ByteArrayInputStream(archive()))
        assertThrows(IllegalArgumentException::class.java) {
            store.install(trust, ByteArrayInputStream(archive(files + ("config.json" to "attack"))))
        }
        assertEquals("config", store.read(trust, "config.json")!!.decodeToString())
        store.remove(region)
        for (invalid in listOf(files - "places.json", files + ("../escape" to "x"),
            files + ("tiles/0/001.gph" to "bad"))) {
            assertThrows(IllegalArgumentException::class.java) {
                store.install(trust, ByteArrayInputStream(archive(invalid)))
            }
            assertFalse(store.installed(region))
        }
        assertFalse(folder.root.resolve("escape").exists())
    }

    @Test fun lowStorageFailsBeforeInstallation() {
        val store = OfflinePackStore(folder.root, { 0L })
        assertThrows(IllegalArgumentException::class.java) {
            store.install(TrustedPack.parse(region, manifest), ByteArrayInputStream(archive()))
        }
        assertFalse(store.installed(region))
    }

    @Test fun selectionPrefersExplicitCoverageThenNewest() {
        val a = Coordinate(36.84, 54.43)
        val b = Coordinate(36.85, 54.44)
        val newer = region.copy(id = "gorgan-next", date = "2026-12-06")
        assertEquals(region, coveringRegion(listOf(region, newer), region, a, b))
        assertEquals(newer, coveringRegion(listOf(region, newer), null, a, b))
        assertNull(coveringRegion(listOf(region), null, a, Coordinate(35.0, 51.0)))
    }
}
