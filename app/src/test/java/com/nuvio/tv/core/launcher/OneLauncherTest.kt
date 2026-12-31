package com.nuvio.tv.core.launcher

import com.nuvio.tv.core.launcher.OneLauncher.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class OneLauncherTest {
    private fun step(another: Boolean = false, byHome: Boolean = false, plain: Boolean = false, isHome: Boolean = true, restored: Boolean = false) =
        OneLauncher.step(another, byHome, plain, isHome, restored)

    @Test fun `there is only ever one launcher open`() {
        assertEquals(Step.TAKE_OVER, step(another = true, byHome = true))
        assertEquals(Step.HAND_OVER, step(another = true, plain = true))
        assertEquals(Step.HAND_OVER, step(another = true))
    }

    @Test fun `opened by its icon it opens as Home, so the Home button finds it`() {
        assertEquals(Step.OPEN_AS_HOME, step(plain = true))
        assertEquals("not the TV's Home app", Step.STAY, step(plain = true, isHome = false))
        assertEquals("put back by Android", Step.STAY, step(plain = true, restored = true))
        assertEquals(Step.STAY, step(byHome = true))
        assertEquals("a link", Step.STAY, step())
    }
}
