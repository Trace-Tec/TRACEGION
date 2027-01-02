package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerStallWatchdogPolicyTest {

    @Test
    fun `resets timer while backgrounded even past stall threshold`() {
        val decision = PlayerStallWatchdogPolicy.evaluate(
            PlayerStallWatchdogPolicy.Input(
                bufferedPositionMs = 45_000L,
                playheadMs = 5_000L,
                durationMs = 120_000L,
                stalledForMs = 30_000L,
                isInBackground = true,
            ),
        )
        assertEquals(PlayerStallWatchdogPolicy.Decision.ResetTimer, decision)
    }

    @Test
    fun `keeps waiting below stall threshold in foreground`() {
        val decision = PlayerStallWatchdogPolicy.evaluate(
            PlayerStallWatchdogPolicy.Input(
                bufferedPositionMs = 45_000L,
                playheadMs = 5_000L,
                durationMs = 120_000L,
                stalledForMs = PlayerRuntimeController.STALL_WATCHDOG_THRESHOLD_MS - 1L,
                isInBackground = false,
            ),
        )
        assertEquals(PlayerStallWatchdogPolicy.Decision.KeepWaiting, decision)
    }

    @Test
    fun `seeks past buffered edge when stalled in foreground`() {
        val decision = PlayerStallWatchdogPolicy.evaluate(
            PlayerStallWatchdogPolicy.Input(
                bufferedPositionMs = 45_000L,
                playheadMs = 5_000L,
                durationMs = 120_000L,
                stalledForMs = PlayerRuntimeController.STALL_WATCHDOG_THRESHOLD_MS,
                isInBackground = false,
            ),
        )
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SeekPastBufferedEdge(45_250L),
            decision,
        )
    }

    @Test
    fun `clamps seek target to duration minus one and skips invalid durations or non-ahead buffers`() {
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SeekPastBufferedEdge(119_999L),
            PlayerStallWatchdogPolicy.evaluate(
                PlayerStallWatchdogPolicy.Input(
                    bufferedPositionMs = 119_900L,
                    playheadMs = 5_000L,
                    durationMs = 120_000L,
                    stalledForMs = 20_000L,
                    isInBackground = false,
                ),
            ),
        )
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SkipUnknownDuration,
            PlayerStallWatchdogPolicy.evaluate(
                PlayerStallWatchdogPolicy.Input(
                    bufferedPositionMs = 45_000L,
                    playheadMs = 5_000L,
                    durationMs = C.TIME_UNSET,
                    stalledForMs = 20_000L,
                    isInBackground = false,
                ),
            ),
        )
        assertEquals(
            PlayerStallWatchdogPolicy.Decision.SkipBufferedNotAhead,
            PlayerStallWatchdogPolicy.evaluate(
                PlayerStallWatchdogPolicy.Input(
                    bufferedPositionMs = 5_000L,
                    playheadMs = 5_000L,
                    durationMs = 120_000L,
                    stalledForMs = 20_000L,
                    isInBackground = false,
                ),
            ),
        )
    }

    @Test
    fun `after a jump that brings nothing it doesn't wait as long`() {
        fun after(ms: Long, buffered: Long) = PlayerStallWatchdogPolicy.evaluate(
            PlayerStallWatchdogPolicy.Input(bufferedPositionMs = buffered, playheadMs = 95_000L, durationMs = 1_400_000L, stalledForMs = ms)
        )
        assertEquals(PlayerStallWatchdogPolicy.Decision.KeepWaiting, after(9_000L, 95_000L))
        assertEquals(PlayerStallWatchdogPolicy.Decision.SkipBufferedNotAhead, after(10_000L, 95_000L))
        assertEquals(PlayerStallWatchdogPolicy.Decision.KeepWaiting, after(10_000L, 99_000L))
    }
}
