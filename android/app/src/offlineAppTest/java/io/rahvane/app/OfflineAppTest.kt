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
