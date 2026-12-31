package com.nuvio.tv.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import androidx.annotation.ColorInt
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.roundToInt

/**
 * Draws the whole loading screen ([MonolithScene]) and its fade-out on its own thread and surface, so it stays smooth
 * while the main thread composes Home. The surface sits above the window, so Compose shows nothing under it once
 * [onFirstFrame] fires.
 */
internal class LaunchAnimationPlayer(
    context: Context,
    @param:ColorInt private val background: Int,
    /** The moment of the scene to begin at. */
    private val startMs: Long = 0L,
    private val onFirstFrame: () -> Unit
) : SurfaceHolder.Callback {

    /** Animation duration in ms once loaded, or null if its pictures failed to load. */
    val prepared = CompletableDeferred<Long?>()

    private val appContext = context.applicationContext
    private val thread = HandlerThread("LaunchAnimation", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val surfaceLock = Any()

    // Guarded by surfaceLock.
    private var holder: SurfaceHolder? = null

    // Everything below is only touched on the render thread.
    private var scene: MonolithScene? = null
    private var durationNanos = 0L
    private var onFinished: (() -> Unit)? = null
    private var started = false
    private var startNanos = -1L
    private var finishedAtNanos = -1L
    private var fadeRequested = false
    private var fadeStartNanos = -1L
    private var done = false
    private var frameScheduled = false
    private var firstFramePosted = false
    private val frameCallback = Choreographer.FrameCallback(::onFrame)

    init {
        handler.post(::load)
    }

    private fun load() {
        try {
            scene = MonolithScene(appContext)
            prepared.complete((MonolithScene.INTRO_MS - startMs).coerceAtLeast(1L))
        } catch (e: Exception) {
            Log.w(TAG, "Launch animation failed to load", e)
            prepared.complete(null)
        }
    }

    /** Starts playback; [onFinished] runs on the main thread once everything has appeared; the light goes on pulsing. */
    fun play(durationMs: Long, onFinished: () -> Unit) {
        handler.post {
            if (scene == null) {
                mainHandler.post(onFinished)
                return@post
            }
            durationNanos = durationMs * 1_000_000
            this.onFinished = onFinished
            started = true
            scheduleFrame()
        }
    }

    /** Fades the whole surface out, so whatever is behind it shows through. */
    fun fadeOut() {
        handler.post {
            fadeRequested = true
            scheduleFrame()
        }
    }

    private fun scheduleFrame() {
        if (!started || done || frameScheduled) return
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun onFrame(frameTimeNanos: Long) {
        frameScheduled = false
        val scene = scene ?: return
        if (startNanos < 0) startNanos = frameTimeNanos
        val progress = ((frameTimeNanos - startNanos).toFloat() / durationNanos).coerceIn(0f, 1f)
        if (progress >= 1f && finishedAtNanos < 0) {
            finishedAtNanos = frameTimeNanos
            onFinished?.let { callback -> mainHandler.post { callback() } }
        }
        if (fadeRequested && fadeStartNanos < 0) fadeStartNanos = frameTimeNanos
        val opacity = if (fadeStartNanos < 0) {
            1f
        } else {
            1f - ((frameTimeNanos - fadeStartNanos) / 1_000_000f / FADE_OUT_MS).coerceIn(0f, 1f)
        }
        val drawn = drawFrame(scene, startMs + (frameTimeNanos - startNanos) / 1_000_000f, opacity)
        if (drawn && !firstFramePosted) {
            firstFramePosted = true
            mainHandler.post(onFirstFrame)
        }
        if (opacity <= 0f) {
            done = true
            return
        }
        // Keep ticking until the opening finishes even without a surface, so the splash never waits on it.
        // After that, pause while there is no surface; surfaceCreated resumes the loop.
        if (drawn || finishedAtNanos < 0) scheduleFrame()
    }

    private fun drawFrame(scene: MonolithScene, ms: Float, opacity: Float): Boolean {
        synchronized(surfaceLock) {
            val target = holder ?: return false
            val canvas = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) target.lockHardwareCanvas() else target.lockCanvas()
            } catch (e: Exception) {
                null
            } ?: return false
            try {
                val alpha = (opacity * 255).roundToInt()
                if (alpha <= 0) {
                    canvas.drawColor(0, PorterDuff.Mode.CLEAR)
                    return true
                }
                canvas.drawColor(background)
                scene.draw(canvas, ms)
                // Scales every finished pixel by the fade, like a layer alpha but without an offscreen buffer.
                if (alpha < 255) canvas.drawColor(android.graphics.Color.argb(alpha, 0, 0, 0), PorterDuff.Mode.DST_IN)
                return true
            } finally {
                target.unlockCanvasAndPost(canvas)
            }
        }
    }

    fun release() {
        synchronized(surfaceLock) { holder = null }
        handler.post {
            done = true
            scene = null
        }
        thread.quitSafely()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        synchronized(surfaceLock) { this.holder = holder }
        handler.post(::scheduleFrame)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // Blocks until any in-flight frame is posted, so the surface is never used after this returns.
        synchronized(surfaceLock) { this.holder = null }
    }

    private companion object {
        const val TAG = "LaunchAnimation"
        const val FADE_OUT_MS = 300f
    }
}
