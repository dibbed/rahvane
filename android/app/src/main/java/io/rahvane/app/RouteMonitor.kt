package io.rahvane.app

import kotlin.math.*

data class GpsFix(val point: Coordinate, val accuracyM: Double, val elapsedMs: Long)

enum class RouteStatus { UNCERTAIN, NEAR_ROUTE, OFF_ROUTE }

private const val EARTH_RADIUS_M = 6_371_008.8
private const val MAX_FIX_AGE_MS = 10_000L
private const val MAX_ACCURACY_M = 30.0

private fun lonDelta(degrees: Double) = ((degrees + 180) % 360 + 360) % 360 - 180

internal fun separation(a: Coordinate, b: Coordinate): Double {
    val lat = Math.toRadians(b.lat - a.lat)
    val lon = Math.toRadians(lonDelta(b.lon - a.lon))
    val h = sin(lat / 2).pow(2) + cos(Math.toRadians(a.lat)) *
        cos(Math.toRadians(b.lat)) * sin(lon / 2).pow(2)
    return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
}

internal data class SegmentProjection(val distanceM: Double, val fraction: Double)

internal fun projectSegment(point: Coordinate, a: Coordinate, b: Coordinate): SegmentProjection {
    val metres = EARTH_RADIUS_M * PI / 180
    val scale = metres * cos(Math.toRadians(point.lat))
    val ax = lonDelta(a.lon - point.lon) * scale
    val ay = (a.lat - point.lat) * metres
    val dx = lonDelta(b.lon - a.lon) * scale
    val dy = (b.lat - a.lat) * metres
    val squared = dx * dx + dy * dy
    val fraction = if (squared == 0.0) 0.0 else (-(ax * dx + ay * dy) / squared).coerceIn(0.0, 1.0)
    return SegmentProjection(hypot(ax + fraction * dx, ay + fraction * dy), fraction)
}

fun distanceToRoute(point: Coordinate, shape: List<Coordinate>): Double {
    require(shape.size >= 2)
    return (0 until shape.lastIndex).minOf { i ->
        projectSegment(point, shape[i], shape[i + 1]).distanceM
    }
}

fun freshFix(fix: GpsFix, nowMs: Long) =
    fix.accuracyM.isFinite() && fix.accuracyM in 0.0..MAX_ACCURACY_M &&
        nowMs - fix.elapsedMs in 0..MAX_FIX_AGE_MS

class RouteMonitor(private val shape: List<Coordinate>) {
    init { require(shape.size in 2..20_000) }

    private var last: GpsFix? = null
    private var firstOutside: Long? = null
    private var outsideCount = 0

    fun resetEvidence() {
        firstOutside = null
        outsideCount = 0
    }

    fun update(fix: GpsFix, nowMs: Long): RouteStatus {
        if (!freshFix(fix, nowMs)) {
            resetEvidence()
            return RouteStatus.UNCERTAIN
        }
        last?.let { previous ->
            val gap = fix.elapsedMs - previous.elapsedMs
            if (gap <= 0 || (gap <= 15_000 &&
                separation(previous.point, fix.point) > gap / 1000.0 * 55 + previous.accuracyM + fix.accuracyM)) {
                resetEvidence()
                return RouteStatus.UNCERTAIN
            }
            if (gap > 15_000) resetEvidence()
        }
        last = fix
        val distance = distanceToRoute(fix.point, shape)
        if (distance <= fix.accuracyM + 15) {
            resetEvidence()
            return RouteStatus.NEAR_ROUTE
        }
        if (distance < max(60.0, 2 * fix.accuracyM + 30)) {
            resetEvidence()
            return RouteStatus.UNCERTAIN
        }
        if (firstOutside == null) firstOutside = fix.elapsedMs
        outsideCount++
        return if (outsideCount >= 3 && fix.elapsedMs - firstOutside!! >= 6_000)
            RouteStatus.OFF_ROUTE else RouteStatus.UNCERTAIN
    }
}

class RerouteGate {
    private var lastAttempt: Long? = null

    fun admit(status: RouteStatus, fix: GpsFix, nowMs: Long): Boolean {
        if (status != RouteStatus.OFF_ROUTE || !freshFix(fix, nowMs)) return false
        if (lastAttempt?.let { nowMs - it < 30_000 } == true) return false
        lastAttempt = nowMs
        return true
    }
}
