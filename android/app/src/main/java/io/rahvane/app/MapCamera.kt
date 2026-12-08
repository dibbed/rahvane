package io.rahvane.app

import kotlin.math.*

internal data class RouteCamera(val center: Coordinate, val zoom: Double)

internal fun routeCamera(points: List<Coordinate>, widthDp: Float, heightDp: Float): RouteCamera? {
    if (points.size < 2 || widthDp < 96 || heightDp < 96) return null
    val west = points.minOf { it.lon }
    val east = points.maxOf { it.lon }
    if (east - west >= 180) return null
    fun y(lat: Double): Double {
        val rad = lat.coerceIn(-85.0, 85.0) * PI / 180
        return (1 - ln(tan(rad) + 1 / cos(rad)) / PI) / 2
    }
    val top = y(points.maxOf { it.lat })
    val bottom = y(points.minOf { it.lat })
    val spanX = ((east - west) / 360).coerceAtLeast(1e-8)
    val spanY = (bottom - top).coerceAtLeast(1e-8)
    val zoom = min(log2(widthDp * 0.62 / (512 * spanX)),
        log2(heightDp * 0.62 / (512 * spanY))).coerceIn(0.0, 17.0)
    val centerLat = atan(sinh(PI * (1 - top - bottom))) * 180 / PI
    return RouteCamera(Coordinate(centerLat, (east + west) / 2), zoom)
}
