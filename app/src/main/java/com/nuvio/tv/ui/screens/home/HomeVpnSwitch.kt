package com.nuvio.tv.ui.screens.home

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nuvio.vpn.android.VpnPlaybackProtection
import com.nuvio.vpn.android.VpnSettingsController
import kotlinx.coroutines.delay

/** Switched on but not even connecting after this many seconds (Android's permission was refused, say): not working. */
private const val NOT_STARTED_S = 15
private const val RECONNECT_MS = 25_000L

/** What Home's VPN bubble offers to do. */
internal enum class VpnPress { OWN_OFF, OWN_ON, SET_UP_LOGIN, OPEN_PIA }

/**
 * [ownReady]: a VPN profile is saved in the app; [needsLogin]: its user name is missing; [ownOn]: the app's own VPN is
 * switched on; [otherVpn]: another app's VPN is connected, which only that app can switch off.
 */
internal fun vpnPress(ownReady: Boolean, needsLogin: Boolean, ownOn: Boolean, otherVpn: Boolean): VpnPress = when {
    ownOn -> VpnPress.OWN_OFF
    !ownReady || otherVpn -> VpnPress.OPEN_PIA
    needsLogin -> VpnPress.SET_UP_LOGIN
    else -> VpnPress.OWN_ON
}

/**
 * The app's own VPN (Settings, VPN), switched on and off from Home without leaving it. It uses a provider's OpenVPN or
 * WireGuard file, such as Private Internet Access's, and covers everything this app does, not the other apps on the TV.
 */
@Stable
internal class HomeVpnSwitch(context: Context) {
    private var state by mutableStateOf<VpnSettingsController.State?>(null)
    private var switchOnAfterChoosing = false
    private val controller = VpnSettingsController(context, ::onState)

    /** One of [VpnSettingsController]'s LINK values. */
    var link by mutableIntStateOf(VpnSettingsController.LINK_OFF)
        internal set

    private val profile: VpnSettingsController.Profile?
        get() = state?.profiles?.let { all -> all.firstOrNull { it.selected } ?: all.firstOrNull { it.readable } }

    val ready: Boolean get() = profile != null
    val needsLogin: Boolean get() = profile?.login == VpnSettingsController.LOGIN_REQUIRED
    val on: Boolean get() = (state?.mode ?: VpnSettingsController.MODE_OFF) != VpnSettingsController.MODE_OFF

    /** Set in Settings to protect only what plays. */
    val playbackOnly: Boolean get() = on && state?.mode != VpnSettingsController.MODE_APP

    fun switch(on: Boolean) {
        val chosen = profile ?: return
        if (!on) controller.setMode(VpnSettingsController.MODE_OFF)
        else if (chosen.selected) controller.setMode(VpnSettingsController.MODE_APP)
        else {
            switchOnAfterChoosing = true
            controller.selectProfile(chosen.id)
        }
    }

    private fun onState(next: VpnSettingsController.State) {
        state = next
        if (switchOnAfterChoosing && !next.busy && next.profiles.any { it.selected }) {
            switchOnAfterChoosing = false
            controller.setMode(VpnSettingsController.MODE_APP)
        }
    }

    /** Off, and on again once it has let go. */
    suspend fun reconnect() {
        if (!on) return
        switch(false)
        kotlinx.coroutines.withTimeoutOrNull(RECONNECT_MS) { while (state?.busy == true || on || VpnSettingsController.link() != VpnSettingsController.LINK_OFF) delay(250) }
        delay(500)
        turnOn()
    }

    /** Off, until it has let go. */
    suspend fun turnOff() {
        switch(false)
        kotlinx.coroutines.withTimeoutOrNull(RECONNECT_MS) { while (state?.busy == true || on || VpnSettingsController.link() != VpnSettingsController.LINK_OFF) delay(150) }
        delay(500) // Android takes the VPN's network away a moment later.
    }

    /** On, until it is connected or has given up. */
    suspend fun turnOn() {
        switch(true)
        kotlinx.coroutines.withTimeoutOrNull(RECONNECT_MS) {
            while (VpnSettingsController.link().let { it != VpnSettingsController.LINK_CONNECTED && it != VpnSettingsController.LINK_FAILED }) delay(250)
        }
    }

    fun refresh() = controller.refresh()
    fun close() = controller.close()
}

@Composable
internal fun rememberHomeVpnSwitch(): HomeVpnSwitch {
    val context = LocalContext.current
    val switch = remember(context) { HomeVpnSwitch(context) }
    DisposableEffect(switch) {
        switch.refresh()
        val changes = runCatching { VpnPlaybackProtection.observeSettings { switch.refresh() } }.getOrNull()
        onDispose {
            runCatching { changes?.close() }
            switch.close()
        }
    }
    LaunchedEffect(switch, switch.on, switch.playbackOnly) {
        if (!switch.on) switch.link = VpnSettingsController.LINK_OFF
        // It connects by itself when something plays.
        else if (switch.playbackOnly) switch.link = VpnSettingsController.LINK_CONNECTED
        else {
            var notStarted = 0
            while (true) {
                val now = VpnSettingsController.link()
                notStarted = if (now == VpnSettingsController.LINK_OFF) notStarted + 1 else 0
                switch.link = if (notStarted > NOT_STARTED_S) VpnSettingsController.LINK_FAILED else now
                delay(1_000)
            }
        }
    }
    return switch
}
