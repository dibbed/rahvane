package io.rahvane.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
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
        rule.onNodeWithTag("server").performScrollTo().performTextReplacement("http://127.0.0.1:1")
        rule.onNodeWithText("نمایش نقشه ذخیره‌شده").performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("نقشه ذخیره‌شده؛ احتمال قدیمی بودن").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("حذف نقشه ذخیره‌شده").performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("نقشه ذخیره‌شده حذف شد.").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("نمایش نقشه ذخیره‌شده").performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("نقشه ذخیره‌شده‌ای وجود ندارد.").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("server").performScrollTo().performTextReplacement("http://10.0.2.2:8000")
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
        if (BuildConfig.GPS_PREVIEW) {
            rule.onNodeWithTag("gps-preview").performScrollTo().assertExists()
        } else {
            rule.onNodeWithTag("gps-preview").assertDoesNotExist()
        }
        rule.onNodeWithText("زمان‌ها تخمینی هستند؛ ترافیک زنده و محدودیت معابر تأیید نشده‌اند.").assertExists()
    }
}
