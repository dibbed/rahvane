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
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject

internal class OfflinePlanner(context: Context, private val region: OfflineRegion? = regions(context).firstOrNull()) {
    companion object {
        // The native wrapper uses one private config filename per application.
        private val nativeLock = Any()
        private fun bundled(context: Context): List<OfflineRegion> =
            parseRegions(boundedRead(context.assets.open("regions.json"), 32_000))

        private fun catalog(context: Context): MapCatalogStore =
            MapCatalogStore(context.filesDir, catalogKey(
                context.assets.open("map-catalog-public.der").use { it.readBytes() }))

        fun regions(context: Context): List<OfflineRegion> = bundled(context) +
            (runCatching { catalog(context).read()?.maps.orEmpty().map { it.region } }.getOrDefault(emptyList()))

        fun available(context: Context, region: OfflineRegion): Boolean =
            bundled(context).contains(region) || OfflinePackStore(context.filesDir).installed(region)

        fun importCatalog(context: Context, envelope: String): List<OfflineRegion> {
            val builtins = bundled(context)
            val store = OfflinePackStore(context.filesDir)
            val next = catalog(context).install(envelope, builtins, store::installed)
            return builtins + next.maps.map { it.region }
        }

        fun fetchCatalog(context: Context, url: String): List<OfflineRegion> {
            require(java.net.URI(validatePackUrl(url)).let { it.host == "github.com" &&
                Regex("/dibbed/rahvane/releases/download/[a-zA-Z0-9._-]+/[a-zA-Z0-9._-]+").matches(it.path) })
            val envelope = openPackResponse(url, 0, null).use {
                require(it.status == 200 && it.length in 1..MAX_CATALOG_BYTES.toLong())
                val data = boundedRead(it.body, MAX_CATALOG_BYTES)
                require(data.toByteArray(Charsets.UTF_8).size.toLong() == it.length)
                data
            }
            return importCatalog(context, envelope)
        }
    }
    private val activeRegion get() = requireNotNull(region)
    private val context = context.applicationContext
    private val assets = this.context.assets
    private val store = OfflinePackStore(this.context.filesDir)
    private val builtin by lazy { bundled(this.context).contains(activeRegion) }
    private val remote by lazy {
        if (builtin) null else catalog(this.context).read()?.maps?.singleOrNull { it.region == activeRegion }
    }
    private val trust by lazy {
        if (builtin) TrustedPack.parse(activeRegion,
            boundedRead(assets.open("${activeRegion.directory}/manifest.json"), 256_000))
        else requireNotNull(remote).trust
    }

    fun available(): Boolean = region?.let { available(context, it) } == true

    fun downloadUrl(): String? = region?.let { remote?.url }

    fun installed(): Boolean = region?.let(store::installed) == true

    fun install(input: InputStream) = input.use { stream -> synchronized(nativeLock) { store.install(trust, stream) } }

    fun remove() = synchronized(nativeLock) { store.remove(activeRegion) }

    private fun transfer() = PackDownload(context.cacheDir.resolve("map-download-" + activeRegion.id))

    fun download(url: String, paused: () -> Boolean, progress: (Long) -> Unit): DownloadResult {
        require(remote == null || url == remote?.url) { "Use the signed catalog download URL" }
        require(context.cacheDir.usableSpace >= 128_000_000L + activeRegion.assetBytes + 4_000_000L)
        return transfer().fetch(url, paused, progress) { file -> install(file.inputStream()) }
    }

    fun clearDownload() = transfer().clear()


    private fun checkedBytes(relative: String, limit: Int): ByteArray {
        val expected = trust.files.getValue(relative)
        require(expected.bytes <= limit)
        return store.read(trust, relative) ?: run {
            require(builtin) { "Map version must be installed first" }
            readExact(assets.open("${activeRegion.directory}/$relative"), expected)
        }
    }
    private val roadData by lazy { parseRoadMap(checkedBytes("roads.geojson", 8_000_000).toString(Charsets.UTF_8)) }
    private val placeIndex by lazy { parsePlaceIndex(checkedBytes("places.json", MAX_PLACE_BYTES).toString(Charsets.UTF_8)) }

    fun roads(): RoadMap = roadData
    fun search(query: String, near: Coordinate?): List<Place> = placeIndex.search(query, near)

    fun plan(origin: Coordinate, destination: Coordinate): Plan {
        require(activeRegion.contains(origin) && activeRegion.contains(destination) && origin != destination)
        return withEngine { engine, moshi ->
            val request = requireNotNull(moshi.adapter(RouteRequest::class.java).fromJson(
                JSONObject().put("locations", JSONArray(listOf(origin.json(), destination.json())))
                    .put("costing", "auto").put("units", "km").toString()
            ))
            val result = engine.route(request) as ValhallaResponse.Json
            val trip = JSONObject(moshi.adapter(RouteResponse::class.java).toJson(result.jsonResponse))
                .getJSONObject("trip")
            offlinePlan(trip, origin, destination, activeRegion)
        }
    }

    // Test-only qualification, never called by the foreground location listener.
    internal fun qualifyShortTrace(samples: List<GpsFix>): ShortGraphMatch? {
        check(BuildConfig.DEBUG)
        require(samples.all { activeRegion.contains(it.point) })
        val request = shortTraceRequest(samples)
        return withEngine { engine, _ -> parseShortGraphMatch(engine.traceAttributesRaw(request), samples) }
    }

    private fun <T> withEngine(action: (Valhalla, Moshi) -> T): T = synchronized(nativeLock) {
        val root = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "gorgan-").toFile()
        try {
            var total = 0L
            val tileNames = trust.files.keys.filter { it.startsWith("tiles/") }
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
            Valhalla(context, config).use { engine -> action(engine, moshi) }
        } finally {
            root.deleteRecursively()
            context.filesDir.resolve("valhalla.json").delete()
        }
    }
}
