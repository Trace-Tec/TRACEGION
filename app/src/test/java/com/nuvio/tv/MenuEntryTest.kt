package com.nuvio.tv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.DrawerState
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.ModalNavigationDrawer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Going left from Settings: the highlight goes to Settings in the menu, without a flash on Home. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = android.app.Application::class)
class MenuEntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val items = listOf("Home", "Search", "Settings").map { DrawerItem(it, it) }

    @Test
    fun `the highlight comes in on the page you are on and nowhere else first`() {
        val lit = mutableListOf<String>()
        val drawer = DrawerState(DrawerValue.Closed)
        compose.setContent {
            val page = remember { FocusRequester() }
            var entered by remember { mutableStateOf(false) }
            ModalNavigationDrawer(
                drawerState = drawer,
                drawerContent = { value ->
                    Column(Modifier.onFocusChanged { if (it.hasFocus) entered = true }) {
                        items.forEach { item ->
                            val reachable = menuEntryReachable(value == DrawerValue.Open, entered, item.route, menuEntryRoute(items, "Settings"))
                            Box(
                                Modifier.testTag(item.route).focusProperties { canFocus = reachable }
                                    .onFocusChanged { if (it.isFocused) lit += item.route }.size(40.dp).focusable()
                            )
                        }
                    }
                }
            ) { Box(Modifier.testTag("page").focusRequester(page).size(40.dp).focusable()) }
            LaunchedEffect(Unit) { page.requestFocus() }
        }
        compose.waitForIdle()
        compose.runOnIdle { drawer.setValue(DrawerValue.Open) }
        compose.waitForIdle()
        compose.onNodeWithTag("Settings").assertIsFocused()
        assertEquals(listOf("Settings"), lit)
    }

    @Test
    fun `once in, every entry can be reached`() {
        assertTrue(menuEntryReachable(open = true, entered = true, route = "Home", entry = "Settings"))
        assertFalse(menuEntryReachable(open = true, entered = false, route = "Home", entry = "Settings"))
        assertFalse(menuEntryReachable(open = false, entered = true, route = "Settings", entry = "Settings"))
        assertEquals("Home", menuEntryRoute(items, "Elsewhere"))
    }
}
