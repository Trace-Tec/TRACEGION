package com.nuvio.tv.updater

import android.content.Context
import android.util.Log
import com.nuvio.tv.launcher.tour.Tours
import com.nuvio.tv.livetv.data.BackgroundWork
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Asks once after an update whether to finish it now. Until Android has compiled the new version everything takes several
 * times as long (a step in the guide: 172 ms of work in place of 40), and [UpdateOptimizeLater] waits for the TV to be
 * off, which whoever tries the update at once doesn't. Turned down, that one still does it.
 */
internal object UpdateFinish {
    enum class Step { NONE, ASK, WORKING }

    private const val TAG = "UpdateInstall"
    /** Home comes up first. */
    private const val AFTER_MS = 6_000L
    /** By then Android has closed the app, or it isn't going to. */
    private const val GIVE_UP_MS = 4 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var finish: () -> Unit = {}
    private val _step = MutableStateFlow(Step.NONE)
    val step: StateFlow<Step> = _step.asStateFlow()

    suspend fun askIfDue(context: Context, preferences: UpdatePreferences) {
        // The tour of what is new waits for it: until the update is finished everything is slow.
        Tours.held = UpdateJobService.canInstallSilently(context) && UpdateOptimizeLater.isDue(preferences)
        if (!Tours.held) return
        delay(AFTER_MS)
        if (BackgroundWork.onDemandPlaying.value) return
        finish = { install(context.applicationContext, preferences) }
        _step.value = Step.ASK
    }

    fun later() { _step.compareAndSet(Step.ASK, Step.NONE) }

    /** This version once more, from the app's own file, with the list of what to compile. Android closes the app for it. */
    fun now() { if (_step.compareAndSet(Step.ASK, Step.WORKING)) finish() }

    private fun install(context: Context, preferences: UpdatePreferences) {
        // Turned down, or refused: back to using it.
        scope.launch { UpdateInstallEnded.ends.collect { _step.value = Step.NONE } }
        scope.launch {
            preferences.setOptimizeLaterTag(null)
            runCatching { ApkInstaller.install(context, File(context.applicationInfo.sourceDir), background = false, optimizeOnly = true) }
                .onFailure { Log.w(TAG, "Compiling now failed", it); _step.value = Step.NONE }
            delay(GIVE_UP_MS)
            _step.value = Step.NONE
        }
    }
}
