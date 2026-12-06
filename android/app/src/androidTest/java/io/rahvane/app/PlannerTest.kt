package io.rahvane.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.runner.RunWith
import org.junit.Rule
import org.junit.Test

@RunWith(AndroidJUnit4::class)
class PlannerTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun liveRouteAndLocalMap() {
        // Loopback-only test server with real Monaco data; not a production credential.
        rule.waitUntil(30_000) { rule.onAllNodesWithTag("map-ready").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("token").performScrollTo().performTextReplacement("android-ci")
        rule.onNodeWithText("دریافت نقشه محلی").performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("معابر نقشه محلی").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("ذخیره نقشه برای مشاهده آفلاین").performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("نقشه در حافظه خصوصی برنامه ذخیره شد.").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("token").performScrollTo().performTextReplacement("")
        rule.onNodeWithText("نمایش نقشه ذخیره‌شده").performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("نقشه ذخیره‌شده؛ احتمال قدیمی بودن").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("حذف نقشه ذخیره‌شده").performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("نقشه ذخیره‌شده حذف شد.").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("token").performScrollTo().performTextReplacement("android-ci")
        rule.onNodeWithTag("query").performScrollTo().performTextReplacement("Monaco")
        rule.onNodeWithText("جستجو", substring = false).performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("موناکو", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("origin").performScrollTo().performTextReplacement("43.738293, 7.424532")
        rule.onNodeWithTag("destination").performScrollTo().performTextReplacement("43.731715, 7.414668")
        rule.onNodeWithText("مقایسه مسیرها").performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithTag("route-0").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("route-0").performScrollTo().assertExists()
        rule.onNodeWithText("زمان‌ها تخمینی هستند؛ ترافیک زنده و محدودیت معابر تأیید نشده‌اند.").assertExists()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            instrumentation.targetContext.packageName, android.Manifest.permission.ACCESS_COARSE_LOCATION
        )
        instrumentation.uiAutomation.grantRuntimePermission(
            instrumentation.targetContext.packageName, android.Manifest.permission.ACCESS_FINE_LOCATION
        )
        rule.onNodeWithTag("start-monitoring").performScrollTo().performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("stop-monitoring").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("live-status").assertExists()
        rule.onNodeWithTag("stop-monitoring").performScrollTo().performClick()
        rule.onNodeWithTag("start-monitoring").assertExists()
        rule.onNodeWithTag("stop-monitoring").assertDoesNotExist()
    }
}
