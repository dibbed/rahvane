package io.rahvane.app

import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

internal const val MAX_CATALOG_BYTES = 1_500_000

internal data class CatalogMap(val region: OfflineRegion, val trust: TrustedPack, val url: String)
internal data class SignedMapCatalog(val sequence: Long, val maps: List<CatalogMap>, val payload: ByteArray)

internal fun catalogKey(der: ByteArray): PublicKey {
    require(der.size in 1..256)
    val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der)) as ECPublicKey
    val curve = AlgorithmParameters.getInstance("EC").apply {
        init(ECGenParameterSpec("secp256r1"))
    }.getParameterSpec(ECParameterSpec::class.java)
    require(key.params.curve == curve.curve && key.params.generator == curve.generator &&
        key.params.order == curve.order && key.params.cofactor == curve.cofactor)
    return key
}

internal fun verifyMapCatalog(envelope: String, key: PublicKey): SignedMapCatalog {
    require(envelope.toByteArray(Charsets.UTF_8).size <= MAX_CATALOG_BYTES)
    val raw = JSONObject(envelope)
    val payload = Base64.getDecoder().decode(raw.getString("payload"))
    val signature = Base64.getDecoder().decode(raw.getString("signature"))
    require(payload.size in 1..1_000_000 && signature.size in 1..128)
    require(Signature.getInstance("SHA256withECDSA").run {
        initVerify(key)
        update(payload)
        verify(signature)
    }) { "Invalid map catalog signature" }
    val root = JSONObject(payload.toString(Charsets.UTF_8))
    val sequence = root.get("sequence")
    require(root.getInt("schema") == 1 && sequence is Number &&
        sequence.toDouble() == sequence.toLong().toDouble() && sequence.toLong() in 1..1_000_000_000L)
    val maps = root.getJSONArray("maps")
    require(maps.length() in 1..16)
    val descriptors = org.json.JSONArray((0 until maps.length()).map {
        maps.getJSONObject(it).getJSONObject("region")
    })
    val regions = parseRegions(JSONObject().put("schema", 1).put("regions", descriptors).toString())
    val entries = regions.mapIndexed { i, region ->
        val row = maps.getJSONObject(i)
        val url = validatePackUrl(row.getString("url"))
        require(java.net.URI(url).let {
            it.host == "github.com" &&
                Regex("/dibbed/rahvane/releases/download/[a-zA-Z0-9._-]+/[a-zA-Z0-9._-]+").matches(it.path)
        })
        CatalogMap(region, TrustedPack.parse(region, row.getJSONObject("manifest").toString()), url)
    }
    return SignedMapCatalog(sequence.toLong(), entries, payload)
}

internal class MapCatalogStore(private val directory: File, private val key: PublicKey) {
    companion object { private val lock = Any() }
    private val file = directory.resolve("offline-catalog.json")

    fun read(): SignedMapCatalog? = synchronized(lock) {
        if (!file.exists()) null else verifyMapCatalog(boundedRead(file.inputStream(), MAX_CATALOG_BYTES), key)
    }

    fun install(envelope: String, bundled: List<OfflineRegion>, installed: (OfflineRegion) -> Boolean): SignedMapCatalog =
        synchronized(lock) {
            val next = verifyMapCatalog(envelope, key)
            require(next.maps.none { map -> bundled.any { it.id == map.region.id || it.directory == map.region.directory } })
            val previous = read()
            if (previous != null) {
                require(next.sequence >= previous.sequence) { "Map catalog rollback" }
                if (next.sequence == previous.sequence) {
                    require(next.payload.contentEquals(previous.payload)) { "Conflicting catalog sequence" }
                    return@synchronized previous
                }
                // A version ID is immutable. Keep metadata for installed copies until the user removes them.
                for (old in previous.maps) {
                    val current = next.maps.find { it.region.id == old.region.id }
                    if (current != null) {
                        require(current.region == old.region && current.trust.files == old.trust.files)
                    } else require(!installed(old.region))
                }
            }
            require(directory.isDirectory || directory.mkdirs())
            val temporary = File.createTempFile("catalog-", ".tmp", directory)
            try {
                temporary.outputStream().use {
                    it.write(envelope.toByteArray(Charsets.UTF_8))
                    it.fd.sync()
                }
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING)
            } finally { temporary.delete() }
            next
        }
}
