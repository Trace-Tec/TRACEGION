package com.nuvio.vpn.android;

import java.util.List;

/** When a Full app connection is made again, and when it is left alone. Used by the connection's own worker only. */
final class VpnKeepUp {
    /** Looks, one a second, that must agree on another home network before the connection is made again for it. */
    static final int STEADY_LOOKS = 10;
    /** Looks that may find the settings unreadable: they are being written, or the TV is busy. */
    static final int UNREADABLE_LOOKS = 15;
    private static final long[] RETRY_MS = { 3_000, 10_000, 20_000, 40_000, 60_000 };

    private List<HomeBypassRoutes.Cidr> candidate;
    private int looks;

    /**
     * Whether the home network is another than the one [current] was connected with. With the VPN up Android can't always
     * tell which network is below it: one look that finds none, or something else for a moment, is no reason to drop a
     * connection that works. Permission that is taken away counts at once.
     */
    boolean lanMoved(List<HomeBypassRoutes.Cidr> current, List<HomeBypassRoutes.Cidr> next, boolean allowed) {
        if (!allowed && !current.isEmpty()) return true;
        if (next.equals(current)) { candidate = null; looks = 0; return false; }
        if (next.isEmpty()) return false;
        if (next.equals(candidate)) looks++;
        else { candidate = next; looks = 1; }
        if (looks < STEADY_LOOKS) return false;
        candidate = null;
        looks = 0;
        return true;
    }

    /** How long to wait before trying again after [failures] tries that didn't work. */
    static long retryDelay(int failures) { return RETRY_MS[Math.max(0, Math.min(failures, RETRY_MS.length - 1))]; }
}
