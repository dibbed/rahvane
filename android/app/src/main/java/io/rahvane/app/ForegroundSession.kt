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

private const val PREVIEW_FIX_WINDOW_NS = 10_000_000_000L

internal fun previewFixDeadlineNs(fixElapsedNs: Long, nowElapsedNs: Long, accuracyMeters: Float): Long? {
    if (fixElapsedNs <= 0L || fixElapsedNs > nowElapsedNs ||
        fixElapsedNs > Long.MAX_VALUE - PREVIEW_FIX_WINDOW_NS ||
        !accuracyMeters.isFinite() || accuracyMeters <= 0f || accuracyMeters > 30f
    ) return null
    val deadline = fixElapsedNs + PREVIEW_FIX_WINDOW_NS
    return deadline.takeIf { nowElapsedNs < it }
}
