package com.nuvio.tv.ui.screens.home

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.vpn.android.VpnSettingsController
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** What the check found. [ip]: the number websites see; [country]: where the VPN server is, as a name. */
internal data class VpnIp(val state: State, val ip: String? = null, val country: String? = null) {
    enum class State(val busy: Boolean = false) {
        CHECKING(true), RECONNECTING(true), CONNECTING(true), TURNING_OFF(true), OFF, PLAYBACK_ONLY, NO_IP, NO_NAMES, WORKING
    }
}

/**
 * Asks, through the VPN itself and nothing else, which IP number the internet sees. A VPN can say it is connected without
 * carrying anything, and then nothing answers here. Cloudflare's page is asked twice, by name and by number: only the
 * second answering means the VPN has a number but can't look up websites.
 */
internal object VpnIpCheck {
    private const val BY_NAME = "https://cloudflare.com/cdn-cgi/trace"
    private const val BY_NUMBER = "https://1.1.1.1/cdn-cgi/trace"
    private const val WAIT_MS = 7_000

    suspend fun run(context: Context): VpnIp = withContext(Dispatchers.IO) {
        val vpn = vpnNetwork(context) ?: return@withContext VpnIp(VpnIp.State.OFF)
        coroutineScope {
            val byName = async { ask(vpn, BY_NAME) }
            val byNumber = async { ask(vpn, BY_NUMBER) }
            found(byName.await(), byNumber.await())
        }
    }

    internal fun found(byName: String?, byNumber: String?): VpnIp {
        val named = byName?.let(::read)
        val numbered = byNumber?.let(::read)
        return when {
            named?.first != null -> VpnIp(VpnIp.State.WORKING, named.first, countryName(named.second))
            numbered?.first != null -> VpnIp(VpnIp.State.NO_NAMES, numbered.first, countryName(numbered.second))
            else -> VpnIp(VpnIp.State.NO_IP)
        }
    }

    /** "ip=" and "loc=" from the page's lines. */
    internal fun read(page: String): Pair<String?, String?> {
        fun line(name: String) = page.lineSequence().firstOrNull { it.startsWith("$name=") }?.substringAfter('=')?.trim()?.takeIf { it.isNotEmpty() }
        return line("ip")?.takeIf { ip -> ip.all { it.isLetterOrDigit() || it == '.' || it == ':' } } to line("loc")
    }

    private fun countryName(code: String?): String? =
        code?.takeIf { it.length == 2 }?.let { Locale("", it).displayCountry.takeIf { name -> name.isNotBlank() && name != it } }

