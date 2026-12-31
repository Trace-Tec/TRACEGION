package com.nuvio.tv.core.performance

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether the remote is at rest. On a slow box (Performance Mode) what moves by itself, sliding titles and the pulse of
 * the highlight, stands still while the user is on the way somewhere, so every frame goes to that. A playing channel
 * makes the difference felt most: its picture and the page share the same small chip.
 */
object RemoteRest {
    private const val REST_MS = 800L

    /** For what is composed: changes only when the remote starts being used, and once it is let go. */
    var resting by mutableStateOf(true)
        private set

    @Volatile private var usedAt = 0L
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val rest = Runnable { resting = true }

    /** For what only draws: asked in the middle of its own loop. */
    val restingNow: Boolean get() = SystemClock.uptimeMillis() - usedAt >= REST_MS

    /** A key went down. Called on the main thread for every one, so it does next to nothing. */
    fun onKeyDown() {
        if (!PerformanceMode.active.value) return
        usedAt = SystemClock.uptimeMillis()
        if (resting) resting = false
        handler.removeCallbacks(rest)
        handler.postDelayed(rest, REST_MS)
    }
}
