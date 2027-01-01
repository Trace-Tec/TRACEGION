/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/homelessbrian/NuvioPlusIPTV
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.tv.livetv.mui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideRenderWindowTest {
    @Test fun replacementScrollUsesGridWidthUntilTheFirstLayout() {
        val slot = 1_800_000L
        val start = 12 * slot
        val expected = requireNotNull(archiveRenderWindow(start, 1800, 900, 5f))
        assertEquals(expected, archiveRenderWindow(start, 1800, 0, 5f, initialWidth = 900))
        assertEquals(expected, archiveRenderWindow(start, 1800, 900, 5f, initialWidth = 1500))
        assertNull(archiveRenderWindow(start, 1800, 0, 5f, initialWidth = -1))
    }

    @Test fun archiveKeepsTheSameTitlesReadyAcrossShortSteps() {
        val slot = 1_800_000L
        val start = 12 * slot
        val band = archiveRenderWindow(start, 0, 900, 5f)
        assertEquals((start - slot)..(start + 10 * slot), band)
        assertEquals(band, archiveRenderWindow(start, 450, 900, 5f))
        assertEquals((start + 3 * slot)..(start + 14 * slot), archiveRenderWindow(start, 600, 900, 5f))
        assertEquals(band, archiveRenderWindow(start - 16 * slot, 2400, 900, 5f))
        assertNull(archiveRenderWindow(start, 0, 0, 5f))
    }

    @Test fun archiveDoesNotSwitchBandsWhenASlotIsRoundedDownToPixels() {
        val slot = 1_800_000L
        val start = 30 * slot
        val ppm = 4.18f
        val boundary = (240 * ppm).toInt()
        val range = archiveRenderWindow(start, boundary, 900, ppm)
        assertEquals(range, archiveRenderWindow(start, boundary + 1, 900, ppm))
        assertEquals(range, archiveRenderWindow(start - 16 * slot, (720 * ppm).toInt(), 900, ppm))
    }

    @Test fun archiveIncludesBothVisibleEdgesAtFractionalScale() {
        val start = 86_400_000L
        val ppm = 3.125f
        val width = 831
        for (offset in 0..1500) {
            val window = requireNotNull(archiveRenderWindow(start, offset, width, ppm))
            val left = start + (offset * 60_000.0 / ppm).toLong()
            val right = start + ((offset + width) * 60_000.0 / ppm).toLong()
            assertTrue(left in window && right in window)
            assertTrue(window.last - window.first <= 14 * 1_800_000L)
        }
    }

    @Test fun rowsOnlyHaveTheShowsNearTheScreen() {
        val hour = 3_600_000L
        val start = 100 * hour
        val day = (0 until 24).map { com.nuvio.tv.livetv.model.EpgProgram(start + it * hour, start + (it + 1) * hour, "Show $it") }
        fun at(hours: Int) = guideShowsNear(day, guideReach(start, hours * 300, 600, 5f), now = start + hour / 2).map { ((it.startMs - start) / hour).toInt() }
        assertEquals("two hours on screen and some on each side", (0..6).toList(), at(0))
        // What is on now stays, wherever the times are.
        assertEquals(listOf(0) + (7..16).toList(), at(11))
        assertEquals(day, guideShowsNear(day, null, start))
        // A gap as long as the reach still has a way to both sides.
        val far = listOf(day[0], day[23])
        assertEquals(far, guideShowsNear(far, guideReach(start, 11 * 300, 600, 5f), start + 12 * hour))
        assertNull(guideReach(start, 0, 0, 5f))
        // Every step along the times has what is on screen and two hours around it.
        for (offset in 0..7200 step 7) {
            val reach = requireNotNull(guideReach(start, offset, 600, 5f))
            val from = start + (offset * 60_000.0 / 5f).toLong()
            assertTrue(from - 2 * hour >= reach.first && from + 4 * hour <= reach.last)
        }
    }

    @Test fun renderWindowCoversPartialSlotsAndTheirNeighbours() {
        val halfHour = 1_800_000L
        val origin = 11L * halfHour
        assertNull(guideRenderWindow(origin, 0, 0, 5f))
        assertEquals((origin - halfHour)..(origin + 7 * halfHour), guideRenderWindow(origin, 0, 900, 5f))
        assertEquals(origin..(origin + 9 * halfHour), guideRenderWindow(origin, 175, 900, 5f))
        assertEquals(origin..(origin + 9 * halfHour), guideRenderWindow(origin, 176, 900, 5f))
    }
}
