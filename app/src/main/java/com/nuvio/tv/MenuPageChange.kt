package com.nuvio.tv

import android.content.Context
import android.graphics.drawable.Animatable2
import android.widget.ImageView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.nuvio.tv.core.performance.PerformanceMode
import com.nuvio.tv.livetv.ui.LiveTvPipEntryPoint
import com.nuvio.tv.ui.components.pageBackground
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One page to the next from the side menu, on a slow box (Performance Mode).
 *
 * Closing the menu, letting go of Live TV's video and building the new page used to share one frame, and the screen
 * stood still until all of it was done. Now the page fades out under the closing menu at once, the heavy work is done
 * while nothing on screen moves, and the new page fades in when the frames come on time again. The cover is one plain
 * layer: a fade between two whole pages is too much for such a box.
 */
internal class MenuPageChange(private val scope: CoroutineScope, private val context: Context) {
    private val shade = Animatable(0f)
    private var job: Job? = null
    var covering by mutableStateOf(false)
        private set
    val alpha: Float get() = shade.value

    fun go(from: String?, to: String, navigate: () -> Unit) {
        if (from == to || !PerformanceMode.active.value) { navigate(); return }
        job?.cancel()
        covering = true
        job = scope.launch {
            shade.animateTo(1f, tween(OUT_MS))
            if (from == Screen.LiveTv.route && to != Screen.Sports.route) stopLiveTv()
            navigate()
            untilSmooth()
            shade.animateTo(0f, tween(IN_MS))
            covering = false
        }
    }

    /** The decoder is let go of on the player's own thread; taking its picture away before that made the screen wait for it. */
    private suspend fun stopLiveTv() {
        val playback = EntryPointAccessors.fromApplication(context.applicationContext, LiveTvPipEntryPoint::class.java).liveTvPlayback()
        // The channel carries on in Home's Live TV row (Settings > Live TV).
        if (playback.guidePreview != null || playback.playingChannel == null) return
        playback.stop()
        delay(VIDEO_MS)
    }

    private suspend fun untilSmooth() {
        var last = withFrameNanos { it }
        val end = last + LONGEST_MS * 1_000_000L
        var calm = 0
        while (calm < CALM_FRAMES && last < end) {
            val now = withFrameNanos { it }
            calm = if (isCalm(now - last)) calm + 1 else 0
            last = now
        }
    }

    internal companion object {
        const val OUT_MS = 60
        const val IN_MS = 100
        const val VIDEO_MS = 40L
        const val LONGEST_MS = 450L
        const val CALM_FRAMES = 2

        /** A frame that kept time, or missed by one. */
        fun isCalm(nanos: Long): Boolean = nanos < 40_000_000L
    }
}

@Composable
internal fun rememberMenuPageChange(): MenuPageChange {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    return remember(scope, context) { MenuPageChange(scope, context) }
}

/** Over the pages, under the side menu. */
@Composable
internal fun MenuPageCover(change: MenuPageChange) {
    if (!change.covering) return
    Box(Modifier.fillMaxSize().graphicsLayer {
        alpha = change.alpha
        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha // One picture: it needs no layer of its own the size of the screen
    }.pageBackground(), contentAlignment = Alignment.Center) {
        if (NuvioTheme.skin.monolith) AndroidView(factory = { context ->
            ImageView(context).apply {
                setImageResource(R.drawable.monolith_waiting)
                (drawable as? Animatable2)?.start()
            }
        })
    }
}
