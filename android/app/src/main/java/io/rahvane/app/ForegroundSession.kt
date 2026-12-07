package io.rahvane.app

/** Owns one registration on the main thread and ignores callbacks from retired registrations. */
internal class ForegroundSession<T> {
    private class Ticket(var unregister: (() -> Unit)? = null)
    private var active: Ticket? = null
    val isActive: Boolean get() = active != null

    fun start(register: ((T) -> Unit) -> (() -> Unit), consume: (T) -> Unit) {
        if (isActive) return
        val ticket = Ticket()
        active = ticket
        val unregister = try {
            register { value -> if (active === ticket) consume(value) }
        } catch (error: RuntimeException) {
            if (active === ticket) active = null
            throw error
        }
        if (active === ticket) ticket.unregister = unregister else unregister()
    }

    fun stop() {
        val ticket = active
        active = null
        ticket?.unregister?.invoke()
    }
}
