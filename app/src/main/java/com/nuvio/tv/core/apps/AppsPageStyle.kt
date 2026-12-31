package com.nuvio.tv.core.apps

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How the Apps page shows its apps (Settings › Launcher). In the tile shape's file, so Settings Sync carries it with the rest. */
enum class AppsPageStyle(val key: String) {
    /** One big card at a time, turning on a wheel. */
    ROLODEX("rolodex"),
    /** Big tiles side by side. */
    TILES("tiles");

    companion object {
        private const val PREFS = "launcher_app_tile_shape"
        private const val KEY = "page_style"
        private val _value = MutableStateFlow(ROLODEX)
        val value: StateFlow<AppsPageStyle> = _value.asStateFlow()
        @Volatile private var loaded = false

        private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        fun ensureLoaded(context: Context) {
            if (loaded) return
            val saved = prefs(context).getString(KEY, null)
            _value.value = entries.firstOrNull { it.key == saved } ?: ROLODEX
            loaded = true
        }

        /** Settings Sync wrote this from another TV: read it again. */
        fun reload(context: Context) { loaded = false; ensureLoaded(context) }

        fun set(context: Context, style: AppsPageStyle) {
            loaded = true
            prefs(context).edit().putString(KEY, style.key).apply()
            _value.value = style
        }
    }
}

@Composable
fun rememberAppsPageStyle(): AppsPageStyle {
    val context = LocalContext.current
    remember(context) { AppsPageStyle.ensureLoaded(context) }
    return AppsPageStyle.value.collectAsState().value
}
