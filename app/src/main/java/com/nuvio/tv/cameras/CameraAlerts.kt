package com.nuvio.tv.cameras

import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import com.nuvio.tv.core.launcher.LauncherInFront
import java.io.IOException
import java.time.LocalTime
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a camera has just seen, for the bubble. */
data class CameraAlert(val camera: Camera, val what: Seen) {
    enum class Seen { PERSON, VISITOR, VEHICLE, ANIMAL, MOTION }
}

/**
 * "Person at Front Door": the Reolinks chosen for it tell what they see (the cameras look by themselves; no picture is
 * watched here), and a bubble shows it over whatever is on ([CameraAlertHost]). Off for each camera until chosen in
 * Cameras. It listens only while the launcher is on screen: a TV box has no memory to spare behind another app.
 */
object CameraAlerts {
    enum class Level { OFF, PERSON, ANY }

    private const val PREFS = "camera_alerts"
    private const val KEY_LEVEL = "level_"
    private const val KEY_QUIET = "quiet_at_night"
    private const val KEY_MUTED = "muted_until"
    private const val KEY_SEEN = "seen_"
    private const val KEPT = 30
    /** Muted until it is turned back on. */
    const val FOR_GOOD = Long.MAX_VALUE
    /** One bubble a minute for a camera: someone in front of it is seen again and again. */
    internal const val AGAIN_MS = 60_000L
    internal const val SHOWN_MS = 12_000L
    private const val HOLD_MS = 500L
    private const val TRY_AGAIN_MS = 30_000L
    private const val TEST_MS = 700L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = AtomicBoolean(false)
    private val _levels = MutableStateFlow<Map<String, Level>>(emptyMap())
    val levels: StateFlow<Map<String, Level>> = _levels.asStateFlow()
    private val _quiet = MutableStateFlow(false)
    /** No bubbles from 10 at night to 7 in the morning. */
    val quietAtNight: StateFlow<Boolean> = _quiet.asStateFlow()
    private val _muted = MutableStateFlow(0L)
    /** Until when no camera tells anything (clock time; 0: not muted). */
    val mutedUntil: StateFlow<Long> = _muted.asStateFlow()
    private val _asking = MutableStateFlow<CameraAlert?>(null)
    /** Back was held on this bubble: watch it, or mute them ([CameraAlertHost]). */
    val asking: StateFlow<CameraAlert?> = _asking.asStateFlow()
    private val _showing = MutableStateFlow<CameraAlert?>(null)
    val showing: StateFlow<CameraAlert?> = _showing.asStateFlow()

    /** What came of listening to a camera since the launcher started: whether it is listened to now, and what it told last. */
    data class Heard(val listening: Boolean = false, val last: CameraAlert.Seen? = null, val at: Long = 0L)

    private val _heard = MutableStateFlow<Map<String, Heard>>(emptyMap())
    /** [Heard] of each camera, by its address. */
    val heard: StateFlow<Map<String, Heard>> = _heard.asStateFlow()

    private fun heard(camera: Camera, change: Heard.() -> Heard) {
        val host = camera.reolink?.host ?: return
        _heard.value += host to (_heard.value[host] ?: Heard()).change()
    }

    /** A bubble for [camera] now, to see that they show and where. */
    fun test(camera: Camera) {
        CameraView.closeAll()
        scope.launch(Dispatchers.Main) {
            delay(TEST_MS)
            _showing.value = CameraAlert(camera, CameraAlert.Seen.PERSON)
        }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun levelOf(camera: Camera, levels: Map<String, Level>): Level = camera.reolink?.host?.let { levels[it] } ?: Level.OFF

    fun load(context: Context) {
        val saved = prefs(context)
        _levels.value = saved.all.mapNotNull { (key, value) ->
            if (!key.startsWith(KEY_LEVEL)) return@mapNotNull null
            val level = Level.entries.firstOrNull { it.name == value } ?: return@mapNotNull null
            key.removePrefix(KEY_LEVEL) to level
        }.toMap()
        _quiet.value = saved.getBoolean(KEY_QUIET, false)
        _muted.value = saved.getLong(KEY_MUTED, 0L)
    }

    fun choose(context: Context, camera: Camera, level: Level) {
        val host = camera.reolink?.host ?: return
        prefs(context).edit().putString(KEY_LEVEL + host, level.name).apply()
        _levels.value += host to level
    }

    fun quietAtNight(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_QUIET, on).apply()
        _quiet.value = on
    }

    /** No bubbles for [ms] from now, or [FOR_GOOD]; 0 turns them back on. */
    fun mute(context: Context, ms: Long) {
        val until = if (ms == 0L || ms == FOR_GOOD) ms else System.currentTimeMillis() + ms
        prefs(context).edit().putLong(KEY_MUTED, until).apply()
        _muted.value = until
        if (until != 0L) _showing.value = null
    }

