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
    val rerouting: Boolean = false,
    val fixElapsedMs: Long = 0L,
    val fixAccuracyM: Double = 0.0,
)

/** Foreground-only session. The activity owns registration and lifecycle, not this state. */
internal class NavigationSession {
    var snapshot = NavigationSnapshot()
        private set
    private var monitor: RouteMonitor? = null
    private var progress: RouteProgress? = null
    private var gate = ReroutePolicy(false)
    private var track = GpsTrack()
    private var activeReroute: RerouteTicket? = null
    private var latestFix: GpsFix? = null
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
        gate = ReroutePolicy(autoReroute)
        track = GpsTrack()
        activeReroute = null
        latestFix = null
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
        gate = ReroutePolicy(false)
        track = GpsTrack()
        activeReroute = null
        latestFix = null
        roadContext = null
        clearArrival()
    }

    fun invalidate(resetTrack: Boolean = true) {
        if (snapshot.phase != NavigationPhase.RUNNING) return
        monitor?.resetEvidence()
        if (resetTrack) track.reset()
        latestFix = null
        activeReroute = null
        clearArrival()
        snapshot = snapshot.copy(status = RouteStatus.UNCERTAIN, progress = null, pending = null, heading = null, rerouting = false, fixElapsedMs = 0L, fixAccuracyM = 0.0)
    }

    fun discardReroute() {
        snapshot = snapshot.copy(pending = null)
    }

    fun beginReroute(pending: Pair<Route, GpsFix>, nowMs: Long): RerouteTicket? {
        if (snapshot.phase != NavigationPhase.RUNNING || activeReroute != null ||
            snapshot.pending !== pending || snapshot.route !== pending.first ||
            snapshot.status != RouteStatus.OFF_ROUTE || !freshFix(pending.second, nowMs)) return null
        return RerouteTicket(pending.first, pending.second).also {
            activeReroute = it
            snapshot = snapshot.copy(pending = null, rerouting = true, progress = null)
        }
    }

    fun finishReroute(ticket: RerouteTicket, replacement: Route?, destination: Coordinate, nowMs: Long): Boolean {
        if (activeReroute !== ticket || snapshot.phase != NavigationPhase.RUNNING ||
            snapshot.route !== ticket.route) return false
        activeReroute = null
        snapshot = snapshot.copy(rerouting = false)
        val fix = latestFix
        val valid = replacement?.takeIf {
            fix != null && snapshot.status == RouteStatus.OFF_ROUTE && freshFix(fix, nowMs) &&
                separation(fix.point, ticket.sample.point) <= 100 &&
                it.provider == "valhalla_offline" && it.geometry.size in 2..20_000 &&
                separation(it.geometry.first(), ticket.sample.point) <= 100 &&
                separation(it.geometry.last(), destination) <= 100 &&
                distanceToRoute(fix.point, it.geometry) <= fix.accuracyM + 15
        }
        val estimator = valid?.let { runCatching { RouteProgress(it) }.getOrNull() }
        if (valid == null || estimator == null) {
            gate.failed(nowMs)
            monitor?.resetEvidence()
            return false
        }
        gate.succeeded(nowMs)
        monitor = RouteMonitor(valid.geometry)
        progress = estimator
        clearArrival()
        snapshot = NavigationSnapshot(NavigationPhase.RUNNING, valid, roadContextChecked = roadContext != null)
        return true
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
        latestFix = fix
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
                activeReroute = null
                latestFix = null
                monitor = null
                progress = null
                track.reset()
                roadContext = null
                clearArrival()
                return
            }
        } else clearArrival()
        // A pending ticket is kept only while departure evidence stays valid.
        if (status != RouteStatus.OFF_ROUTE) activeReroute = null
        val pending = if (status == RouteStatus.OFF_ROUTE && activeReroute == null) {
            snapshot.pending?.takeIf { freshFix(it.second, nowMs) }
                ?: if (gate.reserve(nowMs)) route to fix else null
        } else null
        snapshot = snapshot.copy(status = status, progress = estimate, pending = pending, heading = tracked.heading, rerouting = activeReroute != null,
            fixElapsedMs = fix.elapsedMs, fixAccuracyM = fix.accuracyM)
    }
}
