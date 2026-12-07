package io.rahvane.app

internal enum class NavigationPhase { IDLE, RUNNING, PAUSED, ARRIVED }

internal data class NavigationSnapshot(
    val phase: NavigationPhase = NavigationPhase.IDLE,
    val route: Route? = null,
    val status: RouteStatus = RouteStatus.UNCERTAIN,
    val progress: ProgressEstimate? = null,
    val pending: Pair<Route, GpsFix>? = null,
    val heading: Double? = null,
    val roadContextChecked: Boolean = false,
)

/** Foreground-only session. The activity owns registration and lifecycle, not this state. */
internal class NavigationSession {
    var snapshot = NavigationSnapshot()
        private set
    private var monitor: RouteMonitor? = null
    private var progress: RouteProgress? = null
    private var gate = OneShotRerouteGate(false)
    private var track = GpsTrack()
    private var roadContext: RoadAmbiguityIndex? = null
    private var startedMs = 0L
    private var arrivalStart: Long? = null
    private var arrivalCount = 0
    private var arrivalLast = 0L

    fun start(route: Route, nowMs: Long, autoReroute: Boolean, roads: RoadAmbiguityIndex? = null) {
        require(nowMs > 0)
        val estimator = RouteProgress(route)
        monitor = RouteMonitor(route.geometry)
        progress = estimator
        gate = OneShotRerouteGate(autoReroute)
        track = GpsTrack()
        roadContext = roads
        startedMs = nowMs
        clearArrival()
        snapshot = NavigationSnapshot(NavigationPhase.RUNNING, route, roadContextChecked = roads != null)
    }

    fun pause() {
        if (snapshot.phase != NavigationPhase.RUNNING) return
        invalidate()
        snapshot = snapshot.copy(phase = NavigationPhase.PAUSED)
        monitor = null
    }

    fun resume(route: Route, nowMs: Long): Boolean {
        if (snapshot.phase != NavigationPhase.PAUSED || snapshot.route !== route || nowMs <= 0) return false
        monitor = RouteMonitor(route.geometry)
        startedMs = nowMs
        snapshot = snapshot.copy(phase = NavigationPhase.RUNNING)
        return true
    }

    fun stop() {
        snapshot = NavigationSnapshot()
        monitor = null
        progress = null
        gate = OneShotRerouteGate(false)
        track = GpsTrack()
        roadContext = null
        clearArrival()
    }

    fun invalidate(resetTrack: Boolean = true) {
        if (snapshot.phase != NavigationPhase.RUNNING) return
        monitor?.resetEvidence()
        if (resetTrack) track.reset()
        clearArrival()
        snapshot = snapshot.copy(status = RouteStatus.UNCERTAIN, progress = null, pending = null, heading = null)
    }

    fun discardReroute() {
        snapshot = snapshot.copy(pending = null)
    }

    private fun clearArrival() {
        arrivalStart = null
        arrivalCount = 0
        arrivalLast = 0
    }

    fun update(fix: GpsFix, nowMs: Long) {
        if (snapshot.phase != NavigationPhase.RUNNING) return
        if (fix.elapsedMs < startedMs || !freshFix(fix, nowMs)) {
            invalidate()
            return
        }
        val tracked = track.accept(fix, nowMs)
        if (tracked == null) {
            invalidate(resetTrack = false)
            return
        }
        val route = requireNotNull(snapshot.route)
        val proximity = requireNotNull(monitor).update(fix, nowMs)
        val estimate = progress?.estimate(fix, nowMs, proximity, tracked, roadContext)
        val status = if (proximity == RouteStatus.NEAR_ROUTE && estimate == null) RouteStatus.UNCERTAIN else proximity
        // Arrival is only a geometrical candidate. Do not infer the driven street or direction.
        if (estimate != null && estimate.remainingM <= 40 &&
            separation(fix.point, route.geometry.last()) + fix.accuracyM <= 40) {
            if (arrivalLast > 0 && fix.elapsedMs - arrivalLast > 10_000) clearArrival()
            if (arrivalStart == null) arrivalStart = fix.elapsedMs
            arrivalCount++
            arrivalLast = fix.elapsedMs
            if (arrivalCount >= 3 && fix.elapsedMs - requireNotNull(arrivalStart) >= 6000) {
                snapshot = NavigationSnapshot(NavigationPhase.ARRIVED, route, status)
                monitor = null
                progress = null
                track.reset()
                roadContext = null
                clearArrival()
                return
            }
        } else clearArrival()
        val pending = if (gate.accept(status, fix, nowMs, true)) route to fix else null
        snapshot = snapshot.copy(status = status, progress = estimate, pending = pending, heading = tracked.heading)
    }
}
