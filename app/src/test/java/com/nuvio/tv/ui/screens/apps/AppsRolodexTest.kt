package com.nuvio.tv.ui.screens.apps

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.nuvio.tv.core.apps.InstalledApp
import com.nuvio.tv.core.apps.InstalledAppsViewModel
import com.nuvio.tv.domain.model.AppSkin
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.ui.components.pageBackground
import com.nuvio.tv.ui.screens.home.LayoutTestApp
import com.nuvio.tv.ui.testing.asTelevision
import com.nuvio.tv.ui.theme.NuvioTheme
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** All apps on a wheel of full-size cards, turned with the remote. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = LayoutTestApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppsRolodexTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var view: View

    private val tiles = listOf("Camera Viewer" to 0xFF1E6F8E, "PIA VPN" to 0xFF2F8F4E, "YouTube" to 0xFFB3282D, "Calculator" to 0xFF5B5FC7, "Reolink" to 0xFF2B5FB8, "Plex" to 0xFFB98A1B, "Downloader" to 0xFFCF6A1E)
        .map { (name, colour) -> InstalledApp(name, name, isTvApp = name != "Calculator") to colour.toInt() }

    private val model = mockk<InstalledAppsViewModel>(relaxed = true) {
        val flow = MutableStateFlow(tiles.map { it.first })
        every { this@mockk.apps } returns flow
        every { pageApps } returns flow
        coEvery { image(any(), any()) } answers {
            val app = firstArg<InstalledApp>()
            val wide = app.isTvApp
            Bitmap.createBitmap(if (wide) 640 else 192, if (wide) 360 else 192, Bitmap.Config.ARGB_8888).also {
                val canvas = Canvas(it)
                canvas.drawColor(tiles.first { a -> a.first.packageName == app.packageName }.second)
                if (wide) canvas.drawText(app.label, 320f, 200f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AndroidColor.WHITE; textSize = 64f; textAlign = Paint.Align.CENTER })
            }
        }
    }

    private fun settle(times: Int = 12) = repeat(times) { Thread.sleep(5); compose.mainClock.advanceTimeBy(60); ShadowLooper.idleMainLooper() }

    private fun shot(name: String) {
        val folder = System.getenv("LOOK_SHOTS")?.takeIf { it.isNotBlank() } ?: return
        val picture = compose.runOnIdle { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun press(key: Key) { compose.onRoot().performKeyInput { pressKey(key) }; settle(2) }

    @Test
    fun `down turns to the next app, up goes back, and OK opens the one in front`() {
        asTelevision()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            view = LocalView.current
            NuvioTheme(appTheme = AppTheme.TRACEGION, launcherSkin = AppSkin.MONOLITH) { Box(Modifier.fillMaxSize().pageBackground()) { AppsScreen(model) } }
        }
        Thread.sleep(400)
        settle()
        compose.onNodeWithText("1 of 7").assertExists()
        press(Key.DirectionUp) // Nothing before the first
        compose.onNodeWithText("1 of 7").assertExists()
        repeat(2) { press(Key.DirectionDown) }
        shot("apps-turning")
        settle()
        shot("apps-rolodex")
        compose.onNodeWithText("3 of 7").assertExists()
        press(Key.DirectionDown); settle(); shot("apps-rolodex-icon")
        press(Key.DirectionUp)
        press(Key.DirectionCenter)
        verify(exactly = 1) { model.launch(match { it.label == "YouTube" }) }
        repeat(9) { press(Key.DirectionDown) }
        compose.onNodeWithText("7 of 7").assertExists()
    }
}
