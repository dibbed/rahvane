package io.rahvane.app

import org.json.JSONObject

/** Engine-declared native directions, for review before departure. */
internal fun parseOfflineManeuvers(leg: JSONObject, points: List<Coordinate>): List<Maneuver> {
    return try {
        val raw = leg.getJSONArray("maneuvers")
        require(raw.length() in 2..1000)
        fun integer(row: JSONObject, key: String): Int {
            val value = row.get(key)
            require(value is Number && value.toDouble() == value.toInt().toDouble())
            return value.toInt()
        }
        var previousEnd = 0
        val steps = (0 until raw.length()).map { i ->
            val row = raw.getJSONObject(i)
            val type = integer(row, "type")
            val start = integer(row, "begin_shape_index")
            val end = integer(row, "end_shape_index")
            require(start == previousEnd && start in points.indices && end in start..points.lastIndex)
            previousEnd = end
            val length = row.get("length")
            require(length is Number && length.toDouble().isFinite() && length.toDouble() in 0.0..10_000.0)
            val (kind, modifier) = when (type) {
                in 1..3 -> "depart" to null
                in 4..6 -> "arrive" to null
                7 -> "new name" to null
                8 -> "continue" to "straight"
                9 -> "turn" to "slight right"
                10 -> "turn" to "right"
                11 -> "turn" to "sharp right"
                12, 13 -> "turn" to "uturn"
                14 -> "turn" to "sharp left"
                15 -> "turn" to "left"
                16 -> "turn" to "slight left"
                26 -> "roundabout" to null
                27 -> "exit roundabout" to null
                else -> "unknown" to null
            }
            val exit = if (type == 26 && row.has("roundabout_exit_count") &&
                !row.isNull("roundabout_exit_count")) integer(row, "roundabout_exit_count").also {
                    require(it in 1..100)
                } else null
            val name = row.optJSONArray("street_names")?.opt(0) as? String ?: ""
            require(name.length <= 200)
            val time = (row.opt("time") as? Number)?.toDouble()?.takeIf { it.isFinite() && it in 0.0..604800.0 }
            Maneuver(kind, modifier, points[start], length.toDouble() * 1000, name, exit, start, time)
        }
        require(previousEnd == points.lastIndex && steps.first().kind == "depart" &&
            steps.last().kind == "arrive" && steps.last().shapeIndex == points.lastIndex)
        require(steps.drop(1).dropLast(1).none { it.kind in setOf("depart", "arrive") })
        steps
    } catch (_: Exception) { emptyList() }
}
