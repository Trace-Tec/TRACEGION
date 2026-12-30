package com.nuvio.tv.ui.screens.profile

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext

/**
 * A slow box closes the launcher when another app needs the memory (a VPN app, say), and coming back then began at the
 * profile picker, as if the TV had just been switched on. This remembers that a profile was in use, so the launcher opens
 * on it again while "Return to Profile Picker After" isn't up. Never for a profile with a PIN, and not after a restart.
 */
object ProfileResume {
    private const val PREFS = "launcher_profile_resume"
    private const val AT = "at"
    private const val BOOT = "boot"

    @Volatile private var inUse = false

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun boot(context: Context) = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    /** A profile without a PIN is ([on]) or isn't in use. */
    fun setInUse(context: Context, on: Boolean) {
        inUse = on
        if (on) noteHere(context) else prefs(context).edit().clear().apply()
    }

    /** The launcher is on screen, or is just leaving it. */
    fun noteHere(context: Context) {
        if (inUse) prefs(context).edit().putLong(AT, SystemClock.elapsedRealtime()).putInt(BOOT, boot(context)).apply()
    }

    /** Whether the launcher can open on the profile that was in use. */
    fun canResume(context: Context): Boolean {
        val saved = prefs(context)
        return saved.getInt(BOOT, -1) == boot(context) && !ProfileIdleStore.onStandby(context) &&
            stillHere(saved.getLong(AT, -1L), SystemClock.elapsedRealtime(), ProfileIdleStore.get(context))
    }

    /** [limitMinutes] is the idle limit; 0 means never back to the picker. */
    internal fun stillHere(leftAt: Long, now: Long, limitMinutes: Int): Boolean =
        leftAt in 0..now && (limitMinutes <= 0 || now - leftAt < limitMinutes * 60_000L)
}

/** Keeps [ProfileResume] up to date with whether a profile without a PIN is in use. */
@Composable
internal fun ProfileResumeEffect(inUse: Boolean) {
    val context = LocalContext.current
    LaunchedEffect(inUse) { ProfileResume.setInUse(context, inUse) }
}
