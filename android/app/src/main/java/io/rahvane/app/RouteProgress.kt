package io.rahvane.app

import kotlin.math.abs
import kotlin.math.max

internal data class ProgressEstimate(
    val alongM: Double,
    val remainingM: Double,
    val remainingSeconds: Double,
    val nextStep: Maneuver?,
    val metresToNext: Double?,
    val segmentBased: Boolean = false,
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

    private data class Match(val distance: Double, val along: Double, val point: Coordinate, val heading: Double)

    private fun locate(point: Coordinate, tolerance: Double, heading: Double? = null): Match? {
        val candidates = ArrayList<Match>()
        for (i in 0 until shape.lastIndex) {
            val length = cumulative[i + 1] - cumulative[i]
            if (length <= 0) continue
            val projection = projectSegment(point, shape[i], shape[i + 1])
            if (projection.distanceM > tolerance) continue
            val along = cumulative[i] + projection.fraction * length
            candidates.add(Match(projection.distanceM, along,
                interpolate(shape[i], shape[i + 1], projection.fraction), bearing(shape[i], shape[i + 1])))
        }
        val closest = candidates.minByOrNull { it.distance } ?: return null
        // Do not use direction alone to choose between different branches of a crossing or loop.
        if (candidates.any { it.distance <= closest.distance + 10 &&
                abs(it.along - closest.along) > max(45.0, tolerance * 2) }) return null
        if (heading == null || headingDifference(heading, closest.heading) <= 100) return closest
        return candidates.filter { it.distance <= closest.distance + 5 &&
            abs(it.along - closest.along) <= 20 && headingDifference(heading, it.heading) <= 100 }
            .minByOrNull { it.distance }
    }

    private val steps: List<Pair<Double, Maneuver>> by lazy {
        if (route.maneuvers.size !in 2..1000) emptyList() else {
            val mapped = route.maneuvers.map { step ->
                val along = step.shapeIndex?.takeIf { it in shape.indices &&
                    separation(shape[it], step.location) <= 1 }?.let { cumulative[it] }
                    ?: locate(step.location, 20.0)?.along
                if (along == null) return@lazy emptyList()
                along to step
            }
            if (mapped.zipWithNext().any { (a, b) -> a.first > b.first }) emptyList() else mapped
        }
    }

    private data class Span(val start: Double, val end: Double, val metres: Double, val seconds: Double)

    private val spans: List<Span> by lazy {
        if (steps.size < 2 || steps.first().first > 20 ||
            cumulative.last() - steps.last().first > 20 || steps.first().second.kind != "depart" ||
            steps.last().second.kind != "arrive") return@lazy emptyList()
        val terminal = steps.last().second
        if (terminal.distance > 1 || terminal.durationSeconds == null || terminal.durationSeconds > 1)
            return@lazy emptyList()
        val result = steps.zipWithNext().mapIndexed { i, (a, b) ->
            val start = if (i == 0) 0.0 else a.first
            val end = if (i == steps.size - 2) cumulative.last() else b.first
            val seconds = a.second.durationSeconds ?: return@lazy emptyList()
            val metres = a.second.distance
            if (!seconds.isFinite() || seconds < 0 || !metres.isFinite() || metres < 0 ||
                end <= start || seconds <= 0 || metres <= 0) return@lazy emptyList()
            Span(start, end, metres, seconds)
        }
        val distance = result.sumOf { it.metres }
        val time = result.sumOf { it.seconds }
        if (distance <= 0 || time <= 0 || abs(distance - route.distance) > max(30.0, route.distance * .10) ||
            abs(time - route.duration) > max(3.0, route.duration * .10)) emptyList()
        else result.map { it.copy(metres = it.metres * route.distance / distance, seconds = it.seconds * route.duration / time) }
    }

    fun estimate(
        fix: GpsFix, nowMs: Long, status: RouteStatus, tracked: TrackedFix? = null,
        roads: RoadAmbiguityIndex? = null,
    ): ProgressEstimate? {
        if (status != RouteStatus.NEAR_ROUTE || !freshFix(fix, nowMs)) return null
        val observation = tracked?.takeIf { it.raw == fix }
        val raw = locate(fix.point, fix.accuracyM + 15, observation?.heading) ?: return null
        if (roads?.competingRoad(fix, raw.point, raw.heading) == true) return null
        val smoothed = observation?.position?.let { locate(it, fix.accuracyM + 15, observation?.heading) }
        val along = smoothed?.along?.takeIf { abs(it - raw.along) <= fix.accuracyM } ?: raw.along
        val fraction = (1 - along / cumulative.last()).coerceIn(0.0, 1.0)
        val next = if (route.provider == "valhalla_offline") null else steps.firstOrNull { (position, step) ->
            step.kind != "depart" && position > along + fix.accuracyM
        }
        val remaining = spans.map { span ->
            val share = ((span.end - along) / (span.end - span.start)).coerceIn(0.0, 1.0)
            span.metres * share to span.seconds * share
        }
        return ProgressEstimate(along,
            if (remaining.isEmpty()) route.distance * fraction else remaining.sumOf { it.first },
            if (remaining.isEmpty()) route.duration * fraction else remaining.sumOf { it.second },
            next?.second, next?.let { (it.first - along) * route.distance / cumulative.last() },
            remaining.isNotEmpty())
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
