package io.rahvane.app

import kotlin.math.abs

internal data class LiveCue(val route: Route, val key: Int, val text: String)

/** Foreground anticipatory cues only. A matching shape is not proof of the driven road. */
internal class LiveVoiceGuide {
    private var route: Route? = null
    private var shape: VoiceShape? = null
    private val issued = mutableSetOf<Int>()
    private var evidence: Pair<Int, NavigationSnapshot>? = null
    private var lastSpeech = 0L
    private var issuedAt = 0L

    fun reset() {
        route = null
        shape = null
        issued.clear()
        evidence = null
        lastSpeech = 0L
        issuedAt = 0L
    }

    fun clearEvidence() { evidence = null }

    fun next(state: NavigationSnapshot, nowMs: Long): LiveCue? {
        val current = state.route ?: run { clearEvidence(); return null }
        if (route !== current) {
            reset()
            route = current
            shape = VoiceShape(current)
        }
        val cue = candidate(state, nowMs) ?: run { clearEvidence(); return null }
        if (cue.key in issued) return null
        if (cue.key >= 0) {
            val previous = evidence
            evidence = cue.key to state
            if (previous == null || previous.first != cue.key ||
                state.fixElapsedMs - previous.second.fixElapsedMs !in 1000..8000 ||
                requireNotNull(state.progress).alongM - requireNotNull(previous.second.progress).alongM < 5 ||
                (lastSpeech > 0 && nowMs - lastSpeech < 8000)) return null
        }
        issued += cue.key
        lastSpeech = nowMs
        issuedAt = nowMs
        clearEvidence()
        return cue
    }

    fun current(cue: LiveCue, state: NavigationSnapshot, nowMs: Long): Boolean =
        state.route === cue.route && nowMs - issuedAt in 0..15_000 && candidate(state, nowMs)?.key == cue.key

    private fun candidate(state: NavigationSnapshot, nowMs: Long): LiveCue? {
        val current = state.route ?: return null
        if (route !== current || current.provider != "valhalla_offline") return null
        if (state.phase == NavigationPhase.ARRIVED)
            return LiveCue(current, -2, "به پایان خط مسیر نزدیک شده‌اید. موقعیت مقصد را بررسی کنید.")
        if (state.phase != NavigationPhase.RUNNING) return null
        if (state.rerouting) return LiveCue(current, -1, "مسیر جدید در حال محاسبه است.")
        if (state.status != RouteStatus.NEAR_ROUTE || !state.roadContextChecked ||
            state.fixElapsedMs <= 0 || nowMs - state.fixElapsedMs !in 0..5000 ||
            state.fixAccuracyM !in 1.0..15.0) return null
        val progress = state.progress ?: return null
        val heading = state.heading ?: return null
        val local = shape ?: return null
        return local.upcoming(progress.alongM, heading, state.fixAccuracyM)
    }
}

private class VoiceShape(private val route: Route) {
    private val points = route.geometry
    private val cumulative = DoubleArray(points.size)
    init {
        for (i in 1 until points.size) cumulative[i] = cumulative[i - 1] + separation(points[i - 1], points[i])
    }
    private val indices = route.maneuvers.mapNotNull { it.shapeIndex }.takeIf {
        points.size in 2..20_000 && it.size == route.maneuvers.size && it.size in 2..1000 &&
            it.first() == 0 && it.last() == points.lastIndex &&
            it.all { index -> index in points.indices } &&
            it.zipWithNext().all { (a,b) -> a < b } &&
            route.maneuvers.first().kind == "depart" && route.maneuvers.last().kind == "arrive" &&
            route.maneuvers.zip(it).all { (step,index) -> separation(step.location, points[index]) <= 1 }
    }

    private fun pointAt(distance: Double): Coordinate {
        val target = distance.coerceIn(0.0, cumulative.last())
        val i = cumulative.binarySearch(target)
        if (i >= 0) return points[i]
        val end = (-i - 1).coerceIn(1, points.lastIndex)
        return interpolate(points[end - 1], points[end],
            (target - cumulative[end - 1]) / (cumulative[end] - cumulative[end - 1]))
    }

    fun upcoming(along: Double, heading: Double, accuracy: Double): LiveCue? {
        val ordered = indices ?: return null
        if (!along.isFinite() || !heading.isFinite() || along !in 0.0..cumulative.last()) return null
        val before = pointAt(along - 10)
        val after = pointAt(along + 10)
        if (separation(before, after) < 8 || headingDifference(heading, bearing(before, after)) > 40) return null
        // Never skip an unsupported intermediate maneuver to announce a later one.
        val index = ordered.indices.firstOrNull { it > 0 && cumulative[ordered[it]] > along } ?: return null
        val step = route.maneuvers[index]
        val target = cumulative[ordered[index]]
        val remaining = target - along
        if (remaining < maxOf(35.0, accuracy * 3) || remaining > 120 || step.kind != "turn") return null
        val center = points[ordered[index]]
        val approach = pointAt(target - 20)
        val departure = pointAt(target + 20)
        if (separation(approach, center) < 10 || separation(center, departure) < 10) return null
        val angle = ((bearing(center, departure) - bearing(approach, center) + 540) % 360) - 180
        if (abs(angle) !in 35.0..145.0) return null
        val side = when {
            angle > 0 && step.modifier == "right" -> "راست"
            angle < 0 && step.modifier == "left" -> "چپ"
            else -> return null
        }
        // An approximate early cue, not an imperative to turn at the current position.
        return LiveCue(route, index, "کمی جلوتر، طبق مسیر پیشنهادی، گردش به $side پیش‌بینی شده است.")
    }
}
