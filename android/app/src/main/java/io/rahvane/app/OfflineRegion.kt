package io.rahvane.app

import org.json.JSONArray
import org.json.JSONObject

internal data class OfflineRegion(
    val id: String,
    val directory: String,
    val name: String,
    val date: String,
    val west: Double,
    val south: Double,
    val east: Double,
    val north: Double,
    val margin: Double,
    val assetBytes: Long,
) {
    init {
        require(id.matches(Regex("[a-z0-9][a-z0-9-]{0,63}")))
        require(directory.matches(Regex("[a-z0-9][a-z0-9-]{0,31}")))
        require(name.isNotBlank() && name.length <= 60)
        require(runCatching { java.time.LocalDate.parse(date) }.isSuccess)
        require(west in -180.0..180.0 && east in -180.0..180.0 &&
            south in -85.0..85.0 && north in -85.0..85.0)
        require(margin.isFinite() && margin >= 0.001 && east - west > 2 * margin &&
            north - south > 2 * margin && east - west <= 5 && north - south <= 5)
        require(assetBytes in 1..60_000_000)
    }

    fun contains(point: Coordinate, interior: Boolean = true): Boolean {
        val buffer = if (interior) margin else 0.0
        return point.lat in (south + buffer)..(north - buffer) &&
            point.lon in (west + buffer)..(east - buffer)
    }
}

internal val GORGAN = OfflineRegion(
    "gorgan-261205", "gorgan", "گرگان", "2026-12-05",
    54.32, 36.75, 54.55, 36.93, 0.01, 1,
)

internal fun parseRegions(text: String): List<OfflineRegion> {
    require(text.toByteArray(Charsets.UTF_8).size <= 32_000)
    val payload = JSONObject(text)
    require(payload.getInt("schema") == 1)
    val rows = payload.getJSONArray("regions")
    require(rows.length() in 1..16)
    val regions = (0 until rows.length()).map { index ->
        val row = rows.getJSONObject(index)
        val bounds = row.getJSONArray("bounds")
        require(bounds.length() == 4 && (0..3).all { bounds.get(it) is Number })
        require(row.get("margin") is Number && row.get("assetBytes") is Number)
        OfflineRegion(row.getString("id"), row.getString("directory"), row.getString("name"),
            row.getString("date"), bounds.getDouble(0), bounds.getDouble(1), bounds.getDouble(2),
            bounds.getDouble(3), row.getDouble("margin"), row.getLong("assetBytes"))
    }
    require(regions.map { it.id }.distinct().size == regions.size)
    require(regions.map { it.directory }.distinct().size == regions.size)
    return regions
}
