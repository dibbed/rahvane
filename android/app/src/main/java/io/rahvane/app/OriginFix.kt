package io.rahvane.app

private const val MAX_ORIGIN_FIX_AGE_NS = 15_000_000_000L

internal fun originFromFix(
    latitude: Double,
    longitude: Double,
    accuracyMeters: Float,
    fixElapsedNs: Long,
    nowElapsedNs: Long,
): Coordinate? {
    if (fixElapsedNs <= 0 || fixElapsedNs > nowElapsedNs ||
        nowElapsedNs - fixElapsedNs > MAX_ORIGIN_FIX_AGE_NS ||
        accuracyMeters !in 0f..100f || latitude !in -90.0..90.0 || longitude !in -180.0..180.0
    ) return null
    return Coordinate(latitude, longitude)
}
