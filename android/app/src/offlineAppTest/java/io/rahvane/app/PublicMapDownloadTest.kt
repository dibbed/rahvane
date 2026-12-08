package io.rahvane.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PublicMapDownloadTest {
    @Test fun downloadsPausesResumesAndRoutesWithPublicSignedPack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val first = boundedRead(instrumentation.context.assets.open("catalog.json"), MAX_CATALOG_BYTES)
        OfflinePlanner.importCatalog(context, first)
        val regions = OfflinePlanner.fetchCatalog(context,
            "https://github.com/dibbed/rahvane/releases/download/maps-catalog-v2/catalog.json")
        val version = regions.single { it.id == "aliabad-261205-68273764d6fd" }
        val planner = OfflinePlanner(context, version)
        try {
            planner.remove()
            planner.clearDownload()
            assertFalse(planner.available())
            val url = requireNotNull(planner.downloadUrl())
            var received = 0L
            val partial = planner.download(url, { received >= 8192 }, { received = it })
            assertFalse(partial.complete)
            assertFalse(planner.available())
            assertTrue(partial.bytes in 8192L until 406050L)
            var initial = -1L
            val complete = planner.download(url, { false }, {
                if (initial == -1L) initial = it
            })
            assertEquals(partial.bytes, initial)
            assertTrue(complete.complete)
            assertEquals(406050L, complete.bytes)
            assertTrue(planner.available())
            assertEquals(1, planner.plan(Coordinate(36.907, 54.881), Coordinate(36.912, 54.892)).routes.size)
            val rollback = runCatching { OfflinePlanner.importCatalog(context, first) }
            assertTrue(rollback.exceptionOrNull() is IllegalArgumentException)
        } finally {
            planner.clearDownload()
            planner.remove()
        }
        assertFalse(planner.available())
    }
}
