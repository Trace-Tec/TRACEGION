package com.nuvio.tv.launcher.tour

import com.nuvio.tv.ui.navigation.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToursTest {
    private val menu = setOf("home", "whats_new", "search", "library", "apps", "live_tv", "sports", "music", "settings")

    @Test
    fun newPeopleGetTheWelcomeAndOthersWhatIsNewOnce() {
        assertEquals(Tours.Kind.WELCOME, Tours.due(welcome = true, seen = 0))
        assertEquals(Tours.Kind.NEWS, Tours.due(welcome = false, seen = Tours.NEWS - 1))
        assertNull(Tours.due(welcome = false, seen = Tours.NEWS))
    }

    @Test
    fun everyTourBeginsAndEndsOnHome() {
        for (kind in Tours.Kind.entries) for (cameras in listOf(true, false)) {
            val steps = Tours.steps(kind, menu, cameras)
            assertEquals(Screen.Home.route, steps.first().route)
            assertEquals(Screen.Home.route, steps.last().route)
            assertEquals(TourPlace.PAGE, steps.last().place)
            assertTrue(steps.none { it.cameras == !cameras })
        }
    }

    @Test
    fun aPageTakenOffTheMenuIsLeftOut() {
        val steps = Tours.steps(Tours.Kind.WELCOME, menu - "sports", cameras = true)
        assertFalse(steps.any { it.route == Screen.Sports.route })
        assertTrue(steps.any { it.route == Screen.LiveTv.route })
    }
}
