package io.rahvane.app

import org.junit.Assert.*
import org.junit.Test

class ForegroundSessionTest {
    @Test fun freshnessExpiresFromFixTimeNotDeliveryTime() {
        val fix = 20_000_000_000L
        val deadline = 30_000_000_000L
        assertEquals(deadline, previewFixDeadlineNs(fix, deadline - 1L, 30f))
        assertNull(previewFixDeadlineNs(fix, deadline, 8f))
        assertNull(previewFixDeadlineNs(fix, fix - 1L, 8f))
        assertNull(previewFixDeadlineNs(0L, fix, 8f))
        assertNull(previewFixDeadlineNs(fix, fix, Float.NaN))
        assertNull(previewFixDeadlineNs(fix, fix, 0f))
        assertNull(previewFixDeadlineNs(fix, fix, 30.1f))
        assertNull(previewFixDeadlineNs(Long.MAX_VALUE, Long.MAX_VALUE, 8f))
    }

    @Test fun oldCallbacksCannotReachAReplacementSession() {
        val session = ForegroundSession<Int>()
        val samples = mutableListOf<Int>()
        val listeners = mutableListOf<(Int) -> Unit>()
        var cancellations = 0
        fun register(callback: (Int) -> Unit): () -> Unit {
            listeners += callback
            return { cancellations++ }
        }
        session.start(::register) { samples.add(it) }
        session.start(::register) { samples.add(it) }
        assertEquals(1, listeners.size)
        listeners[0](1)
        session.stop()
        session.stop()
        assertFalse(session.isActive)
        listeners[0](2)
        session.start(::register) { samples.add(it) }
        listeners[0](3)
        listeners[1](4)
        session.stop()
        assertEquals(listOf(1, 4), samples)
        assertEquals(2, cancellations)
    }

    @Test fun stopDuringRegistrationUnregistersAndFailureAllowsRetry() {
        val session = ForegroundSession<Int>()
        var cancellations = 0
        session.start({ callback ->
            val unregister: () -> Unit = { cancellations++ }
            callback(1)
            unregister
        }) { session.stop() }
        assertFalse(session.isActive)
        assertEquals(1, cancellations)
        assertThrows(SecurityException::class.java) {
            session.start({ throw SecurityException("permission changed") }) { }
        }
        assertFalse(session.isActive)
        session.start({ { cancellations++ } }) { }
        assertTrue(session.isActive)
        session.stop()
        assertEquals(2, cancellations)
    }
}
