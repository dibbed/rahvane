package io.rahvane.app

import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.Normalizer
import java.util.Locale

internal const val MAX_PLACE_BYTES = 16_000_000
private const val MAX_PLACES = 50_000
private val numberToken = Regex("""(?<![\p{L}\p{N}_])\p{Nd}+(?:/\p{Nd}+)*(?![\p{L}\p{N}_])""")
private val numberSeparator = Regex("""(?<=\p{Nd}) */ *(?=\p{Nd})""")
private val space = Regex("""[\p{Z}\s\u0085\u001c-\u001f]+""")

internal fun normalizePlaceName(value: String): String {
    val digits = "۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩"
    val normalized = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .map { c ->
            when {
                c in digits -> '0' + digits.indexOf(c) % 10
                c == 'ي' || c == 'ى' -> 'ی'
                c == 'ك' -> 'ک'
                c == '\u200c' || c == '\u200d' -> ' '
                else -> c
            }
        }.joinToString("").lowercase(Locale.ROOT)
    val cleaned = normalized
        .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() && it != 'ـ' }
        .replace(space, " ").trim()
    return numberSeparator.replace(cleaned, "/")
}

internal class LocalPlaceIndex(private val entries: List<Pair<Place, List<String>>>) {
    val size: Int get() = entries.size

    fun search(query: String, near: Coordinate? = null, limit: Int = 8): List<Place> {
        require(query.length in 2..120 && limit in 1..20)
        val name = normalizePlaceName(query)
        require(name.length >= 2)
        val words = name.split(' ')
        val numbers = numberToken.findAll(name).map { it.value }.toSet()
        data class Candidate(val place: Place, val score: Int, val distance: Double, val name: String, val order: Int)
        return entries.mapIndexedNotNull { order, (place, aliases) ->
            val score = aliases.mapNotNull { alias ->
                when {
                    alias == name -> 0
                    place.kind == "address" -> null
                    numbers.isNotEmpty() && !numberToken.findAll(alias).map { it.value }.toSet().containsAll(numbers) -> null
                    alias.startsWith(name) && !(name.last().isDigit() && alias.getOrNull(name.length)?.isDigit() == true) -> 1
                    words.all { it in alias } -> 2
                    else -> null
                }
            }.minOrNull() ?: return@mapIndexedNotNull null
            Candidate(place, score, near?.let { separation(it, place.point) } ?: 0.0, aliases.first(), order)
        }.sortedWith(compareBy<Candidate>({ it.score }, { it.distance }, { it.name.length }, { it.name }, { it.order }))
            .take(limit).map { it.place }
    }
}

internal fun parsePlaceIndex(text: String): LocalPlaceIndex {
    require(text.toByteArray(Charsets.UTF_8).size <= MAX_PLACE_BYTES)
    val payload = JSONObject(text)
    require(payload.get("source") == "openstreetmap")
    val rows = payload.getJSONArray("places")
    require(rows.length() in 1..MAX_PLACES)
    fun checkedName(value: Any): String {
        require(value is String && value.length in 1..200)
        return normalizePlaceName(value).also { require(it.isNotBlank()) }
    }
    val entries = (0 until rows.length()).map { i ->
        val row = rows.getJSONObject(i)
        val name = row.get("name")
        val normalized = checkedName(name)
        val kind = row.get("kind")
        require(kind in listOf("road", "point", "address"))
        val point = row.getJSONObject("point")
        val lat = point.get("lat")
        val lon = point.get("lon")
        require(lat is Number && lon is Number)
        val aliases = row.getJSONArray("aliases")
        require(aliases.length() <= 8)
        val names = (listOf(normalized) + (0 until aliases.length()).map { checkedName(aliases.get(it)) }).distinct()
        Place(name as String, kind as String, Coordinate(lat.toDouble(), lon.toDouble())) to names
    }
    return LocalPlaceIndex(entries)
}

internal class PlaceCache(private val directory: File) {
    private val file = directory.resolve("places.json")

    fun read(): LocalPlaceIndex? {
        if (!file.exists()) return null
        require(file.length() <= MAX_PLACE_BYTES)
        return parsePlaceIndex(boundedRead(file.inputStream(), MAX_PLACE_BYTES))
    }

    fun save(text: String): Int {
        val checked = parsePlaceIndex(text)
        val temporary = File.createTempFile("places-", ".tmp", directory)
        try {
            temporary.outputStream().use {
                it.write(text.toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
        return checked.size
    }

    fun delete() {
        Files.deleteIfExists(file.toPath())
    }
}
