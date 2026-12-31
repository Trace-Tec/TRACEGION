package com.nuvio.tv.livetv.mui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.allowHardware
import com.nuvio.tv.domain.model.AppSkin
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.livetv.data.LiveTvPosterResolver
import com.nuvio.tv.livetv.data.TitleMatchFixes
import com.nuvio.tv.livetv.model.ChannelGroup
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.modern.ModernPrefs
import com.nuvio.tv.livetv.ui.GuidePresentation
import com.nuvio.tv.livetv.ui.LiveTvViewModel
import com.nuvio.tv.ui.components.pageBackground
import com.nuvio.tv.ui.theme.NuvioTheme
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The guide with pictures, drawn as a TV shows it (into the folder LOOK_SHOTS names), and moved through with the remote. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GuidePicturesTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var view: View
    private var box: Rect? = null
    private var menuOpened = 0
    private var tabLit = 0
    private val folder = File(System.getProperty("java.io.tmpdir"), "guide-pictures").apply { mkdirs() }

    @After fun back() { ModernPrefs.size = "default" }

    /** A made-up scene: sky, sun, hills and two people. */
    private fun scene(name: String, sky: Int, ground: Int): String {
        val b = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, 540f, sky, ground, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 960f, 540f, p)
        p.shader = null
        p.color = Color.argb(150, 255, 236, 200); c.drawCircle(640f, 170f, 74f, p)
        p.color = Color.argb(150, 10, 12, 30); c.drawOval(-200f, 330f, 620f, 760f, p); c.drawOval(420f, 370f, 1200f, 800f, p)
        p.color = Color.argb(235, 12, 12, 22)
        for (x in listOf(500f, 740f)) { c.drawCircle(x, 190f, 46f, p); c.drawRoundRect(x - 74, 240f, x + 74, 560f, 60f, 60f, p) }
        return save(name, b)
    }

    private fun logo(text: String, colour: Int): String {
        val b = Bitmap.createBitmap(420, 200, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour; textSize = 130f; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        Canvas(b).drawText(text, 210f, 146f, p)
        return save("logo-$text", b)
    }

    private fun save(name: String, b: Bitmap): String =
        File(folder, "$name.png").also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }.toURI().toString()

    private fun guide(size: String, watching: Int? = null) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(app).allowHardware(false).build())
        ModernPrefs.size = size
        val start = LocalDate.now().atTime(20, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val now = start + 38 * 60_000L
        fun shows(vararg list: Triple<String, Int, String?>): List<EpgProgram> {
            var at = start
            return list.map { (title, minutes, art) -> EpgProgram(at, at + minutes * 60_000L, title, description = "Two old friends meet again on the night the harbor lights go out.", category = "Drama", icon = art).also { at += minutes * 60_000L } }
        }
        val dusk = scene("dusk", 0xFF3B2A6B.toInt(), 0xFFE0765A.toInt()); val sea = scene("sea", 0xFF0D4F7A.toInt(), 0xFF39B7C4.toInt())
        val field = scene("field", 0xFF7FB7D8.toInt(), 0xFF4C8B3A.toInt()); val city = scene("city", 0xFF101B3F.toInt(), 0xFFB04A8F.toInt())
        val sand = scene("sand", 0xFFD98B3A.toInt(), 0xFF7A3B1E.toInt())
        val rows = listOf(
            Triple("Harbor", logo("HBR", 0xFFFFFFFF.toInt()), shows(Triple("The Harbor Lights", 60, dusk), Triple("Midnight Kitchen", 30, sand), Triple("A Long Way to the Northern Sea", 120, sea))),
            Triple("Seven News", logo("N7", 0xFFE5484D.toInt()), shows(Triple("Evening News", 30, null), Triple("Nightly Report", 30, city), Triple("Weather Tonight", 15, null), Triple("Late Edition", 60, dusk), Triple("Sports Desk", 60, field))),
            Triple("Movie Max", logo("MAX", 0xFFFFC53D.toInt()), shows(Triple("City of Glass and Thunder", 150, city), Triple("Open Range", 90, sand))),
            Triple("Community Television Channel", null, shows(Triple("Gardens of the World", 60, field), Triple("Ocean Stories", 60, sea), Triple("Town Hall", 60, null))),
            Triple("Kids", logo("KIDZ", 0xFF46C37B.toInt()), shows(Triple("Robot Pals", 30, sea), Triple("Dino Friends", 30, field), Triple("Moon Bears", 30, dusk), Triple("Story Time", 60, sand))),
        )
        val channels = rows.mapIndexed { i, (name, art, _) ->
            LiveChannel(key = "c$i", sourceId = "s", sourceName = "TV", name = name, tvgId = null, tvgName = null, logo = art, groupId = "g", group = "All", number = 101 + i, url = "http://localhost/$i", catchup = null)
        }
        val programs = channels.zip(rows).associate { (ch, row) -> ch.key to row.third }
        val vm = mockk<LiveTvViewModel>(relaxed = true)
        every { vm.settings } returns MutableStateFlow(LiveTvSettings(modernSize = size))
        every { vm.userState } returns MutableStateFlow(LiveUserState())
        every { vm.programs } returns MutableStateFlow(programs)
        every { vm.guidePresentation } returns MutableStateFlow(GuidePresentation())
        every { vm.guideGeneration } returns MutableStateFlow(0)
        every { vm.collapsedPlaylists } returns MutableStateFlow(emptySet())
        every { vm.playlistNames } returns MutableStateFlow(emptyMap())
        every { vm.titleFixes } returns mockk<TitleMatchFixes> { every { fixes } returns MutableStateFlow(emptyMap()) }
        compose.setContent {
            view = LocalView.current
            NuvioTheme(appTheme = AppTheme.TRACEGION, launcherSkin = AppSkin.MONOLITH) {
                MuiTheme {
                    MuiScale {
                        androidx.compose.runtime.CompositionLocalProvider(com.nuvio.tv.LocalOpenSidebar provides { menuOpened++ }) {
                        // The page's own tab, in the top left corner, as on the Live TV page.
                        Box(Modifier.fillMaxSize().pageBackground().padding(start = 24.dp, end = 24.dp, top = 20.dp)) { MuiTab("Guide", selected = true, onFocusChange = { if (it) tabLit++ }) {} }
                        Box(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 79.dp)) {
                            MuiGuide(
                                vm = vm, channels = channels, programs = programs, loadingChannels = false, now = now, use24h = false,
                                playingKey = watching?.let { channels[it].key }, playing = watching?.let { channels[it] }, groupTitle = "All", groupId = "g", onWatch = {}, onWatchArchive = {},
                                onChannelMenu = {}, pickedDate = null, previewWidth = playingPictureWidth(watching?.let { channels[it] }), onPreviewRect = { box = it },
                                groups = listOf(ChannelGroup("g", "All", 5), ChannelGroup("n", "News", 2), ChannelGroup("k", "Kids", 1)),
                            )
                        }
                        }
                    }
                }
            }
        }
        settle()
    }

    private fun settle() = repeat(12) { Thread.sleep(40); compose.mainClock.advanceTimeBy(100); compose.waitForIdle() }

    private fun shot(name: String) {
        val to = System.getenv("LOOK_SHOTS")?.takeIf { it.isNotBlank() } ?: return
        val picture = compose.runOnIdle { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
        File(to).mkdirs()
        File(to, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun press(key: Key) { compose.onNode(isFocused()).performKeyInput { pressKey(key) }; settle() }

    private fun on(title: String) = assertTrue(title, compose.onAllNodes(isFocused().and(hasText(title, substring = true))).fetchSemanticsNodes().isNotEmpty())

    @Test fun `the remote goes from show to show and channel to channel`() {
        guide("xlarge")
        on("The Harbor Lights")
        shot("guide-1")
        press(Key.DirectionRight)
        on("Midnight Kitchen")
        press(Key.DirectionDown)
        on("Weather Tonight")
        press(Key.DirectionDown)
        on("City of Glass and Thunder")
        shot("guide-2")
    }

    private fun leftToCategories() {
        guide("xlarge")
        on("The Harbor Lights")
        tabLit = 0
        press(Key.DirectionLeft)
        on("All")
        shot("guide-categories")
        assertEquals("the highlight never passes the Guide button", 0, tabLit)
        press(Key.DirectionDown)
        on("News")
        // Left again is the app's menu, from any category.
        press(Key.DirectionLeft)
        assertEquals(1, menuOpened)
        on("News")
        press(Key.DirectionUp)
        press(Key.DirectionRight)
        on("The Harbor Lights")
        assertEquals(0, tabLit)
    }

    @Test fun `Left goes to the categories and on to the menu, never to the Guide button`() = leftToCategories()

    @Test fun `the same on a slow box`() {
        val mode = com.nuvio.tv.core.performance.PerformanceMode
        mode.set(com.nuvio.tv.core.performance.PerformanceMode.Setting.ON)
        try { leftToCategories() } finally { mode.set(com.nuvio.tv.core.performance.PerformanceMode.Setting.AUTOMATIC) }
    }

    @Test fun `the largest size still draws`() {
        guide("max")
        on("The Harbor Lights")
        shot("guide-max")
    }

    @Test fun `the channel you are watching stays on screen in its box`() {
        guide("xlarge", watching = 2)
        // The guide opens on the channel that is playing.
        on("City of Glass and Thunder")
        compose.onNode(hasText("You're watching Movie Max")).assertExists()
        shot("guide-watching")
        val r = checkNotNull(box)
        assertEquals(16f / 9f, r.width / r.height, 0.02f)
        // At the top right, and whole.
        assertTrue("$r", r.right > view.width * 0.9f && r.right <= view.width && r.top >= 0f)
        press(Key.DirectionUp)
        press(Key.DirectionUp)
        on("The Harbor Lights")
        // The words at the top are about the show the highlight is on; the picture stays on the channel playing.
        compose.onNode(hasText("You're watching Movie Max")).assertDoesNotExist()
        compose.onNode(hasText("101 · Harbor")).assertExists()
        shot("guide-watching-other")
        assertEquals(r, box)
    }

    @Test fun `with nothing playing there is no box`() {
        guide("xlarge")
        assertEquals(null, box)
    }

    @Test fun `the blocks take over the info panel, not the preview`() {
        val s = LiveTvSettings()
        // OK plays in the box first, whatever the setting for the other guide says.
        assertEquals(false, s.copy(openFullscreenOnSelect = true).asPictureGuide(false).openFullscreenOnSelect)
        assertEquals(true, s.copy(openFullscreenOnSelect = true, guidePictures = false).asPictureGuide(false).openFullscreenOnSelect)
        assertEquals(Triple(s.showPreview, false, true), s.asPictureGuide(false).let { Triple(it.showPreview, it.showProgramDetails, it.showProgramTimes) })
        assertEquals(s.copy(guidePictures = false), s.asPictureGuide(true))
        assertEquals(s.copy(guidePictures = false), s.copy(guidePictures = false).asPictureGuide(false))
    }

    @Test fun `a small block leaves out AM and PM`() {
        assertEquals("9:00 – 9:30", shortRange("9:00 PM – 9:30 PM"))
        assertEquals("9:00 – 9:30", shortRange("9:00\u202Fp.m. – 9:30\u202Fp.m."))
        assertEquals("21:00 – 21:30", shortRange("21:00 – 21:30"))
    }

    private fun title(id: String, background: String?, poster: String? = "p") = MetaPreview(
        id = id, type = ContentType.MOVIE, name = "A", poster = poster, posterShape = PosterShape.POSTER, background = background,
        logo = null, description = null, releaseInfo = null, imdbRating = null, genres = emptyList(),
    )

    @Test fun `a show's widest picture is used`() {
        assertEquals("https://image.tmdb.org/t/p/w780/a.jpg", LiveTvPosterResolver.wideArt(title("x", "https://image.tmdb.org/t/p/original/a.jpg")))
        assertEquals("https://images.metahub.space/background/medium/tt0111161/img", LiveTvPosterResolver.wideArt(title("tt0111161", null)))
        assertEquals("p", LiveTvPosterResolver.wideArt(title("x", null)))
        assertEquals(null, LiveTvPosterResolver.wideArt(title("x", null, null)))
    }
}
