package com.nuvio.tv

import java.io.File
import com.nuvio.tv.ui.components.pageBackground
import com.nuvio.tv.domain.model.AppTheme
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.layout.fillMaxSize
import android.view.View
import android.graphics.Canvas
import android.graphics.Bitmap
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.launcher.LauncherMenuLogo
import com.nuvio.tv.livetv.ui.LocalSideMenuFit
import com.nuvio.tv.mobile.LocalPhonePages
import com.nuvio.tv.ui.testing.asTelevision
import com.nuvio.tv.ui.testing.assertNothingCutOff
import com.nuvio.tv.domain.model.AppSkin
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** The classic menu's glass copies the window, which Robolectric can't, so only the modern one is drawn in Glass. */
/** Both side menus, open and full of pages, with the launcher logo at their top and without it. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SideMenuLayoutTest(private val modern: Boolean, private val logo: Boolean, private val skin: AppSkin) {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "modern {0}, logo {1}, {2}")
        fun menus() = listOf(true, false).flatMap { modern ->
            listOf(true, false).flatMap { logo -> listOfNotNull(AppSkin.CLASSIC, AppSkin.MONOLITH, AppSkin.GLASS.takeIf { modern }).map { arrayOf<Any>(modern, logo, it) } }
        }
    }

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val pages = listOf("Home", "Search", "Discover", "Library", "Calendar", "Live TV", "Sports", "On Demand", "Recordings", "nuTube", "Music", "Radio")
        .mapIndexed { i, name -> DrawerItem(name, name, icon = Icons.Default.Settings, sectionStart = i == 5 || i == 9) } +
        DrawerItem("Settings", "Settings", icon = Icons.Default.Settings, pinnedBottom = true)
    private val remote = object : InputModeManager {
        override val inputMode = InputMode.Keyboard
        override fun requestInputMode(inputMode: InputMode) = true
    }

    private lateinit var view: View

    /** For the look workflow: only the menu a TV with the app's own theme shows. */
    private fun shot(name: String) {
        val folder = System.getenv("LOOK_SHOTS")?.takeIf { it.isNotBlank() && !logo && skin == AppSkin.MONOLITH } ?: return
        Thread.sleep(400) // The steel is read on a thread of its own
        settle()
        val picture = compose.runOnIdle { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
        File(folder).mkdirs()
        File(folder, "$name-${if (modern) "modern" else "classic"}.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @After
    fun hideLogo() = LauncherMenuLogo.setShown(context, false)

    private fun settle() {
        compose.mainClock.autoAdvance = false
        repeat(10) { Thread.sleep(5); compose.mainClock.advanceTimeBy(100); ShadowLooper.idleMainLooper() }
    }

    @Composable
    private fun Menu(collapsed: Boolean = false) {
        val back = remember { mutableStateOf(false) }
        val controller = rememberNavController()
        val routes = pages.map { it.route }.toSet()
        if (modern) ModernSidebarScaffold(
            longPressBackHeld = back, navController = controller, startDestination = "Home", currentRoute = "Home", rootRoutes = routes,
            drawerItems = pages, selectedDrawerRoute = "Home", selectedDrawerItem = pages.first(), sidebarCollapsed = collapsed,
            modernSidebarBlurEnabled = false, hideBuiltInHeaders = false, activeProfileName = "", activeProfileColorHex = "#FFFFFF",
            activeProfileAvatarImageUrl = null, showProfileSelector = false, onNavigate = {}, onExitApp = {}
        ) else LegacySidebarScaffold(
            longPressBackHeld = back, navController = controller, startDestination = "Home", currentRoute = "Home", rootRoutes = routes,
            drawerItems = pages, selectedDrawerRoute = "Home", sidebarCollapsed = collapsed, hideBuiltInHeaders = false, onNavigate = {}, onExitApp = {}
        )
    }

    @Test
    fun `every page in the open menu is in full view`() {
        LauncherMenuLogo.setShown(context, logo)
        asTelevision()
        compose.setContent {
            view = LocalView.current
            NuvioTheme(appTheme = AppTheme.TRACEGION, launcherSkin = skin) {
                CompositionLocalProvider(
                    LocalInputModeManager provides remote, LocalSideMenuFit provides true, LocalPhonePages provides { Box(androidx.compose.ui.Modifier.fillMaxSize().pageBackground()) {} },
                    LocalContentFocusRequester provides remember { FocusRequester() }
                ) { Menu() }
            }
        }
        settle()
        shot("menu-closed")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() } // Back opens the menu
        settle()
        shot("menu-open")
        compose.assertNothingCutOff { settle() }
    }

    @Test
    fun `hidden, the menu is off the screen until it is asked for`() {
        asTelevision()
        compose.setContent {
            view = LocalView.current
            NuvioTheme(appTheme = AppTheme.TRACEGION, launcherSkin = skin) {
                CompositionLocalProvider(
                    LocalInputModeManager provides remote, LocalSideMenuFit provides true, LocalPhonePages provides { Box(androidx.compose.ui.Modifier.fillMaxSize().pageBackground()) {} },
                    LocalContentFocusRequester provides remember { FocusRequester() }
                ) { Menu(collapsed = true) }
            }
        }
        settle()
        if (!logo) shot("menu-hidden")
        fun library() = compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Library")).fetchSemanticsNodes()
        org.junit.Assert.assertTrue("nothing of it shows", library().all { it.boundsInRoot.right <= 0f || it.boundsInRoot.width == 0f })
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        if (!logo) shot("menu-back")
        org.junit.Assert.assertTrue("it is back", library().any { it.boundsInRoot.left >= 0f && it.boundsInRoot.width > 0f })
    }
}
