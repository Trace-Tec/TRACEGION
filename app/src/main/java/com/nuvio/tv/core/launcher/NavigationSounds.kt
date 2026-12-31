package com.nuvio.tv.core.launcher

import android.content.Context
import android.view.KeyEvent
import com.nuvio.tv.core.launcher.SpaceSounds.Sound
import com.nuvio.tv.ui.navigation.Screen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The launcher's sound effects (Settings → Appearance, on by default): a tick when the D-pad moves the highlight, and
 * sounds for OK, Back, the side menu and the loading screen. Compose consumes a D-pad press only when it moves focus, so
 * a press at a row's edge stays silent. Silent on the player screens, where the D-pad seeks or changes channel.
 */
object NavigationSounds {
    private const val PREFS = "launcher_navigation_sounds"
    /** Its own key: "enabled" was the switch of the system click these sounds took the place of, off by default. */
    private const val KEY_ON = "space_sounds"
    private val playbackRoutes = listOf(
        Screen.Player.route.substringBefore('/'),
        Screen.LiveTvPlayer.route,
        Screen.LiveTvMultiview.route,
        Screen.SportsMultiview.route,
    )

    private val _enabled = MutableStateFlow(true)
    private var loaded = false

    /** The current Navigation route, set by `LauncherNavigationEffects`. */
    @Volatile
    var route: String? = null

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): StateFlow<Boolean> {
        if (!loaded) { _enabled.value = prefs(context).getBoolean(KEY_ON, true); loaded = true }
        return _enabled.asStateFlow()
    }

    fun setEnabled(context: Context, on: Boolean) {
        enabled(context); _enabled.value = on; prefs(context).edit().putBoolean(KEY_ON, on).apply()
    }

    /** After the activity dispatched [event]; [handled] is whether something consumed it. */
    fun onKeyDispatched(context: Context, event: KeyEvent, handled: Boolean) {
        if (!handled || event.action != KeyEvent.ACTION_DOWN || !enabled(context).value) return
        val sound = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> Sound.MOVE
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> Sound.SELECT
            KeyEvent.KEYCODE_BACK -> Sound.BACK
            else -> return
        }
        // Held down: only the highlight keeps ticking.
        if (event.repeatCount > 0 && sound != Sound.MOVE || playing()) return
        SpaceSounds.play(context, sound)
    }

    /** The side menu slid open. */
    fun onMenuOpened(context: Context) {
        if (enabled(context).value && !playing()) SpaceSounds.play(context, Sound.MENU)
    }

    /** The loading screen started. */
    fun onStart(context: Context) {
        if (enabled(context).value) SpaceSounds.play(context, Sound.START)
    }

    private fun playing(): Boolean {
        val r = route ?: return false
        return playbackRoutes.any { r == it || r.startsWith("$it/") || r.startsWith("$it?") }
    }
}
