package com.nuvio.tv.livetv.data

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import com.nuvio.tv.livetv.model.LiveTvLoadReport
import com.nuvio.tv.ui.screens.settings.MemoryBudget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Tells the app when to let go of things it can read again (guide hours off screen, pictures).
 *
 * Two signals: Android's own warnings (the box is short of memory, or the app left the screen),
 * and the app's own memory limit getting nearly full. Android never warns about the second, and
 * it is the one that crashes small TVs (a 224 MB limit full while the box itself has room).
 * Nothing playing, recording or on screen is touched.
 */
object MemoryPressure {
    enum class Reason { APP_LIMIT, SYSTEM_LOW, LEFT_SCREEN }

    private val _events = MutableSharedFlow<Reason>(extraBufferCapacity = 4)
    val events: SharedFlow<Reason> = _events.asSharedFlow()

    private var started = false
    @Volatile private var lastAppLimitAt = 0L
    @Volatile private var lastSystemLowAt = 0L
    @Volatile private var lastReportAt = 0L

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                when {
                    // In the background (and possibly next to be closed), or every screen hidden.
                    level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> _events.tryEmit(Reason.LEFT_SCREEN)
                    // On screen, but the box is running low (older Android versions send this).
                    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> _events.tryEmit(Reason.SYSTEM_LOW)
                }
            }
            override fun onLowMemory() { _events.tryEmit(Reason.SYSTEM_LOW) }
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        })
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            val highShare = if (MemoryBudget.isLowRamTier) 0.72 else HIGH_SHARE
            var highReadings = 0
            while (true) {
                delay(CHECK_MS)
                checkSystem(app)
                val rt = Runtime.getRuntime()
                val max = rt.maxMemory()
                val used = rt.totalMemory() - rt.freeMemory()
                // Two readings in a row, so garbage the app is about to clear doesn't count.
                highReadings = if (max > 0 && used > max * highShare) highReadings + 1 else 0
                val now = System.currentTimeMillis()
                if (highReadings >= 2 && now - lastAppLimitAt >= COOL_DOWN_MS) {
                    lastAppLimitAt = now
                    highReadings = 0
                    trimPictures(app)
                    _events.tryEmit(Reason.APP_LIMIT)
                    if (now - lastReportAt >= REPORT_EVERY_MS) {
                        lastReportAt = now
                        LiveTvLoadReport.add("Memory nearly full (${used shr 20} of ${max shr 20} MB): " +
                            "let go of guide hours and pictures not on screen")
                    }
                }
            }
        }
    }

    /**
     * Android 14 no longer warns an app on screen that the TV is running out ([ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW]):
     * a 1.5 GB stick closed the launcher while it was being used. So the free memory is read here, and let go of early.
     */
    private fun checkSystem(app: Context) {
        val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val ram = ActivityManager.MemoryInfo().also { info -> if (runCatching { manager.getMemoryInfo(info) }.isFailure) return }
        val now = System.currentTimeMillis()
        if (!runningOut(ram.lowMemory, ram.availMem, ram.threshold) || now - lastSystemLowAt < SYSTEM_COOL_DOWN_MS) return
        lastSystemLowAt = now
        makeRoom(app)
    }

    internal fun runningOut(low: Boolean, free: Long, threshold: Long): Boolean = low || (threshold > 0 && free < threshold * 3 / 2)

    /** Lets go of all that can be read again: the TV is short of memory, or something large is about to start on a small one. */
    fun makeRoom(context: Context) {
        trimPictures(context.applicationContext)
        _events.tryEmit(Reason.SYSTEM_LOW)
    }

    /**
     * Pictures sit in the app's own memory, and the picture loader only trims itself on Android's
     * warnings, never when the app's own limit fills up: halve it here (it refills as you browse).
     */
    private fun trimPictures(context: Context) {
        runCatching {
            coil3.SingletonImageLoader.get(context).memoryCache?.let { cache -> cache.trimToSize(cache.size / 2) }
        }
    }

    private const val CHECK_MS = 15_000L
    private const val HIGH_SHARE = 0.85
    private const val SYSTEM_COOL_DOWN_MS = 3 * 60_000L
    private const val COOL_DOWN_MS = 2 * 60_000L
    private const val REPORT_EVERY_MS = 60 * 60_000L
}
