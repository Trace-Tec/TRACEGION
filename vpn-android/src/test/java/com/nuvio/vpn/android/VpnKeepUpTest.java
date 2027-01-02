package com.nuvio.vpn.android;

import static org.junit.Assert.*;

import java.util.Collections;
import java.util.List;
import org.junit.Test;

public final class VpnKeepUpTest {
    private static final List<HomeBypassRoutes.Cidr> NONE = Collections.emptyList();
    private static List<HomeBypassRoutes.Cidr> lan(String cidr) { return Collections.singletonList(HomeBypassRoutes.parseCidr(cidr)); }

    @Test public void aLookThatFindsNothingDropsNothing() {
        VpnKeepUp keep = new VpnKeepUp();
        for (int i = 0; i < 100; i++) assertFalse(keep.lanMoved(lan("192.168.1.0/24"), NONE, true));
        // Neither does another network seen in passing.
        for (int i = 0; i < 100; i++) assertFalse(keep.lanMoved(lan("192.168.1.0/24"), i % 5 == 0 ? lan("192.168.1.0/24") : lan("192.168.7.0/24"), true));
    }

    @Test public void anotherNetworkThatStaysCounts() {
        VpnKeepUp keep = new VpnKeepUp();
        for (int i = 1; i < VpnKeepUp.STEADY_LOOKS; i++) assertFalse(keep.lanMoved(lan("192.168.1.0/24"), lan("10.0.0.0/24"), true));
        assertTrue(keep.lanMoved(lan("192.168.1.0/24"), lan("10.0.0.0/24"), true));
    }

    @Test public void permissionTakenAwayCountsAtOnce() {
        assertTrue(new VpnKeepUp().lanMoved(lan("192.168.1.0/24"), NONE, false));
        assertFalse(new VpnKeepUp().lanMoved(NONE, NONE, false));
    }

    @Test public void triesAreFurtherApartEachTime() {
        long before = 0;
        for (int i = 0; i < 5; i++) { assertTrue(VpnKeepUp.retryDelay(i) > before); before = VpnKeepUp.retryDelay(i); }
        assertEquals(60_000, VpnKeepUp.retryDelay(500));
    }
}
