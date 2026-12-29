package com.nuvio.tv.ui.screens.home

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.nuvio.tv.R

/**
 * Switches Private Internet Access's own app on and off. The app has no silent switch for other apps, so this opens it
 * with the same request its own app shortcuts send (ExternallyUsed.kt in github.com/pia-foss/mobile-android).
 */
internal object PiaVpn {
    private const val PACKAGE = "com.privateinternetaccess.android"
    private const val CONNECT = "connection-screen"
    private const val DISCONNECT = "connection-screen-disconnect"

    private fun launchIntent(context: Context): Intent? = context.packageManager.run {
        getLeanbackLaunchIntentForPackage(PACKAGE) ?: getLaunchIntentForPackage(PACKAGE)
    }

    fun installed(context: Context): Boolean = launchIntent(context) != null

    fun switch(context: Context, on: Boolean) {
        val open = launchIntent(context)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val request = open?.let { Intent(it).setAction(if (on) CONNECT else DISCONNECT) }
        // Some Android versions refuse a request the app doesn't list in its manifest: then PIA just opens.
        if (!start(context, request) && !start(context, open)) {
            Toast.makeText(context, R.string.home_vpn_no_pia, Toast.LENGTH_LONG).show()
        }
    }

    private fun start(context: Context, intent: Intent?): Boolean = try {
        intent?.let(context::startActivity) != null
    } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }
}

/** True while PIA's app is on this TV; looked up again each time Home comes back. */
@Composable
internal fun rememberPiaInstalled(): Boolean {
    val context = LocalContext.current
    var installed by remember { mutableStateOf(PiaVpn.installed(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { installed = PiaVpn.installed(context) }
    return installed
}
