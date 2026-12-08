package io.rahvane.app

import kotlin.math.*

internal fun headingDifference(a: Double, b: Double): Double =
    abs(((a - b + 180) % 360 + 360) % 360 - 180)

internal fun bearing(a: Coordinate, b: Coordinate): Double {
    val first = Math.toRadians(a.lat)
    val second = Math.toRadians(b.lat)
    val delta = Math.toRadians(((b.lon - a.lon + 180) % 360 + 360) % 360 - 180)
    return (Math.toDegrees(atan2(sin(delta) * cos(second),
        cos(first) * sin(second) - sin(first) * cos(second) * cos(delta))) + 360) % 360
}

internal fun interpolate(a: Coordinate, b: Coordinate, fraction: Double): Coordinate {
    val delta = ((b.lon - a.lon + 180) % 360 + 360) % 360 - 180
    val lon = ((a.lon + delta * fraction + 180) % 360 + 360) % 360 - 180
    return Coordinate(a.lat + (b.lat - a.lat) * fraction, lon)
}

internal data class TrackedFix(val raw: GpsFix, val position: Coordinate, val heading: Double?)

/** Only smooth motion smaller than the reported error. Never reduce reported accuracy. */
internal class GpsTrack {
    private var last: TrackedFix? = null
    private var previousTime = 0L

    fun reset() {
        last = null
        // Keep the monotonic sample floor, even when evidence has expired.
    }

    fun accept(raw: GpsFix, nowMs: Long): TrackedFix? {
        if (!freshFix(raw, nowMs) || raw.elapsedMs <= previousTime) return null
        val previous = last
        val gap = raw.elapsedMs - previousTime
        previousTime = raw.elapsedMs
        if (previous == null || gap > 10_000) {
            return TrackedFix(raw, raw.point, null).also { last = it }
        }
        val displacement = separation(previous.raw.point, raw.point)
        val uncertainty = previous.raw.accuracyM + raw.accuracyM
        if (displacement > gap / 1000.0 * 55 + uncertainty) {
            // Keep the last accepted position as the reference for the next sample.
            previousTime = previous.raw.elapsedMs
            return null
        }
        val heading = if (displacement > max(12.0, uncertainty)) bearing(previous.raw.point, raw.point) else null
        val position = if (heading == null && separation(previous.position, raw.point) <= raw.accuracyM) {
            interpolate(previous.position, raw.point, 0.5)
        } else raw.point
        return TrackedFix(raw, position, heading).also { last = it }
    }
}
