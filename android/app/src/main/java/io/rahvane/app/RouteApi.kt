package io.rahvane.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.io.InputStream
import java.io.ByteArrayOutputStream

data class Coordinate(val lat: Double, val lon: Double) {
    init { require(lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) }
    fun json() = JSONObject().put("lat", lat).put("lon", lon)
}

data class Place(val name: String, val kind: String, val point: Coordinate)
data class Route(val provider: String, val distance: Double, val duration: Double, val geometry: List<Coordinate>, val maneuvers: List<Maneuver> = emptyList())
data class RankedRoute(val index: Int, val cost: Double)
data class Plan(
    val routes: List<Route>,
    val ranking: List<RankedRoute>,
    val selectionReason: String? = null,
)

fun parseCoordinate(text: String): Coordinate? = runCatching {
    val digits = "۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩"
    val normalized = text.map { if (it in digits) ('0' + digits.indexOf(it) % 10) else it }
        .joinToString("").replace('،', ',').replace('٫', '.')
    val parts = normalized.split(',')
    require(parts.size == 2)
    Coordinate(parts[0].trim().toDouble(), parts[1].trim().toDouble())
}.getOrNull()

fun validateOrigin(text: String, debug: Boolean): String {
    val uri = URI(text.trim())
    require(uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null)
    require(uri.path.isEmpty() || uri.path == "/")
    require(uri.port == -1 || uri.port in 1..65535)
    require(uri.scheme == "https" || (debug && uri.scheme == "http" &&
        uri.host in listOf("127.0.0.1", "10.0.2.2")))
    return uri.toString().trimEnd('/')
}

fun boundedRead(stream: InputStream, limit: Int = 8_000_000): String = stream.use { input ->
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(out.size() + count <= limit)
        out.write(buffer, 0, count)
    }
    out.toString(Charsets.UTF_8.name())
}

private fun positive(value: Any): Double {
    require(value is Number)
    return value.toDouble().also { require(it.isFinite() && it > 0) }
}

fun parsePlan(payload: JSONObject): Plan {
    val raw = payload.getJSONArray("routes")
    require(raw.length() in 1..9)
    val routes = (0 until raw.length()).map { i ->
        val route = raw.getJSONObject(i)
        val shape = route.getJSONArray("geometry")
        require(shape.length() in 2..100_000)
        val geometry = (0 until shape.length()).map { j ->
            val pair = shape.getJSONArray(j)
            require(pair.length() == 2 && pair.get(0) is Number && pair.get(1) is Number)
            Coordinate(pair.getDouble(1), pair.getDouble(0))
        }
        val steps = parseManeuvers(route.optJSONObject("guidance"))
        val indices = steps.mapNotNull { it.shapeIndex }
        val anchored = indices.size == steps.size && indices.firstOrNull() == 0 &&
            indices.lastOrNull() == geometry.lastIndex &&
            indices.zipWithNext().all { (a, b) -> a < b } &&
            steps.zip(indices).all { (step, index) ->
                index in geometry.indices && geometry[index] == step.location
            }
        Route(route.getString("provider"), positive(route.get("distance_m")),
            positive(route.get("duration_s")), geometry,
            if (anchored) steps else steps.map { it.copy(shapeIndex = null) })
    }
    val ranking = payload.getJSONObject("ranking")
    val rawScores = ranking.getJSONArray("scores")
    require(rawScores.length() == routes.size)
    val scores = (0 until rawScores.length()).map { i ->
        val score = rawScores.getJSONObject(i)
        val value = score.get("route_index")
        require(value is Number)
        val index = value.toInt()
        require(index.toDouble() == value.toDouble() && index in routes.indices)
        RankedRoute(index, positive(score.get("cost_s")))
    }
    require(scores.map { it.index }.toSet().size == routes.size)
    require(scores == scores.sortedWith(compareBy<RankedRoute> { it.cost }.thenBy { it.index }))
    val reason = if (ranking.isNull("selection")) null else {
        val selection = ranking.getJSONObject("selection")
        val winner = scores.first()
        val second = scores.getOrNull(1)
        require(selection.get("route_index") is Number &&
            selection.getDouble("route_index") == winner.index.toDouble())
        val expected = when {
            second == null -> {
                require(selection.has("runner_up_index") && selection.isNull("runner_up_index"))
                require(selection.has("cost_margin_s") && selection.isNull("cost_margin_s"))
                "only_candidate"
            }
            else -> {
                require(selection.get("runner_up_index") is Number &&
                    selection.getDouble("runner_up_index") == second.index.toDouble())
                require(selection.get("cost_margin_s") is Number &&
                    selection.getDouble("cost_margin_s") == second.cost - winner.cost)
                when {
                    winner.cost == second.cost -> "input_order_tiebreak"
                    routes.any { it.duration < routes[winner.index].duration } -> "distance_preference_tradeoff"
                    else -> "lowest_cost"
                }
            }
        }
        require(selection.getString("reason") == expected)
        expected
    }
    return Plan(routes, scores, reason)
}

class ApiFailure(val status: Int) : Exception("API request failed")

class RouteApi(origin: String, private val token: String, debug: Boolean) {
    private val base = validateOrigin(origin, debug)
    init { require(token.isNotBlank() && token.length <= 512 && token.none { it.isISOControl() }) }

    private fun requestText(path: String, payload: JSONObject? = null, limit: Int = 8_000_000): String {
        val conn = URI(base + path).toURL().openConnection() as HttpURLConnection
        try {
            conn.requestMethod = if (payload == null) "GET" else "POST"
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connectTimeout = 4000
            conn.readTimeout = 12000
            conn.setRequestProperty("Authorization", "Bearer " + token)
            if (payload != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                val body = payload.toString().toByteArray(Charsets.UTF_8)
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val status = conn.responseCode
            if (status != 200) throw ApiFailure(status)
            return boundedRead(conn.inputStream, limit)
        } finally {
            conn.disconnect()
        }
    }

    private fun request(path: String, payload: JSONObject? = null): JSONObject =
        JSONObject(requestText(path, payload))

    internal fun downloadPlaceIndex(): String = requestText("/v1/places/index", limit = MAX_PLACE_BYTES)

    fun plan(origin: Coordinate, destination: Coordinate, penalty: Int): Plan {
        require(origin != destination && penalty in 0..300)
        return parsePlan(request("/v1/routes", JSONObject().put("origin", origin.json())
            .put("destination", destination.json()).put("alternates", 2)
            .put("distance_penalty_s_per_km", penalty).put("include_guidance", true)))
    }

    fun roads(): RoadMap = parseRoadMap(request("/v1/map/roads").toString())

    fun search(query: String, near: Coordinate? = null): List<Place> {
        require(query.trim().length in 2..120)
        val body = JSONObject().put("query", query.trim()).put("limit", 8)
        near?.let { body.put("near", it.json()) }
        val result = request("/v1/places/search", body)
        require(result.getString("source") == "openstreetmap")
        val rows = result.getJSONArray("places")
        require(rows.length() <= 8)
        return (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            val point = row.getJSONObject("point")
            val name = row.getString("name")
            val kind = row.getString("kind")
            require(name.isNotBlank() && name.length <= 200 && kind in listOf("point", "road", "address"))
            Place(name, kind, Coordinate(point.getDouble("lat"), point.getDouble("lon")))
        }
    }
}
