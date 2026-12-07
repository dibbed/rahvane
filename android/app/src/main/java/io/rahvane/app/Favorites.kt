package io.rahvane.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal data class Favorite(val name: String, val point: Coordinate) {
    init { require(name.isNotBlank() && name.length <= 80 && name.none { it.isISOControl() }) }
}

internal const val MAX_FAVORITES = 50

internal fun parseFavorites(text: String): List<Favorite> {
    require(text.toByteArray(Charsets.UTF_8).size <= 64_000)
    val root = JSONObject(text)
    require(root.getInt("schema") == 1)
    val rows = root.getJSONArray("favorites")
    require(rows.length() <= MAX_FAVORITES)
    val result = (0 until rows.length()).map { i ->
        val row = rows.getJSONObject(i)
        val name = row.get("name")
        val lat = row.get("lat")
        val lon = row.get("lon")
        require(name is String && lat is Number && lon is Number)
        Favorite(name, Coordinate(lat.toDouble(), lon.toDouble()))
    }
    require(result.distinct().size == result.size)
    return result
}

internal class FavoriteStore(private val directory: File) {
    private val file = directory.resolve("favorites.json")

    @Synchronized
    fun read(): List<Favorite> {
        if (!file.exists()) return emptyList()
        return parseFavorites(boundedRead(file.inputStream(), 64_000))
    }

    @Synchronized
    fun save(items: List<Favorite>) {
        require(items.size <= MAX_FAVORITES && items.distinct().size == items.size)
        val text = JSONObject().put("schema", 1).put("favorites", JSONArray(items.map {
            JSONObject().put("name", it.name).put("lat", it.point.lat).put("lon", it.point.lon)
        })).toString()
        parseFavorites(text)
        val temporary = File.createTempFile("favorites-", ".tmp", directory)
        try {
            temporary.outputStream().use {
                it.write(text.toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }

    @Synchronized
    fun deleteAll() { Files.deleteIfExists(file.toPath()) }
}
