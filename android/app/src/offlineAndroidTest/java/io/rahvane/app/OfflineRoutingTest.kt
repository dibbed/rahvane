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
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineRoutingTest {
    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

    private fun verifyGraph(tileDir: File, expected: JSONObject) {
        val digest = MessageDigest.getInstance("SHA-256")
        val tiles = tileDir.walkTopDown().filter(File::isFile)
            .map { it.relativeTo(tileDir).invariantSeparatorsPath to it }
            .sortedBy { it.first }.toList()
        assertEquals(expected.getInt("tileCount"), tiles.size)
        assertEquals(expected.getLong("tileBytes"), tiles.sumOf { it.second.length() })
        val buffer = ByteArray(64 * 1024)
        for ((relative, tile) in tiles) {
            val tileDigest = MessageDigest.getInstance("SHA-256")
            tile.inputStream().use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    tileDigest.update(buffer, 0, count)
                }
            }
            digest.update("$relative\n${tileDigest.digest().hex()}\n".toByteArray(Charsets.US_ASCII))
        }
        assertEquals("Android copied a different fixture graph", expected.getString("sha256"), digest.digest().hex())
    }
    @Test fun resolvesPublicFixtureRoutesWithNoActiveNetwork() {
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
            val routes = JSONObject(assets.open("routes.json").bufferedReader().use { it.readText() })
            val reference = JSONObject(assets.open("linux-reference.json").bufferedReader().use { it.readText() })
            verifyGraph(tileDir, reference.getJSONObject("graph"))
            Log.i("RahvaneOfflineProbe", "graphIdentityMatch=true")
            val referenceRoutes = reference.getJSONArray("routes")
            val pairs = routes.getJSONArray("inside")
            assertEquals(pairs.length(), referenceRoutes.length())
            assertTrue("The probe requires at least two in-coverage pairs", pairs.length() >= 2)
            fun request(locations: JSONArray): RouteRequest =
                requireNotNull(requestAdapter.fromJson(
                    JSONObject().put("locations", locations).put("costing", "auto")
                        .put("units", "km").toString()
                ))

            fun requireNoRoute(engine: Valhalla, request: RouteRequest, scenario: String, expectedCode: Int) {
                try {
                    engine.route(request)
                    throw AssertionError("Unexpected route for $scenario")
                } catch (error: ValhallaException.Internal) {
                    val message = error.message.orEmpty()
                    // The pinned mobile wrapper includes the native code in Internal's message.
                    assertTrue(
                        "Expected Valhalla code $expectedCode for $scenario, got: $message",
                        Regex("""\bcode=$expectedCode\b""").containsMatchIn(message),
                    )
                    Log.i("RahvaneOfflineProbe", "$scenario: $message")
                }
            }

            fun shapeAndLength(engine: Valhalla, request: RouteRequest): Pair<String, Double> {
                val result = engine.route(request) as ValhallaResponse.Json
                val trip = JSONObject(responseAdapter.toJson(result.jsonResponse)).getJSONObject("trip")
                return trip.getJSONArray("legs").getJSONObject(0).getString("shape") to
                    trip.getJSONObject("summary").getDouble("length")
            }

            val outside = request(routes.getJSONArray("outside"))
            val inside = request(pairs.getJSONArray(0))

            val openStarted = SystemClock.elapsedRealtime()
            Valhalla(context, config).use { engine ->
                val openMs = SystemClock.elapsedRealtime() - openStarted
                val routeTimesMs = mutableListOf<Long>()
                for (i in 0 until pairs.length()) {
                    val routeRequest = request(pairs.getJSONArray(i))
                    val routeStarted = SystemClock.elapsedRealtime()
                    val result = engine.route(routeRequest) as ValhallaResponse.Json
                    routeTimesMs += SystemClock.elapsedRealtime() - routeStarted
                    val trip = JSONObject(responseAdapter.toJson(result.jsonResponse)).getJSONObject("trip")
                    assertTrue(trip.getJSONObject("summary").getDouble("length") > 0.0)
                    assertTrue(trip.getJSONArray("legs").length() > 0)
                    val shape = trip.getJSONArray("legs").getJSONObject(0).getString("shape")
                    assertTrue(shape.isNotBlank())
                    val hash = MessageDigest.getInstance("SHA-256")
                        .digest(shape.toByteArray(Charsets.US_ASCII))
                        .hex()
                    val linux = referenceRoutes.getJSONObject(i)
                    val summary = trip.getJSONObject("summary")
                    val lengthDelta = summary.getDouble("length") - linux.getDouble("lengthKm")
                    val timeDelta = summary.getDouble("time") - linux.getDouble("timeSeconds")
                    assertTrue(lengthDelta.isFinite() && timeDelta.isFinite())
                    Log.i(
                        "RahvaneOfflineProbe",
                        "parityCase=$i linux=${reference.getString("engineVersion")} " +
                            "shapeMatch=${hash == linux.getString("sha256")} " +
                            "lengthDeltaKm=$lengthDelta timeDeltaSeconds=$timeDelta",
                    )
                }
                val original = shapeAndLength(engine, inside)
                val repeatTimesMs = List(8) {
                    val started = SystemClock.elapsedRealtime()
                    val repeated = shapeAndLength(engine, inside)
                    val elapsed = SystemClock.elapsedRealtime() - started
                    assertEquals("Same request on the same graph changed its route", original, repeated)
                    elapsed
                }
                Log.i("RahvaneOfflineProbe", "sameRouteMs=$repeatTimesMs")
                requireOffline()
                requireNoRoute(engine, outside, "outside fixture", reference.getInt("outsideCode"))
                assertEquals("Outside request affected the next local route", original, shapeAndLength(engine, inside))
                Log.i("RahvaneOfflineProbe", "tileBytes=$tileBytes copyMs=$copyMs openMs=$openMs routeMs=$routeTimesMs")
            }
            requireOffline()
            // Reopen the engine after replacing the graph with an empty directory.
            check(tileDir.deleteRecursively() && tileDir.mkdirs())
            Valhalla(context, config).use { engine -> requireNoRoute(engine, inside, "missing tiles", 171) }
            requireOffline()
            Log.i("RahvaneOfflineProbe", "Public routes calculated with networking disabled")
        } finally {
            workspace.deleteRecursively()
            context.filesDir.resolve("valhalla.json").delete()
        }
    }
}
