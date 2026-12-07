package io.rahvane.app

import android.Manifest
import android.net.ConnectivityManager
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import com.valhalla.api.models.RouteRequest
import com.valhalla.api.models.RouteResponse
import com.valhalla.config.models.ValhallaConfig
import com.valhalla.valhalla.Valhalla
import com.valhalla.valhalla.ValhallaException
import com.valhalla.valhalla.ValhallaResponse
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineRoutingTest {
    @Test fun resolvesPublicMonacoRoutesWithNoActiveNetwork() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        fun requireOffline() {
            instrumentation.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.ACCESS_NETWORK_STATE)
            try {
                assertNull("Only an offline emulator can run this probe", connectivity.activeNetwork)
            } finally {
                instrumentation.uiAutomation.dropShellPermissionIdentity()
            }
        }

        requireOffline()
        val assets = instrumentation.context.assets
        val workspace = context.cacheDir.resolve("offline-probe").apply { mkdirs() }
        val tileDir = workspace.resolve("tiles")
        fun copyTiles(path: String, destination: File) {
            val children = requireNotNull(assets.list(path))
            if (children.isEmpty()) {
                check(path.endsWith(".gph")) { "Unexpected graph asset: $path" }
                destination.parentFile?.mkdirs()
                assets.open(path).use { input -> destination.outputStream().use { input.copyTo(it) } }
            } else {
                children.forEach { child -> copyTiles("$path/$child", destination.resolve(child)) }
            }
        }

        try {
            val copyStarted = SystemClock.elapsedRealtime()
            copyTiles("tiles", tileDir)
            val copyMs = SystemClock.elapsedRealtime() - copyStarted
            val tileBytes = tileDir.walkTopDown().filter(File::isFile).sumOf(File::length)
            assertTrue("The offline fixture must contain graph tiles", tileBytes > 0L)
            val configJson = JSONObject(assets.open("config.json").bufferedReader().use { it.readText() })
            configJson.getJSONObject("mjolnir").apply {
                put("tile_dir", tileDir.absolutePath)
                remove("tile_extract")
                remove("tile_url")
                remove("admin")
                remove("timezone")
                remove("traffic_extract")
            }

            val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
            val config = requireNotNull(moshi.adapter(ValhallaConfig::class.java).fromJson(configJson.toString()))
            val requestAdapter = moshi.adapter(RouteRequest::class.java)
            val responseAdapter = moshi.adapter(RouteResponse::class.java)
            val endpoints = listOf(
                "{\"lat\":43.738293,\"lon\":7.424532}" to "{\"lat\":43.731715,\"lon\":7.414668}",
                "{\"lat\":43.738293,\"lon\":7.424532}" to "{\"lat\":43.738264,\"lon\":7.419033}"
            )

            fun requireNoRoute(engine: Valhalla, request: RouteRequest, scenario: String) {
                try {
                    engine.route(request)
                    throw AssertionError("Unexpected route for $scenario")
                } catch (error: ValhallaException.Internal) {
                    Log.i("RahvaneOfflineProbe", "$scenario: ${error.message}")
                }
            }

            val outside = requireNotNull(requestAdapter.fromJson(
                """{"locations":[{"lat":43.738293,"lon":7.424532},{"lat":48.85837,"lon":2.29448}],"costing":"auto","units":"km"}"""
            ))
            val inside = requireNotNull(requestAdapter.fromJson(
                """{"locations":[${endpoints[0].first},${endpoints[0].second}],"costing":"auto","units":"km"}"""
            ))

            val openStarted = SystemClock.elapsedRealtime()
            Valhalla(context, config).use { engine ->
                val openMs = SystemClock.elapsedRealtime() - openStarted
                val routeTimesMs = mutableListOf<Long>()
                endpoints.forEach { (from, to) ->
                    val request = requireNotNull(requestAdapter.fromJson(
                        """{"locations":[${from},${to}],"costing":"auto","units":"km"}"""
                    ))
                    val routeStarted = SystemClock.elapsedRealtime()
                    val result = engine.route(request) as ValhallaResponse.Json
                    routeTimesMs += SystemClock.elapsedRealtime() - routeStarted
                    val trip = JSONObject(responseAdapter.toJson(result.jsonResponse)).getJSONObject("trip")
                    assertTrue(trip.getJSONObject("summary").getDouble("length") > 0.0)
                    assertTrue(trip.getJSONArray("legs").length() > 0)
                    assertTrue(trip.getJSONArray("legs").getJSONObject(0).getString("shape").isNotBlank())
                }
                requireOffline()
                requireNoRoute(engine, outside, "outside fixture")
                Log.i("RahvaneOfflineProbe", "tileBytes=$tileBytes copyMs=$copyMs openMs=$openMs routeMs=$routeTimesMs")
            }
            requireOffline()
            // Reopen the engine after replacing the graph with an empty directory.
            check(tileDir.deleteRecursively() && tileDir.mkdirs())
            Valhalla(context, config).use { engine -> requireNoRoute(engine, inside, "missing tiles") }
            requireOffline()
            Log.i("RahvaneOfflineProbe", "Two public routes calculated with networking disabled")
        } finally {
            workspace.deleteRecursively()
            context.filesDir.resolve("valhalla.json").delete()
        }
    }
}
