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
    enum class Seen { PERSON, VISITOR, MOTION }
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
    /** One bubble a minute for a camera: someone in front of it is seen again and again. */
    internal const val AGAIN_MS = 60_000L
    internal const val SHOWN_MS = 12_000L
    private const val HOLD_MS = 500L
    private const val TRY_AGAIN_MS = 30_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = AtomicBoolean(false)
    private val _levels = MutableStateFlow<Map<String, Level>>(emptyMap())
    val levels: StateFlow<Map<String, Level>> = _levels.asStateFlow()
    private val _quiet = MutableStateFlow(false)
    /** No bubbles from 10 at night to 7 in the morning. */
    val quietAtNight: StateFlow<Boolean> = _quiet.asStateFlow()
    private val _showing = MutableStateFlow<CameraAlert?>(null)
    val showing: StateFlow<CameraAlert?> = _showing.asStateFlow()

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
                if (facts[0].toInt() == ReolinkHelper.SEEN) cameras.getOrNull(facts[1].toInt())?.let { saw(it, said) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            // The helper is gone.
        } finally {
            closing.cancel()
        }
    }

    private val last = HashMap<String, Pair<CameraAlert.Seen, Long>>()

    private suspend fun saw(camera: Camera, said: String) = withContext(Dispatchers.Main) {
        val what = seen(said) ?: return@withContext
        val before = last[camera.link]
        val now = SystemClock.elapsedRealtime()
        if (!tells(what, levelOf(camera, _levels.value), before?.first, before?.let { now - it.second })) return@withContext
        if (_quiet.value && isNight(LocalTime.now())) return@withContext
        if (CameraView.grid || CameraView.camera?.link == camera.link) return@withContext // being watched
        last[camera.link] = what to now
        _showing.value = CameraAlert(Cameras.saved.value.firstOrNull { it.link == camera.link } ?: camera, what)
    }

    internal fun seen(said: String): CameraAlert.Seen? = when (said) {
        "person" -> CameraAlert.Seen.PERSON
        "visitor" -> CameraAlert.Seen.VISITOR
        "motion" -> CameraAlert.Seen.MOTION
        else -> null
    }

    /** Whether to show [what], [sinceMs] after this camera's last bubble, which was about [before]. */
    internal fun tells(what: CameraAlert.Seen, level: Level, before: CameraAlert.Seen?, sinceMs: Long?): Boolean = when {
        level == Level.OFF || level == Level.PERSON && what == CameraAlert.Seen.MOTION -> false
        before == null || sinceMs == null || sinceMs >= AGAIN_MS -> true
        // First only "activity", then it turns out to be a person.
        else -> before == CameraAlert.Seen.MOTION && what != CameraAlert.Seen.MOTION
    }

    internal fun isNight(time: LocalTime) = time.hour >= 22 || time.hour < 7

    fun done(alert: CameraAlert) { _showing.compareAndSet(alert, null) }

    // Holding Back opens the camera. The highlight stays on the page, so nothing pressed for a film ends up here.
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
            CameraView.open(alert.camera)
        }
        if (down) return true
        held = null
        return opened
    }
}
