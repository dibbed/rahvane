package io.rahvane.app

import kotlin.math.abs
import kotlin.math.max

data class NextCue(val index: Int, val maneuver: Maneuver, val remainingM: Double)

class RouteProgress(private val shape: List<Coordinate>, private val steps: List<Maneuver>) {
    private val valid = shape.size in 2..20_000 && steps.size in 2..1000 &&
        steps.first().shapeIndex == 0 && steps.last().location == shape.last() &&
        steps.all { step -> step.shapeIndex?.let { it in shape.indices && shape[it] == step.location } == true } &&
        steps.zipWithNext().all { (a, b) -> a.shapeIndex!! < b.shapeIndex!! }
    private val distances = if (valid) DoubleArray(shape.size).also { result ->
        for (i in 1 until shape.size) result[i] = result[i - 1] + separation(shape[i - 1], shape[i])
    } else DoubleArray(0)
    private var lastAlong: Double? = null
    private var lastTime: Long? = null
    private var advancing = false

    fun reset() {
        lastAlong = null
        lastTime = null
        advancing = false
    }

    fun update(fix: GpsFix, nowMs: Long, status: RouteStatus): NextCue? {
        if (!valid || status != RouteStatus.NEAR_ROUTE || !freshFix(fix, nowMs)) {
            reset()
            return null
        }
        val candidates = (0 until shape.lastIndex).mapNotNull { i ->
            val length = distances[i + 1] - distances[i]
            if (length <= 0) null else {
                val projection = projectSegment(fix.point, shape[i], shape[i + 1])
                if (projection.distanceM > fix.accuracyM + 15) null else
                    projection.distanceM to (distances[i] + length * projection.fraction)
            }
        }
        val best = candidates.minByOrNull { it.first }
        if (best == null || candidates.any {
            it.first <= best.first + fix.accuracyM + 5 &&
                abs(it.second - best.second) > max(50.0, 3 * fix.accuracyM)
        }) {
            reset()
            return null
        }
        val along = best.second
        val previous = lastAlong
        val gap = lastTime?.let { fix.elapsedMs - it }
        lastAlong = along
        lastTime = fix.elapsedMs
        if (previous == null || gap == null || gap !in 1..15_000 ||
            along < previous - max(10.0, fix.accuracyM) ||
            along - previous > gap / 1000.0 * 55 + 2 * fix.accuracyM) {
            advancing = false
            return null
        }
        if (along - previous >= max(8.0, fix.accuracyM)) advancing = true
        if (!advancing) return null
        val uncertainty = max(15.0, 2 * fix.accuracyM)
        for ((index, step) in steps.withIndex()) {
            if (index == 0) continue
            val remaining = distances[step.shapeIndex!!] - along
            if (abs(remaining) <= uncertainty) return null
            if (remaining > uncertainty) return NextCue(index, step, remaining)
        }
        return null
    }
}
