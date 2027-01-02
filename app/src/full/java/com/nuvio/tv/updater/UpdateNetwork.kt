package com.nuvio.tv.updater

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.nuvio.tv.R
import com.nuvio.tv.livetv.data.OutsideVpn
import com.nuvio.tv.updater.model.AppUpdate
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * How updates are fetched: outside the app's own VPN, which stays on for everything else. GitHub answers only so many
 * questions an hour from one address, and a VPN's address is shared by a great many people.
 */
internal object UpdateNetwork {
    /** The release's file keeps its name (tracegion-publish.yml). */
    private const val APK = "tracegion-launcher.apk"

    fun outsideVpn(client: OkHttpClient): OkHttpClient = client.newBuilder().socketFactory(OutsideVpn.socketFactory).build()

    /** The newest release from its page's address, which has no such limit: without its notes, size and checksum. */
    fun latestFromPage(client: OkHttpClient, owner: String, repo: String): AppUpdate? {
        val page = "https://github.com/$owner/$repo/releases/latest"
        val request = Request.Builder().url(page).head().build()
        val tag = client.newBuilder().followRedirects(false).followSslRedirects(false).build().newCall(request).execute().use { response ->
            if (!response.isRedirect) throw IOException("HTTP ${response.code}")
            tagOf(response.header("Location"))
        } ?: return null
        return AppUpdate(
            tag = tag, title = tag, notes = "", releaseUrl = page, assetName = APK,
            assetUrl = "https://github.com/$owner/$repo/releases/download/$tag/$APK", assetSizeBytes = null
        )
    }

    /** "v1.3.46" of ".../releases/tag/v1.3.46"; null without a release. */
    internal fun tagOf(address: String?): String? =
        address?.substringAfter("/releases/tag/", "")?.substringBefore('?')?.takeIf { VersionUtils.parse(it) != null }

    /** What to say of a [problem]: another app's VPN can't be gone around, only switched off. */
    fun words(context: Context, problem: String): String = if (!vpnOn(context)) problem else context.getString(R.string.update_vpn_blocks)

    private fun vpnOn(context: Context): Boolean = runCatching {
        val networks = context.getSystemService(ConnectivityManager::class.java)
        networks?.getNetworkCapabilities(networks.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }.getOrDefault(false)
}