    @Suppress("DEPRECATION")
    private fun vpnNetwork(context: Context): Network? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        fun isVpn(n: Network) = cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        return cm.activeNetwork?.takeIf(::isVpn) ?: cm.allNetworks.firstOrNull(::isVpn)
    }

    private fun ask(vpn: Network, address: String): String? = try {
        val connection = vpn.openConnection(URL(address)) as HttpURLConnection
        connection.connectTimeout = WAIT_MS
        connection.readTimeout = WAIT_MS
        try {
            if (connection.responseCode == 200) connection.inputStream.use { String(it.readNBytesUpTo(4_096), Charsets.US_ASCII) } else null
        } finally {
            connection.disconnect()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun java.io.InputStream.readNBytesUpTo(most: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(1_024)
        while (out.size() < most) {
            val n = read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}

private enum class VpnStep { CHECK, RECONNECT, TURN_ON, TURN_OFF, SPEED }

/**
 * Home's VPN button: the VPN's IP number, or in plain words that it has none, and the switch for it. While the VPN is on the
 * highlight starts on Close, so pressing OK twice changes nothing.
 */
@Composable
internal fun VpnIpDialog(own: HomeVpnSwitch, press: VpnPress, onSetUp: () -> Unit, onOpenPia: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var result by remember { mutableStateOf(VpnIp(VpnIp.State.CHECKING)) }
    var asked by remember { mutableIntStateOf(0) }
    var step by remember { mutableStateOf(VpnStep.CHECK) }
    var speed by remember { mutableStateOf<VpnSpeed?>(null) }
    LaunchedEffect(asked) {
        val now = step
        step = VpnStep.CHECK
        speed = null
        when (now) {
            VpnStep.CHECK -> Unit
            VpnStep.SPEED -> {
                val onVpn = result.state == VpnIp.State.WORKING || result.state == VpnIp.State.NO_NAMES
                var test = VpnSpeed(onVpn).also { speed = it }
                fun show(next: VpnSpeed) { test = next; speed = next }
                val used = VpnSpeedTest.run(outside = false) { show(test.copy(used = it)) }
                // Only the app's own VPN can be gone around; with another app's both would be the same.
                if (onVpn && own.on && used != null) VpnSpeedTest.run(outside = true) { show(test.copy(without = it)) }
                show(test.copy(running = false))
                return@LaunchedEffect
            }
            VpnStep.RECONNECT -> { result = VpnIp(VpnIp.State.RECONNECTING); own.reconnect() }
            VpnStep.TURN_ON -> { result = VpnIp(VpnIp.State.CONNECTING); own.turnOn() }
            VpnStep.TURN_OFF -> { result = VpnIp(VpnIp.State.TURNING_OFF); own.turnOff() }
        }
        result = VpnIp(VpnIp.State.CHECKING)
        val found = VpnIpCheck.run(context)
        result = when {
            found.state != VpnIp.State.OFF || !own.on -> found
            own.playbackOnly -> VpnIp(VpnIp.State.PLAYBACK_ONLY)
            // Switched on, and still nothing connected.
            else -> VpnIp(VpnIp.State.NO_IP)
        }
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocusAfterFrames() }
    val busy = result.state.busy || speed?.running == true
    fun start(next: VpnStep) { if (!busy) { step = next; asked++ } }
    val on = press == VpnPress.OWN_OFF
    NuvioDialog(onDismiss = onDismiss, title = stringResource(R.string.vpn_ip_title)) {
        VpnIpReport(result)
        if (!busy) LastDrop()
        speed?.let { VpnSpeedReport(it) }
        // The first and last buttons change their words, not their place, so the highlight stays put as the VPN goes on or off.
        SettingsDialogActionButton(
            text = stringResource(
                when (press) {
                    VpnPress.OWN_OFF -> R.string.update_close
                    VpnPress.OWN_ON -> R.string.vpn_ip_turn_on
                    VpnPress.SET_UP_LOGIN -> R.string.vpn_ip_set_up
                    VpnPress.OPEN_PIA -> R.string.vpn_ip_open_pia
                }
            ),
            onClick = {
                when (press) {
                    VpnPress.OWN_OFF -> onDismiss()
                    VpnPress.OWN_ON -> start(VpnStep.TURN_ON)
                    VpnPress.SET_UP_LOGIN -> onSetUp()
                    VpnPress.OPEN_PIA -> onOpenPia()
                }
            },
            primary = true, modifier = Modifier.fillMaxWidth().focusRequester(first),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
            SettingsDialogActionButton(text = stringResource(R.string.vpn_ip_again), onClick = { start(VpnStep.CHECK) }, modifier = Modifier.weight(1f))
            SettingsDialogActionButton(text = stringResource(R.string.vpn_speed_test), onClick = { start(VpnStep.SPEED) }, modifier = Modifier.weight(1f))
        }
        if (on && !own.playbackOnly) SettingsDialogActionButton(
            text = stringResource(R.string.vpn_ip_reconnect), onClick = { start(VpnStep.RECONNECT) }, modifier = Modifier.fillMaxWidth(),
        )
        SettingsDialogActionButton(
            text = stringResource(if (on) R.string.vpn_ip_turn_off else R.string.update_close),
            onClick = { if (on) start(VpnStep.TURN_OFF) else onDismiss() }, modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** When the app's own VPN last went away by itself, and why, so that can be told. */
@Composable
private fun LastDrop() {
    val why = when (VpnSettingsController.lastDrop()) {
        "NETWORK" -> R.string.vpn_drop_network
        "SWITCHED" -> R.string.vpn_drop_switched
        "SERVER" -> R.string.vpn_drop_server
        "STALLED" -> R.string.vpn_drop_stalled
        else -> return
    }
    val at = android.text.format.DateFormat.getTimeFormat(LocalContext.current).format(VpnSettingsController.lastDropAt())
    Text(
        stringResource(R.string.vpn_drop, at, stringResource(why)), style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
    )
}

@Composable
internal fun VpnIpReport(found: VpnIp) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(
                when (found.state) {
                    VpnIp.State.CHECKING -> R.string.vpn_ip_checking
                    VpnIp.State.RECONNECTING -> R.string.vpn_ip_reconnecting
                    VpnIp.State.CONNECTING -> R.string.vpn_ip_connecting
                    VpnIp.State.TURNING_OFF -> R.string.vpn_ip_turning_off
                    VpnIp.State.OFF -> R.string.vpn_ip_off
                    VpnIp.State.PLAYBACK_ONLY -> R.string.vpn_ip_playback
                    VpnIp.State.NO_IP -> R.string.vpn_ip_none
                    VpnIp.State.NO_NAMES -> R.string.vpn_ip_names
                    VpnIp.State.WORKING -> R.string.vpn_ip_working
                }
            ),
            style = MaterialTheme.typography.titleMedium,
            color = if (found.state == VpnIp.State.NO_IP || found.state == VpnIp.State.NO_NAMES) NuvioTheme.colors.Error else NuvioTheme.colors.TextPrimary,
            textAlign = TextAlign.Center,
        )
        found.ip?.let { ip ->
            Text(
                ip, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold,
                // An IPv6 number is more than twice as long.
                style = if (ip.length > 15) MaterialTheme.typography.titleLarge else MaterialTheme.typography.displaySmall,
                color = if (found.state == VpnIp.State.WORKING) VPN_ON else NuvioTheme.colors.TextPrimary,
            )
        }
        found.country?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.TextSecondary) }
    }
}