    fun answered() { _asking.value = null }

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            load(app)
            if (_levels.value.values.any { it != Level.OFF }) Cameras.load(app)
            combine(Cameras.saved, _levels, LauncherInFront.onScreen) { cameras, levels, onScreen ->
                if (onScreen) cameras.filter { levelOf(it, levels) != Level.OFF } else emptyList()
            }.distinctUntilChanged().collectLatest { cameras ->
                if (cameras.isEmpty()) return@collectLatest
                while (currentCoroutineContext().isActive) {
                    listen(app, cameras)
                    delay(TRY_AGAIN_MS)
                }
            }
        }
    }

    /** Until the helper is gone, or this is cancelled. */
    private suspend fun listen(context: Context, cameras: List<Camera>) = coroutineScope {
        val helper = try { ReolinkHelper.watching(context, cameras.mapNotNull { it.reolink }) } catch (_: IOException) { return@coroutineScope }
        // Reading waits for the camera and can't be cancelled: closing the helper ends it.
        val closing = launch { try { awaitCancellation() } finally { helper.close() } }
        val facts = LongArray(7)
        try {
            while (isActive) {
                val said = helper.next(facts)?.decodeToString() ?: continue
                if (facts[0].toInt() == ReolinkHelper.SEEN) cameras.getOrNull(facts[1].toInt())?.let { saw(context, it, said) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            // The helper is gone.
        } finally {
            _heard.value = _heard.value.mapValues { it.value.copy(listening = false) }
            closing.cancel()
            helper.close() // Cancelled while the helper was starting, [closing] never ran
        }
    }

    private val last = HashMap<String, Pair<CameraAlert.Seen, Long>>()

    /** The people the launcher was told of at [camera], the last first, whether or not a bubble showed. */
    internal fun people(context: Context, camera: Camera): List<CameraMoment> {
        val host = camera.reolink?.host ?: return emptyList()
        return readSeen(prefs(context).getString(KEY_SEEN + host, null)).map { (at, what) -> CameraMoment.own(at, what) }
    }

    internal fun readSeen(kept: String?): List<Pair<Long, CameraAlert.Seen>> = kept.orEmpty().split(' ').mapNotNull { one ->
        val at = one.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
        val what = CameraAlert.Seen.entries.firstOrNull { it.name == one.substringAfter(':') } ?: return@mapNotNull null
        at to what
    }

    /** [kept] with someone seen at [now]; as it was when they are still there. */
    internal fun withSeen(kept: String?, now: Long, what: CameraAlert.Seen): String {
        val before = readSeen(kept)
        if (before.firstOrNull()?.let { now - it.first in 0 until AGAIN_MS } == true) return kept.orEmpty()
        return (listOf(now to what) + before).take(KEPT).joinToString(" ") { "${it.first}:${it.second.name}" }
    }

    private fun keep(context: Context, camera: Camera, what: CameraAlert.Seen) {
        val key = KEY_SEEN + (camera.reolink?.host ?: return)
        val kept = prefs(context).getString(key, null)
        val now = withSeen(kept, System.currentTimeMillis(), what)
        if (now != kept) prefs(context).edit().putString(key, now).apply()
    }

    private suspend fun saw(context: Context, camera: Camera, said: String) = withContext(Dispatchers.Main) {
        if (said == "ready" || said == "gone") heard(camera) { copy(listening = said == "ready") }
        val what = seen(said) ?: return@withContext
        heard(camera) { Heard(true, what, System.currentTimeMillis()) }
        if (isPerson(what)) keep(context, camera, what)
        val before = last[camera.link]
        val now = SystemClock.elapsedRealtime()
        if (!tells(what, levelOf(camera, _levels.value), before?.first, before?.let { now - it.second })) return@withContext
        if (System.currentTimeMillis() < _muted.value) return@withContext
        if (_quiet.value && isNight(LocalTime.now())) return@withContext
        if (_asking.value != null || CameraView.grid || CameraView.camera?.link == camera.link) return@withContext // being watched
        last[camera.link] = what to now
        _showing.value = CameraAlert(Cameras.saved.value.firstOrNull { it.link == camera.link } ?: camera, what)
    }

    internal fun seen(said: String): CameraAlert.Seen? = when (said) {
        "person" -> CameraAlert.Seen.PERSON
        "visitor" -> CameraAlert.Seen.VISITOR
        "vehicle" -> CameraAlert.Seen.VEHICLE
        "animal" -> CameraAlert.Seen.ANIMAL
        "motion" -> CameraAlert.Seen.MOTION
        else -> null
    }

    /** Whether to show [what], [sinceMs] after this camera's last bubble, which was about [before]. */
    internal fun tells(what: CameraAlert.Seen, level: Level, before: CameraAlert.Seen?, sinceMs: Long?): Boolean = when {
        level == Level.OFF || level == Level.PERSON && !isPerson(what) -> false
        before == null || sinceMs == null || sinceMs >= AGAIN_MS -> true
        // First only "activity" or a car, then there is a person.
        else -> isPerson(what) && !isPerson(before) || before == CameraAlert.Seen.MOTION && what != CameraAlert.Seen.MOTION
    }

    private fun isPerson(what: CameraAlert.Seen) = what == CameraAlert.Seen.PERSON || what == CameraAlert.Seen.VISITOR

    internal fun isNight(time: LocalTime) = time.hour >= 22 || time.hour < 7

    fun done(alert: CameraAlert) { _showing.compareAndSet(alert, null) }

    // Holding Back asks what to do with it. The highlight stays on the page, so nothing pressed for a film ends up here.
    private var held: CameraAlert? = null
    private var opened = false

    /** A Back press begun while a bubble shows is on: the picture-in-picture window doesn't take it for its own. */
    val pressing: Boolean get() = held != null

    /** First look at the remote's keys (LauncherHost). A short Back press stays the page's. */
    fun onKey(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        if (down && event.repeatCount == 0) {
            held = _showing.value
            opened = false
            return false
        }
        val alert = held ?: return false
        if (!opened && (event.isLongPress || event.eventTime - event.downTime >= HOLD_MS)) {
            opened = true
            done(alert)
            _asking.value = alert
        }
        if (down) return true
        held = null
        return opened
    }
}
