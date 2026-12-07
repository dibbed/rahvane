package io.rahvane.app

import org.junit.Assert.*
import org.junit.Test

class RouteOperationTest {
    @Test fun onlyCurrentForegroundOperationCanPublish() {
        val gate = RouteOperationGate()
        val first = requireNotNull(gate.begin(RouteOperation.PLANNING))
        assertEquals(RouteOperation.PLANNING, gate.phase)
        assertNull(gate.begin(RouteOperation.REROUTING))
        gate.retire()
        assertFalse(gate.finish(first, true))
        val next = requireNotNull(gate.begin(RouteOperation.REROUTING))
        assertFalse(gate.finish(first, true))
        assertEquals(RouteOperation.REROUTING, gate.phase)
        assertFalse(gate.finish(next, false))
        assertNull(gate.phase)
        val third = requireNotNull(gate.begin(RouteOperation.PLANNING))
        assertTrue(gate.finish(third, true))
        assertFalse(gate.finish(third, true))
    }
}
