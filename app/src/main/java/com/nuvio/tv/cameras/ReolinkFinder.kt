package com.nuvio.tv.cameras

import android.content.Context
import android.os.SystemClock
import com.nuvio.tv.R
import com.nuvio.tv.livetv.record.NetworkFolderFinder
import com.nuvio.tv.livetv.record.SmbDiscovery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Finds every Reolink on the home network and adds those that take one of the passwords: nobody has to know an address.
 * Reolinks such as the E1 don't answer ONVIF's search, but all of them listen on port 9000.
 */
internal object ReolinkFinder {
    /** What a camera says to a login. */
    sealed interface Answer {
        class Yes(val name: String) : Answer
        data object WrongLogin : Answer
        /** Nothing there, or no Reolink. */
        data object None : Answer
    }

    /** [cameras] took a password; [refused] are the addresses of Reolinks that took none. */
    class Found(val cameras: List<Camera>, val refused: List<String>)

    private const val PORT = 9000
    private const val CONNECT_MS = 1_200
    private const val ANSWER_MS = 15_000L

    /** Tries [passwords] on every Reolink there is, in their order, and saves the cameras that take one. */
    suspend fun addAll(context: Context, user: String, passwords: List<String>): Found = withContext(Dispatchers.IO) {
        val addresses = NetworkFolderFinder.homeNetwork(context)?.let { (ip, prefix) -> SmbDiscovery.networkAddresses(ip, prefix) }.orEmpty()
        val found = find(addresses, user, passwords, ::listens) { ask(context, it) }
        // One that is saved already keeps the name it has here.
        val names = Cameras.saved.value.mapNotNull { camera -> camera.reolink?.host?.let { it to camera.name } }.toMap()
        val cameras = found.cameras.map { camera -> names[camera.reolink?.host]?.let { camera.copy(name = it) } ?: camera }
        if (cameras.isNotEmpty()) Cameras.add(context, cameras)
        Found(cameras, found.refused)
    }

    internal suspend fun find(
        addresses: List<String>,
        user: String,
        passwords: List<String>,
        listens: suspend (String) -> Boolean,
        ask: suspend (ReolinkLogin) -> Answer
    ): Found = coroutineScope {
        val looking = Semaphore(64)
        val there = addresses.map { address -> async { address.takeIf { looking.withPermit { listens(it) } } } }.awaitAll().filterNotNull()
        val asking = Semaphore(4) // each is a program of its own
        val answers = there.map { address -> async { asking.withPermit { firstRight(address, user, passwords, ask) } } }.awaitAll()
        val named = answers.mapNotNull { it.first }
        val twice = named.groupBy { it.name }.filterValues { it.size > 1 }.keys
        Found(
            named.map { camera -> if (camera.name in twice) camera.copy(name = "${camera.name} (${camera.reolink?.host?.substringAfterLast('.')})") else camera },
            answers.mapNotNull { it.second }
        )
    }

    /** The camera at [address] with the first password it takes, or its address when it's a Reolink that takes none. */
    private suspend fun firstRight(address: String, user: String, passwords: List<String>, ask: suspend (ReolinkLogin) -> Answer): Pair<Camera?, String?> {
        for (password in passwords) {
            val camera = reolinkFrom("", address, user, password) ?: return null to null
            when (val answer = ask(camera.reolink ?: return null to null)) {
                is Answer.Yes -> return camera.copy(name = answer.name.ifBlank { address }) to null
                Answer.WrongLogin -> Unit
                Answer.None -> return null to null
            }
        }
        return null to address
    }

    private fun listens(address: String): Boolean = runCatching { Socket().use { it.connect(InetSocketAddress(address, PORT), CONNECT_MS) } }.isSuccess

    private suspend fun ask(context: Context, login: ReolinkLogin): Answer {
        val connection = try { ReolinkHelper(context, login, high = false, ask = true) } catch (_: IOException) { return Answer.None }
        val facts = LongArray(7)
        val deadline = SystemClock.elapsedRealtime() + ANSWER_MS
        return try {
            var answer: Answer = Answer.None
            while (currentCoroutineContext().isActive && SystemClock.elapsedRealtime() < deadline) {
                val data = connection.next(facts)
                if (facts[0].toInt() != ReolinkHelper.OVER) continue
                answer = read(data?.decodeToString().orEmpty())
                break
            }
            answer
        } catch (_: IOException) {
            Answer.None
        } finally {
            connection.close()
        }
    }

    internal fun read(said: String): Answer = when {
        said.startsWith("NAME ") -> Answer.Yes(said.removePrefix("NAME ").trim())
        said == "LOGIN" || said == "ACCOUNT" || said.startsWith("LOCKED") -> Answer.WrongLogin
        else -> Answer.None
    }
}

/** What to tell after a search, in lines. */
internal fun ReolinkFinder.Found.words(context: Context): String = listOfNotNull(
    cameras.takeIf { it.isNotEmpty() }?.let { context.getString(R.string.cameras_reolinks_added, it.joinToString { camera -> camera.name }) },
    refused.takeIf { it.isNotEmpty() }?.let { context.getString(R.string.cameras_reolinks_refused, it.joinToString()) }
).joinToString("\n").ifEmpty { context.getString(if (NetworkFolderFinder.vpnCarriesApp(context)) R.string.cameras_vpn else R.string.cameras_reolinks_none) }

/** Finds and adds them; no typed password but the first is needed. */
internal suspend fun addReolinks(context: Context, user: String, first: String, second: String): ReolinkFinder.Found =
    ReolinkFinder.addAll(context, user, listOf(first.trim(), second.trim()).filter { it.isNotEmpty() }.distinct())

/** Why a camera at home can't be reached: often the VPN, which keeps the home network out unless told otherwise. */
internal fun cannotReach(context: Context): Int = if (NetworkFolderFinder.vpnCarriesApp(context)) R.string.cameras_vpn else R.string.camera_cannot_reach
