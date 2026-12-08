package io.rahvane.app

internal enum class RouteOperation { PLANNING, REROUTING }

/** Main-thread tickets; a retired computation may finish but cannot publish its route. */
internal class RouteOperationGate {
    internal class Ticket(val phase: RouteOperation)
    private var active: Ticket? = null
    val phase get() = active?.phase

    fun begin(phase: RouteOperation): Ticket? {
        if (active != null) return null
        return Ticket(phase).also { active = it }
    }

    fun retire() { active = null }

    fun finish(ticket: Ticket, foreground: Boolean): Boolean {
        if (active !== ticket) return false
        active = null
        return foreground
    }
}
