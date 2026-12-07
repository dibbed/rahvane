package io.rahvane.app

import android.content.Context
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import com.valhalla.api.models.RouteRequest
import com.valhalla.api.models.RouteResponse
import com.valhalla.config.models.ValhallaConfig
import com.valhalla.valhalla.Valhalla
import com.valhalla.valhalla.ValhallaResponse
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal class OfflinePlanner(context: Context, private val region: OfflineRegion? = GORGAN) {
    companion object {
        // The native wrapper uses one private config filename per application.
        private val nativeLock = Any()
        fun regions(context: Context): List<OfflineRegion> =
            parseRegions(boundedRead(context.assets.open("regions.json"), 32_000))
    }
    private val activeRegion get() = requireNotNull(region)
    private val context = context.applicationContext
    private val assets = this.context.assets
    private val manifest by lazy {
        JSONObject(boundedRead(assets.open("${activeRegion.directory}/manifest.json"), 256_000)).also {
            require(it.getString("region") == activeRegion.id)
            require(it.getJSONObject("files").length() in 4..1000)
        }
    }
    private fun checkedBytes(relative: String, limit: Int): ByteArray {
        require(relative in listOf("roads.geojson", "places.json", "config.json") ||
            Regex("[0-9]+(?:/[0-9]+)*[.]gph").matches(relative.removePrefix("tiles/")) && relative.startsWith("tiles/"))
        val expected = manifest.getJSONObject("files").getJSONObject(relative)
        val size = expected.getInt("bytes")
        require(size in 1..limit)
        val bytes = assets.open("${activeRegion.directory}/$relative").use { input ->
            val output = java.io.ByteArrayOutputStream(size)
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= size)
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        require(bytes.size == size)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        require(hash == expected.getString("sha256"))
        return bytes
    }
    private val roadData by lazy { parseRoadMap(checkedBytes("roads.geojson", 8_000_000).toString(Charsets.UTF_8)) }
    private val placeIndex by lazy { parsePlaceIndex(checkedBytes("places.json", MAX_PLACE_BYTES).toString(Charsets.UTF_8)) }

    fun roads(): RoadMap = roadData
    fun search(query: String, near: Coordinate?): List<Place> = placeIndex.search(query, near)

    fun plan(origin: Coordinate, destination: Coordinate): Plan = synchronized(nativeLock) {
        require(activeRegion.contains(origin) && activeRegion.contains(destination) && origin != destination)
        val root = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "gorgan-").toFile()
        try {
            val files = manifest.getJSONObject("files")
            var total = 0L
            val tileNames = files.keys().asSequence().filter { it.startsWith("tiles/") }.toList()
            require(tileNames.isNotEmpty())
            for (relative in tileNames) {
                val bytes = checkedBytes(relative, 8_000_000)
                total += bytes.size
                require(total <= 32_000_000)
                val target = File(root, relative)
                require(target.canonicalPath.startsWith(root.canonicalPath + File.separator))
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
            }
            val configJson = JSONObject(checkedBytes("config.json", 256_000).toString(Charsets.UTF_8))
            configJson.getJSONObject("mjolnir").apply {
                put("tile_dir", root.resolve("tiles").absolutePath)
                for (key in listOf("tile_extract", "tile_url", "admin", "timezone", "traffic_extract")) remove(key)
            }
            val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
            val config = requireNotNull(moshi.adapter(ValhallaConfig::class.java).fromJson(configJson.toString()))
            val request = requireNotNull(moshi.adapter(RouteRequest::class.java).fromJson(
                JSONObject().put("locations", JSONArray(listOf(origin.json(), destination.json())))
                    .put("costing", "auto").put("units", "km").toString()
            ))
            Valhalla(context, config).use { engine ->
                val result = engine.route(request) as ValhallaResponse.Json
                val trip = JSONObject(moshi.adapter(RouteResponse::class.java).toJson(result.jsonResponse))
                    .getJSONObject("trip")
                offlinePlan(trip, origin, destination, activeRegion)
            }
        } finally {
            root.deleteRecursively()
            context.filesDir.resolve("valhalla.json").delete()
        }
    }
}
