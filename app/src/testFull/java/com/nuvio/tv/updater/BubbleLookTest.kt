package com.nuvio.tv.updater

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.nuvio.tv.domain.model.AppSkin
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.ui.components.pageBackground
import com.nuvio.tv.ui.screens.home.VpnIp
import com.nuvio.tv.ui.screens.home.VpnIpCheck
import com.nuvio.tv.ui.screens.home.VpnIpReport
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.updater.ui.UpdateProgress
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The update circle and the VPN's IP number, drawn as a TV shows them, and what the VPN check makes of its answers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BubbleLookTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `the circle says how far the download is and the VPN shows its number`() {
        lateinit var view: View
        compose.mainClock.autoAdvance = false
        compose.setContent {
            view = LocalView.current
            NuvioTheme(appTheme = AppTheme.TRACEGION, launcherSkin = AppSkin.GLASS) {
                Box(Modifier.fillMaxSize().pageBackground().padding(24.dp), contentAlignment = Alignment.Center) {
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(280.dp)) { UpdateProgress(0.43f, installing = false) }
                        Box(Modifier.width(280.dp)) { UpdateProgress(null, installing = true) }
                        Box(Modifier.width(290.dp)) { VpnIpReport(VpnIp(VpnIp.State.WORKING, "203.0.113.25", "United States")) }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNode(hasText("43%")).assertExists()
        compose.onNode(hasText("203.0.113.25")).assertExists()
        System.getenv("LOOK_SHOTS")?.takeIf { it.isNotBlank() }?.let { to ->
            val picture = compose.runOnUiThread { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
            File(to).mkdirs()
            File(to, "bubbles.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun `connected in name only is told apart from working`() {
        val page = "fl=1\nh=cloudflare.com\nip=203.0.113.25\nts=1\nloc=US\n"
        assertEquals(VpnIp(VpnIp.State.WORKING, "203.0.113.25", "United States"), VpnIpCheck.found(page, page))
        assertEquals(VpnIp.State.NO_NAMES, VpnIpCheck.found(null, page).state)
        assertEquals(VpnIp.State.NO_IP, VpnIpCheck.found(null, null).state)
        // A sign-in page or an error in place of the answer isn't an IP number.
        assertEquals(VpnIp.State.NO_IP, VpnIpCheck.found("<html>ip=</html>", "ip=<b>1</b>").state)
    }
}
