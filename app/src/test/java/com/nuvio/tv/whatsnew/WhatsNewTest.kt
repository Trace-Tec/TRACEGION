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
import com.nuvio.tv.core.whatsnew.WhatsNewRepository
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDetailsResponse
import com.nuvio.tv.data.remote.api.TmdbDiscoverResponse
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.data.remote.api.TmdbSeasonSummary
import com.nuvio.tv.data.remote.api.TmdbWatchProvider
import com.nuvio.tv.data.remote.api.TmdbWatchProvidersResponse
import com.nuvio.tv.domain.model.AppSkin
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.domain.model.TmdbSettings
import com.nuvio.tv.ui.components.pageBackground
import com.nuvio.tv.ui.screens.whatsnew.WhatsNewPage
import com.nuvio.tv.ui.screens.whatsnew.WhatsNewState
import com.nuvio.tv.ui.screens.whatsnew.daysAgo
import com.nuvio.tv.ui.theme.NuvioTheme
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import retrofit2.Response

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WhatsNewTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 30)
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    // Robolectric loads its drawing library the first time something needs it, and stops dead if that is on another thread.
    @Before fun drawOnThisThreadFirst() { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888); android.graphics.Typeface.DEFAULT }

    @Test fun `a service is found under its new number and not under a channel of it`() {
        val listed = mapOf(8 to "Netflix", 1899 to "HBO Max", 2999 to "HBO Max with Ads", 1825 to "HBO Max Amazon Channel", 43 to "Starz", 9000 to "Paramount Plus Basic")
        assertEquals(setOf(1899, 2999), StreamingService.HBO_MAX.idsIn(listed))
        assertEquals(setOf(9000), StreamingService.PARAMOUNT_PLUS.idsIn(listed))
        assertEquals(StreamingService.HULU.ids, StreamingService.HULU.idsIn(emptyMap()))
        // Every service can be asked for, whatever the list says.
        assertTrue(StreamingService.entries.all { it.idsIn(listed).isNotEmpty() })
    }

    @Test fun `only this month's films, series and seasons are new`() = runBlocking {
        fun found(vararg all: TmdbDiscoverResult) = Response.success(TmdbDiscoverResponse(page = 1, results = all.toList(), totalPages = 1))
        val api = mockk<TmdbApi>()
        coEvery { api.getWatchProviders(any(), any()) } returns Response.success(TmdbWatchProvidersResponse(listOf(TmdbWatchProvider(8, "Netflix"))))
        coEvery { api.newStreamingMovies(any(), any(), any(), any(), any(), any()) } returns found(
            TmdbDiscoverResult(1, title = "Older", backdropPath = "/a.jpg", releaseDate = "2026-12-02"),
            TmdbDiscoverResult(2, title = "Newer", posterPath = "/b.jpg", releaseDate = "2026-12-28"),
            TmdbDiscoverResult(3, title = "No picture", releaseDate = "2026-12-28")
        )
        coEvery { api.newStreamingShows(any(), any(), any(), any(), firstFrom = "2026-11-30", firstTo = "2026-12-30") } returns found(
            TmdbDiscoverResult(10, name = "Brand new", backdropPath = "/c.jpg", firstAirDate = "2026-12-20")
        )
        coEvery { api.newStreamingShows(any(), any(), any(), any(), airFrom = "2026-11-30", airTo = "2026-12-30") } returns found(
            TmdbDiscoverResult(10, name = "Brand new", backdropPath = "/c.jpg", firstAirDate = "2026-12-20"),
            TmdbDiscoverResult(11, name = "Back again", backdropPath = "/d.jpg", firstAirDate = "2022-01-01"),
            TmdbDiscoverResult(12, name = "Still running", backdropPath = "/e.jpg", firstAirDate = "2020-01-01")
        )
        fun seasons(vararg all: Pair<Int, String>) = Response.success(mockk<TmdbDetailsResponse> { every { seasons } returns all.map { TmdbSeasonSummary(it.first, 8, it.second) } })
        coEvery { api.getTvDetails(11, any(), any()) } returns seasons(0 to "2026-12-25", 2 to "2024-01-01", 3 to "2026-12-24")
        coEvery { api.getTvDetails(12, any(), any()) } returns seasons(6 to "2025-01-01", 7 to "2026-10-01")
        val settings = mockk<TmdbSettingsDataStore> { every { settings } returns MutableStateFlow(TmdbSettings()) }

        val found = WhatsNewRepository(app, api, settings).load(StreamingService.NETFLIX, today).getOrThrow()
        assertEquals(listOf("Newer", "Older"), found.movies.map { it.name })
        assertEquals(listOf("Back again" to 3, "Brand new" to 1), found.shows.map { it.name to it.season })

        // Kept on the TV for the next time.
        assertEquals(found, WhatsNewRepository(app, api, settings).saved(StreamingService.NETFLIX))
    }

    @Test fun `days are counted from today`() {
        assertEquals(0, daysAgo("2026-12-30", today))
        assertEquals(12, daysAgo("2026-12-18", today))
        assertEquals(null, daysAgo("2027-01-02", today))
        assertEquals(null, daysAgo(null, today))
    }

    @Test fun `the page shows a service's new titles and opens one`() {
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(app).allowHardware(false).build())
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
        lateinit var view: View
        var state by mutableStateOf(WhatsNewState(StreamingService.NETFLIX, titles))
        val opened = mutableListOf<String>()
        compose.setContent {
            view = LocalView.current
            NuvioTheme(appTheme = AppTheme.TRACEGION, launcherSkin = AppSkin.GLASS) {
                Box(Modifier.fillMaxSize().pageBackground()) {
                    WhatsNewPage(state, onPick = { state = WhatsNewState(it, titles) }, onRetry = {}, onOpenTitle = { id, type -> opened += "$type $id" }, today = today)
                }
            }
        }
        fun settle() = repeat(14) { Thread.sleep(40); compose.mainClock.advanceTimeBy(100); compose.waitForIdle() }
        fun press(key: Key) { compose.onNode(isFocused()).performKeyInput { pressKey(key) }; settle() }
        fun on(text: String) = assertTrue(text, compose.onAllNodes(isFocused().and(hasText(text, substring = true))).fetchSemanticsNodes().isNotEmpty())
        settle()
        on("Netflix")
        press(Key.DirectionRight)
        on("Prime Video")
        assertEquals(StreamingService.PRIME_VIDEO, state.service)
        press(Key.DirectionDown)
        on("The Harbor Lights")
        System.getenv("LOOK_SHOTS")?.takeIf { it.isNotBlank() }?.let { to ->
            val picture = compose.runOnIdle { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
            File(to).mkdirs()
            File(to, "whats-new.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        press(Key.DirectionDown)
        on("City of Glass")
        press(Key.DirectionCenter)
        assertEquals(listOf("movie tmdb:5"), opened)
    }
}
