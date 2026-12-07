package io.rahvane.app

import android.Manifest
import android.graphics.Bitmap
import androidx.test.platform.io.PlatformTestStorageRegistry
import android.net.ConnectivityManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineAppTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun assertDisconnected() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val manager = instrumentation.targetContext.getSystemService(ConnectivityManager::class.java)
        instrumentation.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.ACCESS_NETWORK_STATE)
        try {
            assertNull(manager.activeNetwork)
        } finally {
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    private fun capture(name: String) {
        rule.waitForIdle()
        val image = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            ?: error("No emulator screenshot")
        try {
            PlatformTestStorageRegistry.getInstance().openOutputFile(name).use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { image.recycle() }
    }

    @Test fun importsAndRemovesTrustedRegionWithoutNetwork() {
        assertDisconnected()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val region = OfflinePlanner.regions(context).single { it.id == "gorgan-261205" }
        val planner = OfflinePlanner(context, region)
        val manifest = org.json.JSONObject(boundedRead(context.assets.open("${region.directory}/manifest.json"), 256_000))
        val names = manifest.getJSONObject("files").keys().asSequence().toList()
        val archive = java.io.File.createTempFile("map-test-", ".zip", context.cacheDir)
        try {
            java.util.zip.ZipOutputStream(archive.outputStream()).use { zip ->
                for (name in names) {
                    zip.putNextEntry(java.util.zip.ZipEntry(name))
                    context.assets.open("${region.directory}/$name").use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            planner.install(archive.inputStream())
            assertTrue(planner.installed())
            assertEquals(1, planner.plan(Coordinate(36.84, 54.43), Coordinate(36.85, 54.44)).routes.size)
            planner.remove()
            assertFalse(planner.installed())
            assertEquals(1, OfflinePlanner(context, region).plan(Coordinate(36.84, 54.43),
                Coordinate(36.85, 54.44)).routes.size)
            assertDisconnected()
        } finally {
            planner.remove()
            archive.delete()
        }
    }

    @Test fun signedPublicCatalogInstallsAnExternalVersionWithoutNetwork() {
        assertDisconnected()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val assets = instrumentation.context.assets
        val envelope = boundedRead(assets.open("catalog.json"), MAX_CATALOG_BYTES)
        val key = catalogKey(context.assets.open("map-catalog-public.der").use { it.readBytes() })
        val catalog = verifyMapCatalog(envelope, key)
        assertEquals(1L, catalog.sequence)
        val region = catalog.maps.single().region
        assertTrue(region.id.startsWith("gorgan-261205-"))
        val regions = OfflinePlanner.importCatalog(context, envelope)
        assertTrue(region in regions)
        assertTrue(region in OfflinePlanner.regions(context))
        val planner = OfflinePlanner(context, region)
        try {
            planner.remove()
            assertFalse(planner.available())
            planner.install(assets.open("signed-gorgan.zip"))
            assertTrue(planner.available())
            assertEquals(1, planner.plan(Coordinate(36.84, 54.43), Coordinate(36.85, 54.44)).routes.size)
            assertTrue(planner.search("گرگان", null).isNotEmpty())
            assertDisconnected()
        } finally {
            planner.remove()
        }
        assertFalse(planner.available())
    }

    @Test fun secondRegionRoutesWithoutNetwork() {
        assertDisconnected()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val regions = OfflinePlanner.regions(context)
        val region = regions.single { it.id == "aliabad-261205" }
        val origin = Coordinate(36.907, 54.881)
        val destination = Coordinate(36.912, 54.892)
        assertEquals(region, coveringRegion(regions, regions.first(), origin, destination))
        val planner = OfflinePlanner(context, region)
        val plan = planner.plan(origin, destination)
        assertEquals("valhalla_offline", plan.routes.single().provider)
        assertTrue(plan.routes.single().distance > 0)
        assertTrue(plan.routes.single().geometry.all { region.contains(it, interior = false) })
        planner.roads()
        assertDisconnected()
    }

    @Test fun replaysNativeRouteWithLocalGeometryAndTiming() {
        assertDisconnected()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val region = OfflinePlanner.regions(context).single { it.id == "gorgan-261205" }
        val planner = OfflinePlanner(context, region)
        val route = planner.plan(Coordinate(36.84, 54.43), Coordinate(36.85, 54.44)).routes.single()
        val index = RoadAmbiguityIndex.fromMap(planner.roads())
        assertTrue(route.maneuvers.any { it.durationSeconds != null && it.durationSeconds > 0 })
        val progress = RouteProgress(route)
        val estimates = route.geometry.mapIndexedNotNull { i, point ->
            val fix = GpsFix(point, 5.0, 1000L + i)
            progress.estimate(fix, fix.elapsedMs, RouteStatus.NEAR_ROUTE)
        }
        assertTrue(estimates.isNotEmpty())
        assertTrue(estimates.all { it.remainingSeconds in 0.0..route.duration + 0.001 })
        assertTrue(estimates.any { it.segmentBased })
        // Actual road linework is a veto, not an oracle for the road traveled.
        val checked = route.geometry.mapIndexedNotNull { i, point ->
            val fix = GpsFix(point, 5.0, 1000L + i)
            progress.estimate(fix, fix.elapsedMs, RouteStatus.NEAR_ROUTE, roads = index)
        }
        assertTrue(checked.isNotEmpty())
        assertTrue(checked.size <= estimates.size)
        assertDisconnected()
    }

    @Test fun qualifiesBoundedNativeGraphMatchWithoutNetwork() {
        assertDisconnected()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val region = OfflinePlanner.regions(context).single { it.id == "gorgan-261205" }
        val planner = OfflinePlanner(context, region)
        val route = planner.plan(Coordinate(36.84, 54.43), Coordinate(36.85, 54.44)).routes.single()
        // Public route geometry, not a recorded or injected GPS trace.
        val segment = route.geometry.zipWithNext().filter { (a, b) ->
            region.contains(a) && region.contains(b) && separation(a, b) >= 70
        }.maxByOrNull { (a, b) -> separation(a, b) }
        val (a, b) = requireNotNull(segment)
        val length = separation(a, b)
        val portion = minOf(.8, 100 / length)
        val samples = (0..4).map { i ->
            GpsFix(interpolate(a, b, .1 + portion * i / 4), 8.0, 1000L + i * 4000L)
        }
        val candidate = requireNotNull(planner.qualifyShortTrace(samples)) {
            "The pinned native graph must return an unambiguous bounded match for this fixture"
        }
        assertEquals(samples.size, candidate.samples)
        assertTrue(candidate.maxOffsetM <= 16)
        android.util.Log.i("RahvaneTest", "shortNativeMatch samples=${candidate.samples} maxOffsetM=${candidate.maxOffsetM}")
        assertDisconnected()
    }

    @Test fun reroutesAnActiveSessionUsingTheNativeGraphWithoutNetwork() {
        assertDisconnected()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val region = OfflinePlanner.regions(context).single { it.id == "gorgan-261205" }
        val planner = OfflinePlanner(context, region)
        val destination = Coordinate(36.85, 54.44)
        val old = planner.plan(Coordinate(36.84, 54.43), destination).routes.single()
        // Public graph fixture: sample a snapped point well away from the original route.
        val sample = planner.plan(Coordinate(36.85, 54.43), destination).routes.single().geometry.first()
        assertTrue(distanceToRoute(sample, old.geometry) > 100)
        val session = NavigationSession()
        session.start(old, 1000, true)
        for (t in listOf(2000L, 5000L, 8000L)) session.update(GpsFix(sample, 8.0, t), t)
        val ticket = requireNotNull(session.beginReroute(requireNotNull(session.snapshot.pending), 8000))
        val replacement = planner.plan(sample, destination).routes.single()
        assertTrue(session.finishReroute(ticket, replacement, destination, 9000))
        assertSame(replacement, session.snapshot.route)
        assertEquals(NavigationPhase.RUNNING, session.snapshot.phase)
        assertFalse(session.snapshot.rerouting)
        session.update(GpsFix(sample, 8.0, 10000), 10000)
        assertNotNull(session.snapshot.progress)
        android.util.Log.i("RahvaneTest", "nativeReroute oldM=${old.distance} newM=${replacement.distance}")
        assertDisconnected()
    }

    @Test fun plansAndSearchesOnPhoneWithoutServer() {
        assertTrue(BuildConfig.OFFLINE_ROUTING)
        assertDisconnected()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("نقشه آفلاین گرگان").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("token").assertDoesNotExist()
        rule.onNodeWithTag("plan-route").assertIsEnabled().performClick()
        rule.waitUntil(45_000) {
            rule.onAllNodesWithTag("route-0").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("route-0").assertIsSelected()
        capture("offline-route.png")
        assertDisconnected()
        rule.onNodeWithTag("destination").performScrollTo().performTextReplacement("35.6892, 51.3890")
        rule.onNodeWithTag("plan-route").performClick()
        rule.onNodeWithText("نقطه خارج از محدوده آزمایشی گرگان است.").assertExists()
        rule.onNodeWithTag("route-0").assertDoesNotExist()
        rule.onNodeWithTag("search-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("query").performScrollTo().performTextReplacement("گرگان")
        rule.onNodeWithText("جستجو", substring = false).performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodes(hasTestTag("place-result-0") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        // Verify a real result against the bundled index independently of the query field.
        val planner = OfflinePlanner(InstrumentationRegistry.getInstrumentation().targetContext)
        assertTrue(planner.search("گرگان", null).isNotEmpty())
        val native = planner.plan(Coordinate(36.84, 54.43), Coordinate(36.85, 54.44))
        assertTrue("Native maneuver data must survive serialization", native.routes.single().maneuvers.isNotEmpty())
        assertEquals("depart", native.routes.single().maneuvers.first().kind)
        assertEquals("arrive", native.routes.single().maneuvers.last().kind)
        rule.onNodeWithTag("destination").performScrollTo().assertIsEnabled().performTextReplacement("36.842, 54.435")
        rule.onNodeWithTag("plan-route").performClick()
        rule.waitUntil(45_000) {
            rule.onAllNodesWithTag("route-0").fetchSemanticsNodes().isNotEmpty()
        }
        assertDisconnected()
        rule.onNodeWithTag("favorites-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("favorite-name").performScrollTo().performTextReplacement("نقطه آزمایشی")
        rule.onNodeWithTag("favorite-save").performScrollTo().performClick()
        rule.waitUntil(20_000) {
            rule.onAllNodesWithTag("favorite-0").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("favorite-0").performScrollTo().performClick()
        val stored = FavoriteStore(InstrumentationRegistry.getInstrumentation().targetContext.filesDir).read()
        assertEquals("نقطه آزمایشی", stored.single().name)
        rule.onNodeWithTag("settings").performClick()
        rule.onNodeWithTag("region-gorgan-261205").performScrollTo().assertIsSelected()
        rule.onNodeWithTag("night-mode").performScrollTo().performClick()
        rule.onNodeWithTag("night-mode").assertIsOn()
        rule.onNodeWithTag("settings").performClick()
        rule.onNodeWithTag("plan-route").assertIsDisplayed()
        capture("offline-night.png")
        assertDisconnected()
    }
}
