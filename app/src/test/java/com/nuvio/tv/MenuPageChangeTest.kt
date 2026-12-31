package com.nuvio.tv

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.core.performance.PerformanceMode
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** From one side-menu page to the next on a slow box. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MenuPageChangeTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var change: MenuPageChange

    private fun open(mode: PerformanceMode.Setting) {
        PerformanceMode.init(ApplicationProvider.getApplicationContext())
        PerformanceMode.set(mode)
        compose.setContent { NuvioTheme { change = rememberMenuPageChange(); Box { MenuPageCover(change) } } }
        compose.waitForIdle()
    }

    @After fun back() = PerformanceMode.set(PerformanceMode.Setting.AUTOMATIC)

    @Test fun `the page changes only once it is covered, and the cover goes away`() {
        open(PerformanceMode.Setting.ON)
        val at = mutableListOf<Float>()
        compose.runOnIdle { change.go("home", "search") { at += change.alpha } }
        compose.waitForIdle()
        assertEquals(listOf(1f), at)
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()
        assertFalse(change.covering)
        assertEquals(0f, change.alpha)
    }

    @Test fun `picking another page at once goes to that one, and the cover still goes away`() {
        open(PerformanceMode.Setting.ON)
        val opened = mutableListOf<String>()
        compose.runOnIdle { change.go("home", "search") { opened += "search" }; change.go("search", "library") { opened += "library" } }
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()
        assertEquals(listOf("library"), opened)
        assertFalse(change.covering)
    }

    @Test fun `the page you are on, and a fast box, need no cover`() {
        open(PerformanceMode.Setting.ON)
        var opened = 0
        compose.runOnIdle { change.go("home", "home") { opened++ }; assertEquals(1, opened); assertFalse(change.covering) }
        PerformanceMode.set(PerformanceMode.Setting.OFF)
        compose.runOnIdle { change.go("home", "search") { opened++ }; assertEquals(2, opened); assertFalse(change.covering) }
    }

    @Test fun `a late frame is not calm`() {
        assertTrue(MenuPageChange.isCalm(16_700_000L))
        assertTrue(MenuPageChange.isCalm(33_400_000L))
        assertFalse(MenuPageChange.isCalm(120_000_000L))
    }
}
