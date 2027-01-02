package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VpnSpeedTestTest {
    @Test
    fun bytesBecomeMegabitsASecond() {
        assertEquals(80.0, VpnSpeedTest.mbps(10_000_000, 1_000)!!, 0.001)
        assertNull(VpnSpeedTest.mbps(0, 1_000))
        assertEquals("80", VpnSpeedTest.words(80.0))
        assertEquals(3, VpnSpeedTest.words(4.24).length)
    }

    @Test
    fun itSaysWhatTheSpeedIsGoodFor() {
        assertEquals(R.string.vpn_speed_4k, VpnSpeedTest.goodFor(84.0))
        assertEquals(R.string.vpn_speed_hd, VpnSpeedTest.goodFor(12.0))
        assertEquals(R.string.vpn_speed_slow, VpnSpeedTest.goodFor(3.0))
    }
}
