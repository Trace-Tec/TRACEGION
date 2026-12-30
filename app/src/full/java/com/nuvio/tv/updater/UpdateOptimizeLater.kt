package com.nuvio.tv.updater

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.nuvio.tv.BuildConfig
import java.io.File
import kotlinx.coroutines.flow.first

/**
 * Has Android compile an update once the TV is off. An update the user starts goes in without its compiled profile, so the
 * app is back sooner (updateInstallRoute); until it is compiled, Android runs the new version slower. In standby the same
 * version is installed once more from the app's own file, this time with the profile: nobody waits for that. Tried once a
 * version. Never while something records or plays.
 */
internal object UpdateOptimizeLater {
    private const val TAG = "UpdateInstall"

    /** The version noted before its install is the one running now, and hasn't been compiled yet. */
    fun isDue(notedTag: String?, installed: String, optimize: Boolean): Boolean =
        optimize && notedTag != null && !VersionUtils.isRemoteNewer(notedTag, installed)

    suspend fun isDue(preferences: UpdatePreferences): Boolean =
        isDue(preferences.optimizeLaterTag.first(), BuildConfig.VERSION_NAME, preferences.optimizeDuringInstall.first())

    suspend fun run(context: Context, preferences: UpdatePreferences, recording: () -> Boolean) {
        if (!UpdateJobService.canInstallSilently(context) || !isDue(preferences) || recording()) return
        if (context.getSystemService(PowerManager::class.java)?.isInteractive != false) return
        preferences.setOptimizeLaterTag(null)
        Log.i(TAG, "Compiling ${BuildConfig.VERSION_NAME} while the TV is off")
        ApkInstaller.install(context, File(context.applicationInfo.sourceDir), background = true, optimizeOnly = true)
    }
}
