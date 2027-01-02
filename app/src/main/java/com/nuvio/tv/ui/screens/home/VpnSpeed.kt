package com.nuvio.tv.ui.screens.home

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.livetv.data.OutsideVpn
import com.nuvio.tv.ui.theme.NuvioTheme
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

/** How fast something comes down, in megabits a second: [used], the way the app goes now, and [without] the app's own VPN. */
internal data class VpnSpeed(val onVpn: Boolean, val running: Boolean = true, val used: Double? = null, val without: Double? = null)

/** Downloads for a few seconds from Cloudflare, as its own speed test does, and keeps nothing. */
internal object VpnSpeedTest {
    private const val FROM = "https://speed.cloudflare.com/__down?bytes=25000000"
    private const val AT_ONCE = 4
    /** A connection takes a moment to get up to speed. */
    private const val WARM_MS = 1_500L
    private const val TEST_MS = 7_000L
    private const val STEP_MS = 250L

    private val client by lazy { OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build() }

    /** [outside] tests around the app's own VPN. [onNow] gets the speed so far. Null: nothing came. */
    suspend fun run(outside: Boolean, onNow: (Double) -> Unit): Double? = coroutineScope {
        val http = if (outside) client.newBuilder().socketFactory(OutsideVpn.socketFactory).build() else client
        val bytes = AtomicLong()
        val calls = ConcurrentHashMap.newKeySet<Call>()
        val workers = List(AT_ONCE) { launch(Dispatchers.IO) { take(http, calls, bytes) { isActive } } }
        try {
            delay(WARM_MS)
            val start = bytes.get()
            val began = SystemClock.elapsedRealtime()
            var speed: Double? = null
            while (SystemClock.elapsedRealtime() - began < TEST_MS && workers.any { it.isActive }) {
                delay(STEP_MS)
                speed = mbps(bytes.get() - start, SystemClock.elapsedRealtime() - began)?.also(onNow) ?: speed
            }
            speed
        } finally {
            workers.forEach { it.cancel() }
            calls.forEach { it.cancel() }
        }
    }

    private fun take(http: OkHttpClient, calls: MutableSet<Call>, bytes: AtomicLong, going: () -> Boolean) {
        val buffer = ByteArray(64 * 1024)
        try {
            while (going()) {
                val call = http.newCall(Request.Builder().url(FROM).build())
                calls += call
                call.execute().use { response ->
                    val from = response.body?.byteStream()
                    if (!response.isSuccessful || from == null) return
                    while (going()) {
                        val n = from.read(buffer)
                        if (n < 0) break
                        bytes.addAndGet(n.toLong())
                    }
                }
                calls -= call
            }
        } catch (_: IOException) {
            // Ended, or nothing gets through: what came so far counts.
        }
    }

    internal fun mbps(bytes: Long, ms: Long): Double? = if (bytes <= 0 || ms <= 0) null else bytes * 8 / 1_000.0 / ms

    /** "84", or "4.2" below ten. */
    internal fun words(mbps: Double): String = String.format(Locale.getDefault(), if (mbps < 9.95) "%.1f" else "%.0f", mbps)

    /** What it is enough for: 4K streams take up to 25 megabits a second, HD ones up to 8. */
    internal fun goodFor(mbps: Double): Int = when {
        mbps >= 25 -> R.string.vpn_speed_4k
        mbps >= 8 -> R.string.vpn_speed_hd
        else -> R.string.vpn_speed_slow
    }
}

@Composable
internal fun VpnSpeedReport(speed: VpnSpeed) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
        val used = speed.used
        Line(if (speed.onVpn) R.string.vpn_speed_with else R.string.vpn_speed_plain, used)
        if (speed.onVpn && speed.without != null) Line(R.string.vpn_speed_without, speed.without)
        Text(
            stringResource(
                when {
                    speed.running -> R.string.vpn_speed_testing
                    used == null -> R.string.vpn_speed_failed
                    else -> VpnSpeedTest.goodFor(used)
                }
            ),
            style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.TextSecondary, textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun Line(label: Int, mbps: Double?) {
    if (mbps == null) return
    Text(
        stringResource(label, VpnSpeedTest.words(mbps)), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
        color = NuvioTheme.colors.TextPrimary, textAlign = TextAlign.Center
    )
}
