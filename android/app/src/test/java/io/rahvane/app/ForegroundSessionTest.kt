package io.rahvane.app

import org.junit.Assert.*
import org.junit.Test

class ForegroundSessionTest {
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
