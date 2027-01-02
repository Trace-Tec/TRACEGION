package com.nuvio.tv.updater

import android.os.Build

/** How an update gets installed. */
internal enum class UpdateInstallRoute {
    /** Android's installer screen. */
    SYSTEM_INSTALLER,
    /** The app's own install session; with the compiled profile unless Optimize Updates During Install is off. */
    SESSION,
    /** The app's own install session with the compiled profile (Optimize Updates During Install). */
    SESSION_OPTIMIZED,
}

/**
 * From Android 13 an update through Android's installer screen counts as a local file, which puts the
 * restricted-settings block back on the app and switches off the Home button override set up from the phone
 * (Chromecast, Google TV Streamer). The app's own session marks it as an update from its own releases
 * ([ApkInstaller.install]), so from Android 13 every update goes that way.
 *
 * The profile is compiled during that install: the app is closed a minute or two, once, and back at full speed. In two
 * steps (1.3.41 to 1.3.46) it was closed twice. [UpdateFinish] and [UpdateOptimizeLater] finish what those versions put in.
 */
internal fun updateInstallRoute(sdkInt: Int, optimize: Boolean): UpdateInstallRoute = when {
    sdkInt >= Build.VERSION_CODES.TIRAMISU -> UpdateInstallRoute.SESSION
    sdkInt >= Build.VERSION_CODES.P && optimize -> UpdateInstallRoute.SESSION_OPTIMIZED
    else -> UpdateInstallRoute.SYSTEM_INSTALLER
}
