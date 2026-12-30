package com.nuvio.tv.updater

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateOptimizeLaterTest {
    @Test fun `only the update that is now installed is compiled`() {
        assertTrue(UpdateOptimizeLater.isDue("v1.3.12", "1.3.12", optimize = true))
        // Noted, but the install was turned down: the old version is still here.
        assertFalse(UpdateOptimizeLater.isDue("v1.3.12", "1.3.11", optimize = true))
        assertFalse(UpdateOptimizeLater.isDue(null, "1.3.12", optimize = true))
        assertFalse(UpdateOptimizeLater.isDue("v1.3.12", "1.3.12", optimize = false))
    }
}
