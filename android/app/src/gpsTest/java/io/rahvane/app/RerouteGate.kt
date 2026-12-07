package io.rahvane.app

class RerouteGate {
    private var lastAttempt: Long? = null

    fun admit(status: RouteStatus, fix: GpsFix, nowMs: Long): Boolean {
        if (status != RouteStatus.OFF_ROUTE || !freshFix(fix, nowMs)) return false
        if (lastAttempt?.let { nowMs - it < 30_000 } == true) return false
        lastAttempt = nowMs
        return true
    }
}
