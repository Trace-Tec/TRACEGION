package com.nuvio.tv.core.launcher

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RawRes
import com.nuvio.tv.R

/**
 * Monolith's own sounds, short enough to be kept ready in memory. Everything happens on a thread of its own, so a key
 * press never waits for the sound. They mix with whatever plays and take no audio focus.
 */
internal object SpaceSounds {
    enum class Sound(@param:RawRes val file: Int, val volume: Float) {
        MOVE(R.raw.space_move, 0.45f),
        SELECT(R.raw.space_select, 0.60f),
        BACK(R.raw.space_back, 0.50f),
        MENU(R.raw.space_menu, 0.50f),
        /** Over the loading screen. */
        START(R.raw.space_start, 0.80f)
    }

    /** Holding a direction ticks at most this often. */
    private const val MOVE_GAP_MS = 75L

    private val handler by lazy { Handler(HandlerThread("SpaceSounds").apply { start() }.looper) }

    // Only touched on the thread above.
    private var pool: SoundPool? = null
    private val ids = HashMap<Sound, Int>()
    private val ready = HashSet<Int>()
    private var waiting: Sound? = null

    private var movedAt = 0L

    /** Reads the sounds, so the first press is heard. */
    fun prepare(context: Context) {
        val app = context.applicationContext
        handler.post { open(app) }
    }

    fun play(context: Context, sound: Sound) {
        if (sound == Sound.MOVE) {
            val now = SystemClock.uptimeMillis()
            if (now - movedAt < MOVE_GAP_MS) return
            movedAt = now
        }
        val app = context.applicationContext
        handler.post {
            val pool = open(app) ?: return@post
            val id = ids[sound] ?: return@post
            // The first sound of all is asked for before it has been read: it starts as soon as it is.
            if (id in ready) pool.play(id, sound.volume, sound.volume, 1, 0, 1f) else if (sound == Sound.START) waiting = sound
        }
    }

    private fun open(app: Context): SoundPool? {
        pool?.let { return it }
        return runCatching {
            SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            ).build().also { made ->
                made.setOnLoadCompleteListener { _, id, status ->
                    if (status == 0) handler.post {
                        ready += id
                        waiting?.takeIf { ids[it] == id }?.let { made.play(id, it.volume, it.volume, 1, 0, 1f); waiting = null }
                    }
                }
                Sound.entries.forEach { ids[it] = made.load(app, it.file, 1) }
                pool = made
            }
        }.onFailure { Log.w("SpaceSounds", "No sounds", it) }.getOrNull()
    }
}
