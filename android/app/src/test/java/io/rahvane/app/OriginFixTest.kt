package io.rahvane.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OriginFixTest {
    private val now = 30_000_000_000L

    @Test fun acceptsFreshBoundedFixAndRejectsFutureOrStaleFix() {
        val expected = Coordinate(36.84, 54.43)
        assertEquals(expected, originFromFix(36.84, 54.43, 100.0f, now - 15_000_000_000L, now))
        assertNull(originFromFix(36.84, 54.43, 8.0f, now - 15_000_000_001L, now))
        assertNull(originFromFix(36.84, 54.43, 8.0f, now + 1, now))
        assertNull(originFromFix(36.84, 54.43, 8.0f, 0, now))
    }

    @Test fun rejectsNonFiniteOutOfBoundsAndInaccurateFixes() {
        for (accuracy in listOf(-1f, 100.1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertNull(originFromFix(36.84, 54.43, accuracy, now, now))
        }
        assertNull(originFromFix(Double.NaN, 54.43, 8.0f, now, now))
        assertNull(originFromFix(91.0, 54.43, 8.0f, now, now))
        assertNull(originFromFix(36.84, Double.NEGATIVE_INFINITY, 8.0f, now, now))
        assertNull(originFromFix(36.84, 181.0, 8.0f, now, now))
    }
}
