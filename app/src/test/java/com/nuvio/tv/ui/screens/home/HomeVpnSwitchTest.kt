package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.ui.screens.profile.ProfileResume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeVpnSwitchTest {
    @Test fun `a saved profile is switched without leaving Home`() {
        assertEquals(VpnPress.OWN_ON, vpnPress(ownReady = true, needsLogin = false, ownOn = false, otherVpn = false))
        assertEquals(VpnPress.OWN_OFF, vpnPress(ownReady = true, needsLogin = false, ownOn = true, otherVpn = false))
        assertEquals(VpnPress.SET_UP_LOGIN, vpnPress(ownReady = true, needsLogin = true, ownOn = false, otherVpn = false))
    }

    @Test fun `without one, or while another app's VPN is up, the press goes to PIA`() {
        assertEquals(VpnPress.OPEN_PIA, vpnPress(ownReady = false, needsLogin = false, ownOn = false, otherVpn = false))
        assertEquals(VpnPress.OPEN_PIA, vpnPress(ownReady = true, needsLogin = false, ownOn = false, otherVpn = true))
    }

    @Test fun `the profile in use is kept until the idle limit`() {
        val minute = 60_000L
        assertTrue(ProfileResume.stillHere(leftAt = 5 * minute, now = 10 * minute, limitMinutes = 15))
        assertFalse(ProfileResume.stillHere(leftAt = 5 * minute, now = 20 * minute, limitMinutes = 15))
        assertTrue(ProfileResume.stillHere(leftAt = 5 * minute, now = 900 * minute, limitMinutes = 0))
        // Nothing noted, or noted before the clock started again.
        assertFalse(ProfileResume.stillHere(leftAt = -1, now = minute, limitMinutes = 15))
        assertFalse(ProfileResume.stillHere(leftAt = 5 * minute, now = minute, limitMinutes = 15))
    }
}
