package io.rahvane.app

/** Bounds work even when a session repeatedly leaves the route or the engine fails. */
internal class ReroutePolicy(private val armed: Boolean) {
    private var attempts = 0
    private var failures = 0
    private var nextMs = 0L
    fun reserve(nowMs: Long): Boolean {
        if (!armed || attempts >= 6 || nowMs <= 0 || nowMs < nextMs) return false
        attempts++
        nextMs = nowMs + 30_000
        return true
    }
    fun failed(nowMs: Long) {
        failures = minOf(failures + 1, 3)
        nextMs = maxOf(nextMs, nowMs + (30_000L shl (failures - 1)))
    }
    fun succeeded(nowMs: Long) {
        failures = 0
        nextMs = maxOf(nextMs, nowMs + 30_000)
    }
}

internal class RerouteTicket(val route: Route, val sample: GpsFix)
