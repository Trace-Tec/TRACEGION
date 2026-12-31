package com.nuvio.tv.whatsnew

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.core.whatsnew.StreamingService
import com.nuvio.tv.core.whatsnew.WhatsNewRepository
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDetailsResponse
import com.nuvio.tv.data.remote.api.TmdbDiscoverResponse
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.data.remote.api.TmdbSeasonSummary
import com.nuvio.tv.data.remote.api.TmdbNetworkDetailsResponse
import com.nuvio.tv.data.remote.api.TmdbWatchProvider
import com.nuvio.tv.data.remote.api.TmdbWatchProvidersResponse
import com.nuvio.tv.domain.model.TmdbSettings
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.time.YearMonth
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response

/** Apart from the page's test: Robolectric's drawing library and mockk don't start in the same class. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WhatsNewRepositoryTest {
    private val today = LocalDate.of(2026, 12, 30)
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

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
        coEvery { api.newStreamingMovies(any(), any(), any(), any(), any(), any(), firstOut = "2025-12-30") } returns found(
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

        val found = WhatsNewRepository(app, api, settings).load(StreamingService.NETFLIX, today = today).getOrThrow()
        assertEquals(listOf("Newer", "Older"), found.movies.map { it.name })
        assertEquals(listOf("Back again" to 3, "Brand new" to 1), found.shows.map { it.name to it.season })

        coEvery { api.getNetworkDetails(any(), any()) } returns Response.success(TmdbNetworkDetailsResponse(1))
        coEvery { api.getNetworkDetails(213, any()) } returns Response.success(TmdbNetworkDetailsResponse(213, logoPath = "/n.svg"))
        // The one service with a logo has it, and the rest their names.
        val whatsNew = WhatsNewRepository(app, api, settings)
        assertEquals(mapOf(StreamingService.NETFLIX to "https://image.tmdb.org/t/p/w500/n.png"), whatsNew.logos())
        assertEquals(whatsNew.logos(), WhatsNewRepository(app, api, settings).savedLogos())

        // Kept on the TV for the next time.
        assertEquals(found, WhatsNewRepository(app, api, settings).saved(StreamingService.NETFLIX))

        // A month of its own: from its first day to its last, kept apart from the last 30 days.
        coEvery { api.newStreamingMovies(any(), any(), any(), "2026-02-01", "2026-02-28", any(), firstOut = "2025-02-28") } returns found(
            TmdbDiscoverResult(20, title = "In February", backdropPath = "/f.jpg", releaseDate = "2026-02-14")
        )
        coEvery { api.newStreamingShows(any(), any(), any(), any(), firstFrom = "2026-02-01", firstTo = "2026-02-28") } returns found()
        coEvery { api.newStreamingShows(any(), any(), any(), any(), airFrom = "2026-02-01", airTo = "2026-02-28") } returns found()
        val february = YearMonth.of(2026, 2)
        val then = whatsNew.load(StreamingService.NETFLIX, february, today).getOrThrow()
        assertEquals(listOf("In February"), then.movies.map { it.name })
        assertEquals(then, WhatsNewRepository(app, api, settings).saved(StreamingService.NETFLIX, february))
        assertEquals(found, WhatsNewRepository(app, api, settings).saved(StreamingService.NETFLIX))
        // A month that is over is asked for once a week, not every day.
        assertTrue(whatsNew.isFresh(StreamingService.NETFLIX, february, today.plusDays(2)))
        assertFalse(whatsNew.isFresh(StreamingService.NETFLIX, null, today.plusDays(2)))
    }

    @Test fun `the past twelve months can be picked, this one first`() {
        val months = WhatsNewRepository.months(LocalDate.of(2027, 1, 5))
        assertEquals(12, months.size)
        assertEquals(YearMonth.of(2027, 1), months.first())
        assertEquals(YearMonth.of(2026, 2), months.last())
    }
}
