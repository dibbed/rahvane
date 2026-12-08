package io.rahvane.app

import org.json.JSONObject

data class Maneuver(
    val kind: String,
    val modifier: String?,
    val location: Coordinate,
    val distance: Double,
    val roadName: String,
    val exitNumber: Int?,
    val shapeIndex: Int? = null,
    val durationSeconds: Double? = null,
)

fun parseManeuvers(data: JSONObject?): List<Maneuver> {
    if (data == null) return emptyList()
    return try {
        require(data.getString("country") == "IR" && data.getString("driving_side") == "right")
        val steps = data.getJSONArray("steps")
        require(steps.length() in 2..1000)
        val result = (0 until steps.length()).map { index ->
            val step = steps.getJSONObject(index)
            val kind = step.getString("kind")
            val modifier = if (step.isNull("modifier")) null else step.getString("modifier")
            val position = step.getJSONArray("location")
            val distance = step.get("distance_m")
            val name = step.getString("road_name")
            require(kind.length in 1..40 && (modifier == null || modifier.length in 1..40))
            require(position.length() == 2 && position.get(0) is Number && position.get(1) is Number)
            require(distance is Number && distance.toDouble().isFinite() && distance.toDouble() in 0.0..10_000_000.0)
            require(name.length <= 200)
            val exit = if (step.isNull("exit_number")) null else {
                val value = step.get("exit_number")
                require(value is Number && value.toDouble() == value.toInt().toDouble() && value.toInt() in 1..100)
                value.toInt()
            }
            Maneuver(kind, modifier, Coordinate(position.getDouble(1), position.getDouble(0)),
                distance.toDouble(), name, exit, shapeIndex = (step.opt("shape_index") as? Number)?.let {
                    it.toInt().takeIf { index -> index in 0..99_999 && it.toDouble() == index.toDouble() }
                }, durationSeconds = step.opt("duration_s")
                    .let { (it as? Number)?.toDouble()?.takeIf { value -> value.isFinite() && value in 0.0..604800.0 } })
        }
        require(result.first().kind == "depart" && result.last().kind == "arrive")
        result
    } catch (_: Exception) {
        emptyList()
    }
}

private const val UNAVAILABLE_MANEUVER = "دستور این مرحله قابل نمایش نیست"

fun maneuverLabel(step: Maneuver): String {
    val unavailable = UNAVAILABLE_MANEUVER
    val turn = when (step.modifier) {
        "left" -> "به چپ بپیچید"
        "right" -> "به راست بپیچید"
        "slight left" -> "کمی به چپ متمایل شوید"
        "slight right" -> "کمی به راست متمایل شوید"
        "sharp left" -> "گردش تند به چپ"
        "sharp right" -> "گردش تند به راست"
        "straight" -> "مستقیم ادامه دهید"
        "uturn" -> "دور بزنید"
        else -> unavailable
    }
    return when (step.kind) {
        "depart" -> "آغاز مسیر"
        "arrive" -> "رسیدن به مقصد"
        "turn", "end of road", "continue" -> turn
        "new name" -> "نام معبر تغییر می‌کند"
        "exit rotary", "exit roundabout" -> "از میدان خارج شوید"
        "roundabout", "rotary" -> step.exitNumber?.let { "در میدان از خروجی $it خارج شوید" } ?: unavailable
        else -> unavailable
    }
}


internal fun maneuverSpeechText(step: Maneuver): String? =
    maneuverLabel(step).takeUnless { it == UNAVAILABLE_MANEUVER }

internal fun isPreviewVoice(language: String, requiresNetwork: Boolean, notInstalled: Boolean) =
    language == "fa" && !requiresNetwork && !notInstalled
