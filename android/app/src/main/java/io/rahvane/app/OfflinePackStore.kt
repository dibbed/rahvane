package io.rahvane.app

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile

private const val MAX_ARCHIVE_BYTES = 64_000_000L
private const val STORAGE_RESERVE = 4_000_000L

internal data class PackFile(val bytes: Int, val sha256: String)

internal fun readExact(input: InputStream, expected: PackFile): ByteArray = input.use {
    val result = ByteArrayOutputStream(expected.bytes)
    val buffer = ByteArray(8192)
    while (true) {
        val n = it.read(buffer)
        if (n < 0) break
        require(result.size() + n <= expected.bytes)
        result.write(buffer, 0, n)
    }
    val bytes = result.toByteArray()
    require(bytes.size == expected.bytes)
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { b -> "%02x".format(b) }
    require(hash == expected.sha256) { "Map file integrity check failed" }
    bytes
}

/** Trust comes from the manifest embedded in the installed APK, never from an imported ZIP. */
internal class TrustedPack private constructor(val region: OfflineRegion, val files: Map<String, PackFile>) {
    companion object {
        fun parse(region: OfflineRegion, text: String): TrustedPack {
            require(text.toByteArray(Charsets.UTF_8).size <= 256_000)
            val root = JSONObject(text)
            require(root.getString("region") == region.id)
            val entries = root.getJSONObject("files")
            require(entries.length() in 4..1000)
            val files = entries.keys().asSequence().associateWith { name ->
                val max = when (name) {
                    "config.json" -> 256_000
                    "roads.geojson" -> 8_000_000
                    "places.json" -> MAX_PLACE_BYTES
                    else -> {
                        require(Regex("tiles/[0-9]+(?:/[0-9]+)*[.]gph").matches(name))
                        8_000_000
                    }
                }
                val item = entries.getJSONObject(name)
                val size = item.get("bytes")
                val hash = item.getString("sha256")
                require(size is Number && size.toDouble() == size.toInt().toDouble() && size.toInt() in 1..max)
                require(hash.matches(Regex("[0-9a-f]{64}")))
                PackFile(size.toInt(), hash)
            }
            require(files.keys.containsAll(listOf("config.json", "roads.geojson", "places.json")))
            require(files.keys.any { it.startsWith("tiles/") })
            require(files.values.sumOf { it.bytes.toLong() } == region.assetBytes)
            require(files.filterKeys { it.startsWith("tiles/") }.values.sumOf { it.bytes.toLong() } <= 32_000_000)
            return TrustedPack(region, files)
        }
    }
}

internal class OfflinePackStore(private val directory: File, private val available: () -> Long = { directory.usableSpace }) {
    private fun path(region: OfflineRegion) = directory.resolve("pack-" + region.id)

    @Synchronized fun installed(region: OfflineRegion) = path(region).isDirectory

    @Synchronized fun read(trust: TrustedPack, name: String): ByteArray? {
        val root = path(trust.region)
        if (!root.exists()) return null
        val expected = trust.files.getValue(name)
        return readExact(root.resolve(name).inputStream(), expected)
    }

    @Synchronized fun install(trust: TrustedPack, source: InputStream) {
        source.use { input ->
            require(available() >= MAX_ARCHIVE_BYTES + trust.region.assetBytes + STORAGE_RESERVE) { "Insufficient map storage" }
            require(directory.isDirectory || directory.mkdirs())
            val temporary = Files.createTempDirectory(directory.toPath(), ".pack-stage-").toFile()
            try {
                val archive = temporary.resolve("source.zip")
                archive.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= MAX_ARCHIVE_BYTES)
                        output.write(buffer, 0, n)
                    }
                }
                val stage = temporary.resolve("verified").also { check(it.mkdir()) }
                ZipFile(archive).use { zip ->
                    val seen = mutableSetOf<String>()
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val expected = requireNotNull(trust.files[entry.name])
                        require(!entry.isDirectory && seen.add(entry.name) && entry.size == expected.bytes.toLong())
                        val bytes = readExact(zip.getInputStream(entry), expected)
                        val target = stage.resolve(entry.name)
                        target.parentFile?.mkdirs()
                        target.writeBytes(bytes)
                    }
                    require(seen == trust.files.keys)
                }
                val destination = path(trust.region)
                if (destination.exists()) {
                    // Same version is immutable. Verify the existing copy before accepting a no-op.
                    for (name in trust.files.keys) requireNotNull(read(trust, name))
                } else {
                    Files.move(stage.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
                }
            } finally { temporary.deleteRecursively() }
        }
    }

    @Synchronized fun remove(region: OfflineRegion) {
        val root = path(region)
        if (!root.exists()) return
        val temporary = Files.createTempDirectory(directory.toPath(), ".pack-remove-").toFile()
        try {
            Files.move(root.toPath(), temporary.resolve("retired").toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally { temporary.deleteRecursively() }
    }
}

internal fun coveringRegion(
    regions: List<OfflineRegion>, preferred: OfflineRegion?, origin: Coordinate, destination: Coordinate,
): OfflineRegion? {
    fun covers(region: OfflineRegion) = region.contains(origin) && region.contains(destination)
    return preferred?.takeIf { it in regions && covers(it) }
        ?: regions.filter(::covers).sortedWith(compareByDescending<OfflineRegion> { it.date }.thenBy { it.id }).firstOrNull()
}
