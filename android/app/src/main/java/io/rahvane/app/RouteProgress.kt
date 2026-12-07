package io.rahvane.app

import kotlin.math.abs
import kotlin.math.max

internal data class ProgressEstimate(
    val alongM: Double,
    val remainingM: Double,
    val remainingSeconds: Double,
    val nextStep: Maneuver?,
    val metresToNext: Double?,
)

internal class RouteProgress(private val route: Route) {
    private val shape = route.geometry
    private val cumulative = DoubleArray(shape.size)
    init {
        require(shape.size in 2..20_000)
        for (i in 1 until shape.size) cumulative[i] = cumulative[i - 1] + separation(shape[i - 1], shape[i])
        require(cumulative.last() > 0 && route.distance.isFinite() && route.distance > 0 &&
            route.duration.isFinite() && route.duration > 0)
    }

    private fun locate(point: Coordinate, tolerance: Double): Double? {
        var best = Double.POSITIVE_INFINITY
        var position = 0.0
        val candidates = ArrayList<Pair<Double, Double>>()
        for (i in 0 until shape.lastIndex) {
            val projection = projectSegment(point, shape[i], shape[i + 1])
            val along = cumulative[i] + projection.fraction * (cumulative[i + 1] - cumulative[i])
            if (projection.distanceM < best) {
                best = projection.distanceM
                position = along
            }
            if (projection.distanceM <= tolerance) candidates.add(projection.distanceM to along)
        }
        if (best > tolerance) return null
        // At crossings or adjacent parallel sections a nearest line alone cannot identify progress.
        if (candidates.any { (distance, along) ->
            distance <= best + 10 && abs(along - position) > max(45.0, tolerance * 2)
        }) return null
        return position
    }

    private val steps: List<Pair<Double, Maneuver>> by lazy {
        if (route.provider == "valhalla_offline" || route.maneuvers.size !in 2..100) emptyList() else {
            val mapped = route.maneuvers.map { step ->
                val along = step.shapeIndex?.takeIf { it in shape.indices &&
                    separation(shape[it], step.location) <= 1 }?.let { cumulative[it] }
                    ?: locate(step.location, 20.0)
                if (along == null) return@lazy emptyList()
                along to step
            }
            if (mapped.zipWithNext().any { (a, b) -> a.first > b.first }) emptyList() else mapped
        }
    }

    fun estimate(fix: GpsFix, nowMs: Long, status: RouteStatus): ProgressEstimate? {
        if (status != RouteStatus.NEAR_ROUTE || !freshFix(fix, nowMs)) return null
        val along = locate(fix.point, fix.accuracyM + 15) ?: return null
        val fraction = (1 - along / cumulative.last()).coerceIn(0.0, 1.0)
        val next = steps.firstOrNull { (position, step) ->
            step.kind != "depart" && position > along + fix.accuracyM
        }
        return ProgressEstimate(along, route.distance * fraction, route.duration * fraction,
            next?.second, next?.let { (it.first - along) * route.distance / cumulative.last() })
    }
}

/** At most one reroute in an explicitly armed, foreground preview. */
internal class OneShotRerouteGate(private val armed: Boolean) {
    private var used = false
    fun accept(status: RouteStatus, fix: GpsFix, nowMs: Long, foreground: Boolean): Boolean {
        if (!armed || used || !foreground || status != RouteStatus.OFF_ROUTE || !freshFix(fix, nowMs)) return false
        used = true
        return true
    }
}

internal fun gpsIntervalMs(batterySaver: Boolean) = if (batterySaver) 5_000L else 2_000L
internal fun gpsDistanceM(batterySaver: Boolean) = if (batterySaver) 5f else 0f
