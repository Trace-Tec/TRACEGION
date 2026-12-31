package com.nuvio.tv.core.whatsnew

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResponse
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.Response

/**
 * What came out on each streaming service in the last [DAYS] days, from TMDB (which has it from JustWatch), for the United
 * States. A film counts from the day it could be watched at home, a show from its first episode or a new season's first.
 * Or in one month of the past year: what of it is still on the service, which is all TMDB knows.
 * Kept on the TV for [KEEP_MS], so the page opens at once and TMDB is asked a few times a day at most.
 */
@Singleton
class WhatsNewRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tmdbApi: TmdbApi,
    private val tmdbSettings: TmdbSettingsDataStore
) {
    private class Kept(val at: Long, val day: String, val titles: NewOnService)

    private val kept = mutableMapOf<String, Kept>()
    private val providers = mutableMapOf<String, Map<Int, String>>()
    private val providersLock = Mutex()
    private val asking = Semaphore(4)
    private val folder get() = File(context.cacheDir, "whats_new")

    /** What was found last time, for up to a week. [month]: a month of the past year, or null for the last [DAYS] days. */
    suspend fun saved(service: StreamingService, month: YearMonth? = null): NewOnService? = withContext(Dispatchers.IO) { keptFor(name(service, month))?.titles }

    suspend fun isFresh(service: StreamingService, month: YearMonth? = null, today: LocalDate = LocalDate.now()): Boolean = withContext(Dispatchers.IO) {
        // A month that is over hardly changes: once a week is enough for it.
        val over = month != null && month < YearMonth.from(today)
        keptFor(name(service, month))?.let { System.currentTimeMillis() - it.at in 0 until (if (over) SHOW_MS else KEEP_MS) && (over || it.day == today.toString()) } == true
    }

    suspend fun load(service: StreamingService, month: YearMonth? = null, today: LocalDate = LocalDate.now()): Result<NewOnService> = withContext(Dispatchers.IO) {
        try {
            val language = tmdbSettings.settings.first().language
            val from = (month?.atDay(1) ?: today.minusDays(DAYS)).toString()
            val to = (month?.atEndOfMonth()?.takeIf { it < today } ?: today).toString()
            val titles = coroutineScope {
                val movies = async { movies(service, language, from, to) }
                val shows = async { shows(service, language, from, to) }
                NewOnService(shows.await(), movies.await())
            }
            keep(name(service, month), Kept(System.currentTimeMillis(), today.toString(), titles))
            Result.success(titles)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun movies(service: StreamingService, language: String, from: String, to: String): List<NewTitle> {
        val ids = service.idsIn(listed("movie")).joinToString("|")
        val firstOut = LocalDate.parse(to).minusDays(FILM_DAYS).toString()
        return pages { page -> tmdbApi.newStreamingMovies(BuildConfig.TMDB_API_KEY, language, page, from, to, ids, firstOut) }
            .mapNotNull { it.title(series = false, date = it.releaseDate?.takeIf { d -> d in from..to }) }
            .newestFirst()
    }

    private suspend fun shows(service: StreamingService, language: String, from: String, to: String): List<NewTitle> = coroutineScope {
        val ids = service.idsIn(listed("tv")).joinToString("|")
        val fresh = async { pages { page -> tmdbApi.newStreamingShows(BuildConfig.TMDB_API_KEY, language, page, ids, firstFrom = from, firstTo = to) } }
        val airing = async { pages { page -> tmdbApi.newStreamingShows(BuildConfig.TMDB_API_KEY, language, page, ids, airFrom = from, airTo = to) } }
        val series = fresh.await().mapNotNull { it.title(series = true, date = it.firstAirDate, season = 1) }
        val known = series.mapTo(mutableSetOf()) { it.tmdbId }
        // A show with an episode this month is only new if the season began this month too.
        val seasons = airing.await().filter { it.id !in known }.map { show ->
            async {
                val details = asking.withPermit { ask { tmdbApi.getTvDetails(show.id, BuildConfig.TMDB_API_KEY, language) } }
                val season = details?.seasons.orEmpty()
                    .filter { (it.seasonNumber ?: 0) >= 2 && it.airDate.orEmpty() in from..to }
                    .maxByOrNull { it.seasonNumber ?: 0 } ?: return@async null
                show.title(series = true, date = season.airDate, season = season.seasonNumber ?: 0)
            }
        }.awaitAll().filterNotNull()
        (series + seasons).newestFirst()
    }

    /** The best known first from TMDB, so the pages asked for hold the titles people look for. */
    private suspend fun pages(fetch: suspend (Int) -> Response<TmdbDiscoverResponse>): List<TmdbDiscoverResult> {
        val first = asking.withPermit { fetch(1) }
        val body = first.body() ?: error("TMDB answered ${first.code()}")
        val more = (2..minOf(PAGES, body.totalPages ?: 1)).flatMap { page -> asking.withPermit { ask { fetch(page) } }?.results.orEmpty() }
        return (body.results.orEmpty() + more).distinctBy { it.id }
    }

    /** An answer the page can do without. */
    private suspend fun <T> ask(call: suspend () -> Response<T>): T? = try {
        call().body()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun listed(type: String): Map<Int, String> = providersLock.withLock {
        providers[type] ?: ask { tmdbApi.getWatchProviders(type, BuildConfig.TMDB_API_KEY) }?.results.orEmpty()
            .mapNotNull { p -> p.name?.let { p.id to it } }.toMap()
            .also { if (it.isNotEmpty()) providers[type] = it }
    }

    private val logosFile get() = File(folder, "long_logos.json")

    /** The services' logos found last time: at once, so the page opens with them. */
    suspend fun savedLogos(): Map<StreamingService, String> = withContext(Dispatchers.IO) {
        runCatching {
            val json = JSONObject(logosFile.readText())
            StreamingService.entries.mapNotNull { s -> json.optString(s.name).ifEmpty { null }?.let { s to it } }.toMap()
        }.getOrDefault(emptyMap())
    }

    /** Each service's own long logo, as TMDB has it, asked for again after [LOGO_MS]. One without any keeps its name. */
    suspend fun logos(): Map<StreamingService, String> = withContext(Dispatchers.IO) {
        val before = savedLogos()
        if (before.size == StreamingService.entries.size && System.currentTimeMillis() - logosFile.lastModified() in 0 until LOGO_MS) return@withContext before
        val now = coroutineScope {
            StreamingService.entries.map { service ->
                async {
                    asking.withPermit { ask { tmdbApi.getNetworkDetails(service.network, BuildConfig.TMDB_API_KEY) } }
                        ?.logoPath?.takeIf { it.isNotBlank() }
                        // Android can't draw TMDB's SVGs; each is there as a PNG too.
                        ?.let { service to "https://image.tmdb.org/t/p/w500${it.replace(".svg", ".png")}" }
                }
            }.awaitAll().filterNotNull().toMap()
        }
        if (now.isEmpty()) return@withContext before
        (before + now).also { found ->
            runCatching {
                folder.mkdirs()
                logosFile.writeText(JSONObject(found.mapKeys { it.key.name }).toString())
            }
        }
    }

    private fun TmdbDiscoverResult.title(series: Boolean, date: String?, season: Int = 0): NewTitle? {
        val shown = (if (series) name ?: originalName else title ?: originalTitle)?.takeIf { it.isNotBlank() } ?: return null
        val picture = backdropPath?.let { "https://image.tmdb.org/t/p/w780$it" } ?: posterPath?.let { "https://image.tmdb.org/t/p/w500$it" }
        // Without any picture it is an entry someone has only just begun.
        return if (picture == null) null else NewTitle(id, series, shown, picture, date?.takeIf { it.isNotBlank() }, season)
    }

    private fun List<NewTitle>.newestFirst() = sortedByDescending { it.date.orEmpty() }

    private fun name(service: StreamingService, month: YearMonth?) = if (month == null) service.name else "${service.name}-$month"

    private fun keptFor(name: String): Kept? = synchronized(kept) {
        kept[name] ?: runCatching { read(File(folder, "$name.json").readText()) }.getOrNull()?.also { kept[name] = it }
    }?.takeIf { System.currentTimeMillis() - it.at in 0 until SHOW_MS }

    private fun keep(name: String, now: Kept) {
        synchronized(kept) { kept[name] = now }
        runCatching { folder.mkdirs(); File(folder, "$name.json").writeText(write(now)) }
    }

    private fun write(k: Kept): String {
        fun list(all: List<NewTitle>) = JSONArray(all.map { t ->
            JSONObject().put("id", t.tmdbId).put("name", t.name).put("picture", t.picture).put("date", t.date).put("season", t.season)
        })
        return JSONObject().put("at", k.at).put("day", k.day).put("shows", list(k.titles.shows)).put("movies", list(k.titles.movies)).toString()
    }

    private fun read(text: String): Kept {
        val json = JSONObject(text)
        fun list(name: String, series: Boolean): List<NewTitle> {
            val all = json.getJSONArray(name)
            return (0 until all.length()).map { all.getJSONObject(it) }.map { t ->
                NewTitle(t.getInt("id"), series, t.getString("name"), t.optString("picture").ifEmpty { null }, t.optString("date").ifEmpty { null }, t.optInt("season"))
            }
        }
        return Kept(json.getLong("at"), json.getString("day"), NewOnService(list("shows", true), list("movies", false)))
    }

    companion object {
        const val DAYS = 30L

        /** The months there are to pick from: this one, and back to the same time last year. */
        fun months(today: LocalDate): List<YearMonth> = (0L until 12L).map { YearMonth.from(today).minusMonths(it) }

        /** How long the services' logos are kept: a week. */
        private const val LOGO_MS = 7L * 24 * 60 * 60 * 1000

        /** From cinemas or a festival to home takes a film months; one older than this is only shown again. */
        private const val FILM_DAYS = 365L
        private const val PAGES = 2
        private const val KEEP_MS = 6 * 60 * 60_000L
        /** Shown while newer titles load. */
        private const val SHOW_MS = 7 * 24 * 60 * 60_000L
    }
}
