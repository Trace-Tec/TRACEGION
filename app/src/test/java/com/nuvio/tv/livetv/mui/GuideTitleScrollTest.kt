package com.nuvio.tv.livetv.mui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.tv.domain.model.AppSkin
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.ui.LiveTvViewModel
import com.nuvio.tv.ui.components.pageBackground
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.livetv.model.LiveTvSettings
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Titles too long for their block, on the channel you are on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GuideTitleScrollTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var view: View
    private var on by mutableStateOf(false)
    private val vm = mockk<LiveTvViewModel>(relaxed = true) { every { settings } returns MutableStateFlow(LiveTvSettings(showPosters = false)) }
    private val channel = LiveChannel(key = "c", sourceId = "s", sourceName = "TV", name = "ESPNU", tvgId = null, tvgName = null, logo = null, groupId = "g", group = "All", number = 17008, url = "http://localhost/1", catchup = null)

    @Composable
    private fun Block(title: String, w: Dp, viewDp: Dp = 0.dp) {
        val view = with(LocalDensity.current) { viewDp.roundToPx() }
        Box(Modifier.width(w).height(108.dp)) {
            GuidePictureFace(
                GuidePicture(vm, channel, EpgProgram(0L, 3_600_000L, title), 60_000L), 0.dp, w, title, "7:00 PM – 8:00 PM", live = true, past = false,
                progress = 0.05f, replay = false, liveTag = false, newTag = false, focused = false, moving = { false }, scrollPx = { 0 }, viewPx = { view }, rowOn = { on },
            )
        }
    }

    private fun picture(): Bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }

    private fun shot(name: String, picture: Bitmap) {
        val to = System.getenv("LOOK_SHOTS")?.takeIf { it.isNotBlank() } ?: return
        File(to).mkdirs()
        File(to, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Whether two pictures differ between two heights (each block is 108 dp and 20 dp apart, at 2 px a dp). */
    private fun moved(a: Bitmap, b: Bitmap, row: Int): Boolean {
        val top = 40 + row * 256
        for (y in top until top + 216) for (x in 0 until a.width) if (a.getPixel(x, y) != b.getPixel(x, y)) return true
        return false
    }

    @Test fun `long titles slide on the channel you are on, and only there`() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            view = LocalView.current
            NuvioTheme(appTheme = AppTheme.TRACEGION, launcherSkin = AppSkin.MONOLITH) {
                MuiTheme {
                    Box(Modifier.fillMaxSize().pageBackground()) {
                        Column(Modifier.padding(20.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(20.dp)) {
                            Block("College Football 150: The American Game and the Greatest Players", 420.dp)
                            Block("College Football 150: The American Game and the Greatest Players", 240.dp)
                            Block("College Basketball: Lindenwood at Southeast Missouri State", 900.dp, viewDp = 300.dp)
                            Block("Evening News", 420.dp)
                        }
                    }
                }
            }
        }
        fun after(ms: Long) = compose.mainClock.advanceTimeBy(ms)
        after(600)
        val before = compose.runOnUiThread { picture() }
        shot("title-still", before)
        after(5_000)
        val still = compose.runOnUiThread { picture() }
        for (row in 0..3) assertFalse("$row", moved(before, still, row))
        fun row(now: Boolean) = compose.runOnUiThread { on = now; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        row(true)
        // In small steps, as a TV draws them.
        repeat(250) { after(16) }
        val sliding = compose.runOnUiThread { picture() }
        shot("title-sliding", sliding)
        for (row in 0..2) assertTrue("$row", moved(before, sliding, row))
        // One that fits stays where it is.
        assertFalse(moved(before, sliding, 3))
        row(false)
        repeat(60) { after(16) }
        val back = compose.runOnUiThread { picture() }
        assertFalse(moved(before, back, 0))
    }
}
