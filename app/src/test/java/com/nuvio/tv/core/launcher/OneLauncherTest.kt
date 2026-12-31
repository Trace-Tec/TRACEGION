package com.nuvio.tv.core.launcher

import com.nuvio.tv.core.launcher.OneLauncher.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class OneLauncherTest {
    @Test fun `there is only ever one launcher open, and the one Home opened stays`() {
        assertEquals(Step.STAY, OneLauncher.step(another = false, byHome = true))
        assertEquals(Step.STAY, OneLauncher.step(another = false, byHome = false))
        assertEquals(Step.TAKE_OVER, OneLauncher.step(another = true, byHome = true))
        assertEquals(Step.HAND_OVER, OneLauncher.step(another = true, byHome = false))
    }
}
