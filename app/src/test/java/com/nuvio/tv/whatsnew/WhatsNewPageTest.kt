package com.nuvio.tv.whatsnew

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.allowHardware
import com.nuvio.tv.core.whatsnew.NewOnService
import com.nuvio.tv.core.whatsnew.NewTitle
import com.nuvio.tv.core.whatsnew.StreamingService
import com.nuvio.tv.domain.model.AppSkin
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.ui.components.pageBackground
import com.nuvio.tv.ui.screens.whatsnew.WhatsNewPage
import com.nuvio.tv.ui.screens.whatsnew.WhatsNewState
import com.nuvio.tv.ui.screens.whatsnew.daysAgo
import com.nuvio.tv.ui.theme.NuvioTheme
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WhatsNewPageTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 30)
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Test fun `days are counted from today`() {
        assertEquals(0, daysAgo("2026-12-30", today))
        assertEquals(12, daysAgo("2026-12-18", today))
        assertEquals(null, daysAgo("2027-01-02", today))
        assertEquals(null, daysAgo(null, today))
    }

    @Test fun `the page shows a service's new titles and opens one`() {
        // Robolectric's picture library stops dead if its first use is on one of Coil's threads: everything on the main one.
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(app).allowHardware(false).fetcherCoroutineContext(Dispatchers.Main).decoderCoroutineContext(Dispatchers.Main).build())
        val folder = File(System.getProperty("java.io.tmpdir"), "whats-new").apply { mkdirs() }
        fun picture(name: String, top: Long, low: Long): String {
            val b = Bitmap.createBitmap(512, 288, Bitmap.Config.ARGB_8888)
            val p = android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 512f, 288f, top.toInt(), low.toInt(), android.graphics.Shader.TileMode.CLAMP) }
            Canvas(b).apply { drawRect(0f, 0f, 512f, 288f, p); p.shader = null; p.color = 0x66FFFFFF; p.isAntiAlias = true; drawCircle(380f, 90f, 46f, p) }
            return File(folder, "$name.png").also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }.toURI().toString()
        }
        val dusk = picture("dusk", 0xFF3B2A6B, 0xFFE0765A); val sea = picture("sea", 0xFF0D4F7A, 0xFF39B7C4); val sand = picture("sand", 0xFFD98B3A, 0xFF7A3B1E); val field = picture("field", 0xFF7FB7D8, 0xFF4C8B3A)
        val titles = NewOnService(
            shows = listOf(
                NewTitle(1, true, "The Harbor Lights", dusk, "2026-12-27", 1), NewTitle(2, true, "Cold Station", sea, "2026-12-24", 3),
                NewTitle(3, true, "Paper Kings", sand, "2026-12-18", 1), NewTitle(4, true, "The Long Way to the Northern Sea", field, "2026-12-10", 2)
            ),
            movies = listOf(NewTitle(5, false, "City of Glass", sea, "2026-12-29"), NewTitle(6, false, "Open Range Road", sand, "2026-12-21"), NewTitle(7, false, "Last Signal", dusk, "2026-12-09"))
        )
        // Made-up logos, black and see-through as TMDB's are; Apple TV has none and keeps its name.
        val logos = StreamingService.entries.filter { it != StreamingService.APPLE_TV }.associateWith { s ->
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt(); textSize = 100f; isFakeBoldText = true }
            val b = Bitmap.createBitmap(p.measureText(s.label).toInt() + 4, 116, Bitmap.Config.ARGB_8888)
            Canvas(b).drawText(s.label, 2f, 90f, p)
            File(folder, "logo-${s.name}.png").also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }.toURI().toString()
        }
        lateinit var view: View
        var state by mutableStateOf(WhatsNewState(StreamingService.NETFLIX, titles = titles, logos = logos))
        val opened = mutableListOf<String>()
        compose.setContent {
            view = LocalView.current
            NuvioTheme(appTheme = AppTheme.TRACEGION, launcherSkin = AppSkin.MONOLITH) {
                Box(Modifier.fillMaxSize().pageBackground()) {
                    WhatsNewPage(state, onPick = { state = WhatsNewState(it, titles = titles, logos = logos) }, onMonth = { state = state.copy(month = it) }, onRetry = {}, onOpenTitle = { id, type -> opened += "$type $id" }, today = today)
                }
            }
        }
        fun settle() = repeat(14) { Thread.sleep(40); compose.mainClock.advanceTimeBy(100); compose.waitForIdle() }
        fun press(key: Key) { compose.onNode(isFocused()).performKeyInput { pressKey(key) }; settle() }
        fun on(text: String) = assertTrue(text, compose.onAllNodes(isFocused().and(hasText(text, substring = true))).fetchSemanticsNodes().isNotEmpty())
        fun onService(name: String) = assertTrue(name, compose.onAllNodes(isFocused().and(hasContentDescription(name))).fetchSemanticsNodes().isNotEmpty())
        fun shot(name: String) = System.getenv("LOOK_SHOTS")?.takeIf { it.isNotBlank() }?.let { to ->
            val picture = compose.runOnIdle { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
            File(to).mkdirs()
            File(to, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        settle()
        onService("Netflix")
        shot("whats-new-top")
        compose.onNode(hasText("What's New on Netflix")).assertExists()
        compose.onNode(hasText("Apple TV")).assertExists()
        press(Key.DirectionRight)
        onService("Prime Video")
        assertEquals(StreamingService.PRIME_VIDEO, state.service)
        press(Key.DirectionDown)
        on("Cold Station") // The one under the pill
        shot("whats-new")
        press(Key.DirectionDown)
        on("Open Range Road")
        press(Key.DirectionCenter)
        assertEquals(listOf("movie tmdb:6"), opened)
        // Up to the month, beside the page's name.
        press(Key.DirectionUp); press(Key.DirectionUp); press(Key.DirectionUp)
        on("Last 30 Days")
        compose.runOnIdle { state = state.copy(month = java.time.YearMonth.from(today)) }
        settle()
        compose.onAllNodes(hasText("Released in", substring = true)).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        compose.onAllNodes(hasText("Last 30 Days")).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        shot("whats-new-month")
        press(Key.DirectionCenter)
        on(java.time.format.DateTimeFormatter.ofPattern("MMMM").format(today))
    }
}
