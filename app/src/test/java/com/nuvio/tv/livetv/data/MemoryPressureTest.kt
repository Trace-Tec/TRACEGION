package com.nuvio.tv.livetv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryPressureTest {
    @Test fun `lets go before the TV is out of memory, not while it has room`() {
        val mb = 1024L * 1024
        assertEquals(false, MemoryPressure.runningOut(low = false, free = 400 * mb, threshold = 150 * mb))
        assertEquals(true, MemoryPressure.runningOut(low = false, free = 200 * mb, threshold = 150 * mb))
        assertEquals(true, MemoryPressure.runningOut(low = true, free = 400 * mb, threshold = 150 * mb))
        assertEquals(false, MemoryPressure.runningOut(low = false, free = 10 * mb, threshold = 0))
    }
}
