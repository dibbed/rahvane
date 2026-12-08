package io.rahvane.app

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import org.maplibre.android.maps.MapView
import kotlin.math.abs
import androidx.test.platform.io.PlatformTestStorageRegistry
import androidx.compose.ui.test.*
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import org.junit.Rule
import org.junit.Test

@RunWith(AndroidJUnit4::class)
class PlannerTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun findMap(view: View): MapView? {
        if (view is MapView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            findMap(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun routeLineVisible(): Boolean {
        val bounds = rule.runOnIdle {
            val view = findMap(rule.activity.window.decorView) ?: error("MapView missing")
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
        }
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            ?: return false
        try {
            if (!bounds.intersect(0, 0, bitmap.width, bitmap.height)) return false
            var minX = bounds.right
            var minY = bounds.bottom
            var maxX = 0
            var maxY = 0
            var count = 0
            for (y in bounds.top until bounds.bottom) for (x in bounds.left until bounds.right) {
                val pixel = bitmap.getPixel(x, y)
                if (abs(Color.red(pixel) - 25) <= 18 && abs(Color.green(pixel) - 107) <= 18 &&
                    abs(Color.blue(pixel) - 80) <= 18) {
                    count++
                    minX = minOf(minX, x)
                    minY = minOf(minY, y)
                    maxX = maxOf(maxX, x)
                    maxY = maxOf(maxY, y)
                }
            }
            // A lone origin marker must not count as a visible route line.
            return count >= 150 && maxX - minX + maxY - minY >= 50
        } finally { bitmap.recycle() }
    }

    // A CI emulator's background launcher can show an ANR over an otherwise rendered route.
    // Recover only from that exact system dialog, not from Rahvane or any other app error.
    private fun dismissLauncherAnr(): Boolean {
        val root = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow ?: return false
        if (root.packageName?.toString() != "android") return false
        val title = root.findAccessibilityNodeInfosByText("Pixel Launcher").any {
            it.text?.toString() == "Pixel Launcher isn't responding"
        }
        if (!title) return false
        val button = root.findAccessibilityNodeInfosByText("Close app").firstOrNull {
            it.text?.toString() == "Close app" && it.packageName?.toString() == "android"
        } ?: return false
        capture("planner-launcher-anr.png")
        var target: AccessibilityNodeInfo? = button
        repeat(3) {
            val node = target ?: return false
            if (node.packageName?.toString() != "android") return false
            if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                android.util.Log.w("RahvaneTest", "Dismissed exact background Pixel Launcher ANR")
                return true
            }
            target = node.parent
        }
        return false
    }

    private fun capture(name: String) {
        rule.waitForIdle()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            ?: error("Emulator screenshot unavailable")
        try {
            PlatformTestStorageRegistry.getInstance().openOutputFile(name).use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            }
        } finally { bitmap.recycle() }
    }

    @Test fun liveRouteAndLocalMap() {
        // Loopback-only test server with real Monaco data; not a production credential.
        rule.waitUntil(30_000) { rule.onAllNodesWithTag("map-ready").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("token").assertDoesNotExist()
        rule.onNodeWithTag("origin").assertExists()
        rule.onNodeWithTag("plan-route").assertIsDisplayed()
        capture("planner-home.png")
        rule.onNodeWithTag("settings").performClick()
        rule.onNodeWithTag("token").performScrollTo().performTextReplacement("android-ci")
        rule.onNodeWithText("دریافت نقشه محلی").performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("معابر نقشه محلی").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("ذخیره نقشه برای مشاهده آفلاین").performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("نقشه در حافظه خصوصی برنامه ذخیره شد.").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("دریافت فهرست مکان‌های آفلاین").performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("فهرست مکان‌ها برای جستجوی آفلاین ذخیره شد.").fetchSemanticsNodes().isNotEmpty()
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
        rule.onNodeWithTag("settings").performClick()
        rule.onNodeWithTag("search-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("offline-search").performScrollTo().assertIsOn()
        rule.onNodeWithTag("query").performScrollTo().performTextReplacement("Monaco")
        rule.onNodeWithText("جستجو", substring = false).performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("موناکو", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("settings").performClick()
        rule.onNodeWithText("حذف فهرست مکان‌های آفلاین").performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("فهرست مکان‌های آفلاین حذف شد.").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("settings").performClick()
        rule.onNodeWithText("جستجو", substring = false).performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("فهرست مکان‌های آفلاین موجود نیست.").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("offline-search").performScrollTo().performClick().assertIsOff()
        rule.onNodeWithTag("settings").performClick()
        rule.onNodeWithTag("server").performScrollTo().performTextReplacement("http://10.0.2.2:8000")
        rule.onNodeWithTag("token").performScrollTo().performTextReplacement("android-ci")
        rule.onNodeWithText("دریافت نقشه محلی").performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("معابر نقشه محلی").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("settings").performClick()
        rule.onNodeWithTag("token").assertDoesNotExist()
        rule.onNodeWithTag("query").performScrollTo().performTextReplacement("Monaco")
        rule.onNodeWithText("جستجو", substring = false).performScrollTo().performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithText("موناکو", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("search-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("origin").performScrollTo().performTextReplacement("43.738293, 7.424532")
        rule.onNodeWithTag("destination").performScrollTo().performTextReplacement("43.731715, 7.414668")
        rule.onNodeWithTag("plan-route").performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodesWithTag("route-0").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("route-0").performScrollTo().assertIsSelected()
        try {
            var recoveredLauncher = false
            rule.waitUntil(20_000) {
                if (routeLineVisible()) true
                else {
                    if (!recoveredLauncher) recoveredLauncher = dismissLauncherAnr()
                    false
                }
            }
        } finally {
            capture("planner-route.png")
        }
        rule.onNodeWithTag("route-1").performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithTag("route-0").assertIsNotSelected()
        rule.onNodeWithTag("route-0").performScrollTo().performClick().assertIsSelected()
        if (BuildConfig.GPS_PREVIEW) {
            val preview = rule.onNodeWithTag("gps-preview")
            preview.performScrollTo().assertTextContains("شروع آزمایشی پایش محلی GPS")
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val automation = instrumentation.uiAutomation
            for (permission in listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) {
                automation.grantRuntimePermission(instrumentation.targetContext.packageName, permission)
            }
            preview.assertTextContains("شروع آزمایشی پایش محلی GPS")
            preview.performClick().assertTextContains("توقف پایش محلی GPS")
            rule.onNodeWithTag("gps-pause").performScrollTo().performClick()
            preview.performScrollTo().assertTextContains("ادامه پایش محلی GPS")
            rule.onNodeWithTag("route-progress").assertDoesNotExist()
            preview.performClick().assertTextContains("توقف پایش محلی GPS")
            val scenario = rule.activityRule.scenario
            scenario.moveToState(Lifecycle.State.STARTED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            preview.performScrollTo().assertTextContains("ادامه پایش محلی GPS")
            rule.onNodeWithTag("route-progress").assertDoesNotExist()
            rule.onNodeWithTag("gps-end").performScrollTo().performClick()
            preview.performScrollTo().assertTextContains("شروع آزمایشی پایش محلی GPS")
        } else {
            rule.onNodeWithTag("gps-preview").assertDoesNotExist()
        }
        rule.onNodeWithText("زمان‌ها تخمینی هستند؛ ترافیک زنده و محدودیت معابر تأیید نشده‌اند.").assertExists()
    }
}
