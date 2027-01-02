package com.nuvio.tv.cameras

import android.content.Context
import android.os.SystemClock
import com.nuvio.tv.cameras.CameraAlert.Seen
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** What to play of what a camera recorded, on the camera's own clock: "2027-01-31 23:25:00". */
internal data class CameraClip(val from: String, val to: String)

/** Someone was at the camera, from [from] until [to]: on the camera's clock, or the TV's when only the launcher saw it. */
internal data class CameraMoment(val from: LocalDateTime, val to: LocalDateTime, val what: Seen) {
    /** A few seconds more at each end; a long stay is cut short. */
    fun clip(): CameraClip {
        val end = minOf(maxOf(to, from.plusSeconds(LEAST_S)).plusSeconds(AROUND_S), from.plusSeconds(MOST_S))
        return CameraClip(from.minusSeconds(AROUND_S).format(CLOCK), end.format(CLOCK))
    }

    companion object {
        private const val AROUND_S = 5L
        private const val LEAST_S = 20L
        private const val MOST_S = 180L
        private const val SHOWN = 40
        /** Longer than this is a camera that records all day: its file doesn't say when someone came. */
        private val ALL_DAY: Duration = Duration.ofMinutes(10)
        private val NEAR: Duration = Duration.ofSeconds(90)
        private const val WAIT_MS = 35_000L
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT)

        /** The people in what the helper tells ([ReolinkHelper.ALERTS]). */
        fun read(json: String): List<CameraMoment> = runCatching {
            val all = JSONArray(json)
            List(all.length()) { all.getJSONObject(it) }.mapNotNull { one ->
                val kinds = one.optString("Kind")
                val what = when {
                    "visitor" in kinds -> Seen.VISITOR
                    "people" in kinds || "face" in kinds -> Seen.PERSON
                    else -> return@mapNotNull null
                }
                val from = LocalDateTime.parse(one.getString("From"), CLOCK)
                val to = LocalDateTime.parse(one.getString("To"), CLOCK)
                CameraMoment(from, to, what).takeIf { Duration.between(from, to) <= ALL_DAY }
            }
        }.getOrDefault(emptyList())

        /** What the camera kept and what the launcher saw ([own]), each only once, the last first. */
        fun together(card: List<CameraMoment>, own: List<CameraMoment>): List<CameraMoment> =
            (card + own.filter { mine -> card.none { mine.from >= it.from - NEAR && mine.from <= it.to + NEAR } })
                .sortedByDescending { it.from }.distinctBy { it.from }.take(SHOWN)

        /** What the launcher saw at [atMs]. */
        fun own(atMs: Long, what: Seen): CameraMoment {
            val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(atMs), ZoneId.systemDefault()).withNano(0)
            return CameraMoment(at, at.plusSeconds(LEAST_S), what)
        }

        /** Asks [camera] what it recorded today and yesterday. Empty when it has no card, or doesn't say. */
        suspend fun ask(context: Context, camera: Camera): List<CameraMoment> = withContext(Dispatchers.IO) {
            val login = camera.reolink ?: return@withContext emptyList()
            val helper = try { ReolinkHelper(context, login, high = false, clip = null, alertsOn = LocalDate.now().toString()) } catch (_: IOException) { return@withContext emptyList() }
            val facts = LongArray(7)
            val deadline = SystemClock.elapsedRealtime() + WAIT_MS
            try {
                while (currentCoroutineContext().isActive && SystemClock.elapsedRealtime() < deadline) {
                    val said = helper.next(facts)
                    when (facts[0].toInt()) {
                        ReolinkHelper.ALERTS -> return@withContext said?.decodeToString()?.let(::read).orEmpty()
                        ReolinkHelper.OVER -> break
                    }
                }
            } catch (_: IOException) {
                // The helper is gone.
            } finally {
                helper.close()
            }
            emptyList()
        }
    }
}
