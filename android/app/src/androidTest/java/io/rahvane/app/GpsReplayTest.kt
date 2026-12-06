package io.rahvane.app

import android.os.SystemClock
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GpsReplayTest {
    @get:Rule val rule = createComposeRule()

    @Test fun ambiguousParallelFixDoesNotRerouteButSustainedDepartureDoes() {
        // A synthetic monitoring line near Monaco. The departure point and destination
        // are public points already covered by the loopback Valhalla fixture.
        val expected = Route("fixture", 700.0, 60.0, listOf(
            Coordinate(43.735, 7.4234), Coordinate(43.741, 7.4234)
        ))
        val parallel = Coordinate(43.738293, 7.42395)
        val departure = Coordinate(43.738293, 7.424532)
        val destination = Coordinate(43.731715, 7.414668)
        val fix = mutableStateOf<GpsFix?>(null)
        val reroute = AtomicReference<Pair<Plan, Coordinate>?>(null)

        rule.setContent {
            MaterialTheme {
                LiveRoutePanel(
                    route = expected, fix = fix.value, destination = destination,
                    base = "http://10.0.2.2:8000", token = "android-ci", penalty = 0,
                    gpsMessage = "", onMarker = {},
                    onReroute = { plan, origin -> reroute.set(plan to origin) }, onStop = {}
                )
            }
        }

        fun emit(point: Coordinate) {
            rule.runOnIdle { fix.value = GpsFix(point, 8.0, SystemClock.elapsedRealtime()) }
        }

        fun assertStatus(text: String) {
            rule.onNodeWithTag("live-status").assertTextEquals(text)
        }

        emit(Coordinate(43.738293, 7.4234))
        assertStatus("موقعیت نزدیک مسیر است؛ تطبیق خیابان تأیید نشده.")
        rule.onNodeWithTag("auto-reroute").assertIsOff().performClick()
        rule.onNodeWithTag("auto-reroute").assertIsOn()
        SystemClock.sleep(1_200)
        emit(parallel)
        assertStatus("موقعیت نامطمئن یا در انتظار GPS")
        assertEquals(null, reroute.get())

        SystemClock.sleep(1_200)
        emit(departure)
        assertStatus("موقعیت نامطمئن یا در انتظار GPS")
        SystemClock.sleep(3_200)
        emit(departure)
        assertStatus("موقعیت نامطمئن یا در انتظار GPS")
        assertEquals(null, reroute.get())
        SystemClock.sleep(3_200)
        emit(departure)
        assertStatus("احتمال خروج از مسیر")

        rule.waitUntil(20_000) { reroute.get() != null }
        val (plan, rerouteOrigin) = requireNotNull(reroute.get())
        assertEquals(departure, rerouteOrigin)
        assertTrue(plan.routes.any { it.provider == "valhalla" && it.geometry.size >= 2 })
    }
}
