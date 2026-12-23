package edu.hbpu.hub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {
    @Test fun parsesClockTimes() {
        assertEquals(420, LibTime.parseClock("07:00"))
        assertEquals(1320, LibTime.parseClock("22:00:00"))
        assertEquals("07:05", LibTime.formatClock(425))
        assertEquals(null, LibTime.parseClock("25:00"))
    }
    @Test fun detectsOverlap() {
        assertTrue(LibTime.overlap(420, 480, 450, 540))
        assertFalse(LibTime.overlap(420, 480, 480, 540))
        assertFalse(LibTime.overlap(600, 660, 420, 480))
    }
}
