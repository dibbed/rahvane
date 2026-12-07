package io.rahvane.app

import android.Manifest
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
        assertDisconnected()
        rule.onNodeWithTag("destination").performScrollTo().performTextReplacement("35.6892, 51.3890")
        rule.onNodeWithTag("plan-route").performClick()
        rule.onNodeWithText("نقطه خارج از محدوده آزمایشی گرگان است.").assertExists()
        rule.onNodeWithTag("route-0").assertDoesNotExist()
        rule.onNodeWithTag("search-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("query").performScrollTo().performTextReplacement("گرگان")
        rule.onNodeWithText("جستجو", substring = false).performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("گرگان", substring = true).fetchSemanticsNodes().size >= 3
        }
        // Verify a real result against the bundled index independently of the query field.
        val planner = OfflinePlanner(InstrumentationRegistry.getInstrumentation().targetContext)
        assertTrue(planner.search("گرگان", null).isNotEmpty())
        rule.onNodeWithTag("destination").performScrollTo().performTextReplacement("36.842, 54.435")
        rule.onNodeWithTag("plan-route").performClick()
        rule.waitUntil(45_000) {
            rule.onAllNodesWithTag("route-0").fetchSemanticsNodes().isNotEmpty()
        }
        assertDisconnected()
    }
}
