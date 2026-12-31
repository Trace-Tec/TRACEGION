package com.nuvio.tv.cameras

import android.content.Context
import android.net.Uri
import android.util.Log
import com.nuvio.tv.livetv.sync.AndroidDeviceSecret
import com.nuvio.tv.livetv.sync.DeviceSecret
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A camera on the home network. [link] is its live stream (rtsp://, or an http link), `ha://camera.x` for one of Home Assistant's, or `reolink://user:password@address` for a Reolink without RTSP. */
@Serializable
data class Camera(val name: String, val link: String) {
    /** The camera's name in Home Assistant (`camera.front_door`), or null for a camera of its own. */
    val homeAssistantId: String? get() = link.takeIf { it.startsWith(HOME_ASSISTANT) }?.removePrefix(HOME_ASSISTANT)

    /** How to log in to a Reolink that is reached with Reolink's own protocol, or null for any other camera. */
    val reolink: ReolinkLogin? get() {
        if (!link.startsWith(REOLINK)) return null
        val address = Uri.parse(link)
        val login = address.encodedUserInfo.orEmpty()
        return ReolinkLogin(address.host ?: return null, Uri.decode(login.substringBefore(':')), Uri.decode(login.substringAfter(':', "")))
    }

    companion object {
        const val HOME_ASSISTANT = "ha://"
        const val REOLINK = "reolink://"
    }
}

/** Not a data class: its text must not hold the password. */
class ReolinkLogin(val host: String, val user: String, val password: String)

/** Where Home Assistant is, and the long-lived access token made there. */
data class HomeAssistantLogin(val address: String, val token: String)

/**
 * The TV's saved cameras (quick settings → Cameras), for every profile. The links can hold a camera's password and
 * the login a Home Assistant token, so they stay in the app's own storage on this TV, locked with a key only this
 * device has. Setup Sync carries them to the person's other TVs (CameraSync).
 */
object Cameras {
    private const val PREFS = "launcher_cameras"
    private const val KEY_CAMERAS = "cameras_locked"
    private const val KEY_ADDRESS = "ha_address"
    private const val KEY_TOKEN = "ha_token_locked"
    /** Where versions before the lock kept the same two, as plain text. */
    private val OPEN_KEYS = mapOf("cameras" to KEY_CAMERAS, "ha_token" to KEY_TOKEN)
    internal var secret: DeviceSecret = AndroidDeviceSecret
    private val json = Json { ignoreUnknownKeys = true }

    private val _saved = MutableStateFlow<List<Camera>>(emptyList())
    val saved: StateFlow<List<Camera>> = _saved.asStateFlow()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun read(context: Context, key: String): String? {
        val saved = prefs(context)
        OPEN_KEYS.forEach { (open, locked) ->
            val text = saved.getString(open, null) ?: return@forEach
            if (write(context, locked, text)) saved.edit().remove(open).apply()
        }
        val locked = saved.getString(key, null)?.let { runCatching { secret.unlock(it) }.getOrNull() }
        // Still there only when this device couldn't lock it.
        return locked ?: OPEN_KEYS.entries.firstOrNull { it.value == key }?.let { saved.getString(it.key, null) }
    }

    /** False when this device can't lock it: it is then not saved, rather than saved for anyone to read. */
    private fun write(context: Context, key: String, text: String): Boolean {
        val locked = runCatching { secret.lock(text) }.getOrNull()
        if (locked == null) Log.w("Cameras", "couldn't lock the cameras' logins: not saved")
        else prefs(context).edit().putString(key, locked).apply()
        return locked != null
    }

    fun load(context: Context) {
        val text = read(context, KEY_CAMERAS)
        _saved.value = text?.let { runCatching { json.decodeFromString<List<Camera>>(it) }.getOrNull() }.orEmpty()
    }

    /** Adds [cameras]; one whose link is already saved keeps the name it has. A Reolink added again gets its new login. */
    @Synchronized
    fun add(context: Context, cameras: List<Camera>) {
        val again = cameras.mapNotNull { it.reolink?.host }
        save(context, (_saved.value.filterNot { it.reolink?.host in again } + cameras).distinctBy { it.link })
    }

    @Synchronized
    fun remove(context: Context, camera: Camera) = save(context, _saved.value.filterNot { it.link == camera.link })

    @Synchronized
    fun rename(context: Context, camera: Camera, name: String) =
        save(context, _saved.value.map { if (it.link == camera.link) it.copy(name = name) else it })

    private fun save(context: Context, cameras: List<Camera>) {
        write(context, KEY_CAMERAS, json.encodeToString(cameras))
        _saved.value = cameras
    }

    @Serializable
    private class Copy(val cameras: List<Camera>, val address: String? = null, val token: String? = null)

    /** Everything saved here, for the person's other TVs; null on a TV that never had a camera. */
    fun export(context: Context): String? {
        val text = read(context, KEY_CAMERAS)
        val home = homeAssistant(context)
        if (text == null && home == null) return null
        val cameras = text?.let { runCatching { json.decodeFromString<List<Camera>>(it) }.getOrNull() }.orEmpty()
        return json.encodeToString(Copy(cameras, home?.address, home?.token))
    }

    fun readable(text: String?): Boolean = text != null && runCatching { json.decodeFromString<Copy>(text) }.isSuccess

    @Synchronized
    fun restore(context: Context, text: String) {
        val copy = runCatching { json.decodeFromString<Copy>(text) }.getOrNull() ?: return
        save(context, copy.cameras)
        if (copy.address != null && copy.token != null) saveHomeAssistant(context, HomeAssistantLogin(copy.address, copy.token))
    }

    /** Tells [onChange] when a camera or login changes here. */
    fun observe(context: Context, onChange: () -> Unit): AutoCloseable {
        val prefs = prefs(context)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> onChange() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun homeAssistant(context: Context): HomeAssistantLogin? {
        val saved = prefs(context)
        return HomeAssistantLogin(
            saved.getString(KEY_ADDRESS, null) ?: return null,
            read(context, KEY_TOKEN) ?: return null
        )
    }

    fun saveHomeAssistant(context: Context, login: HomeAssistantLogin) {
        prefs(context).edit().putString(KEY_ADDRESS, login.address).apply()
        write(context, KEY_TOKEN, login.token)
    }
}

/** A camera from what was typed, or null when [link] is no stream's address. Without a name it takes the address's. */
internal fun cameraFrom(name: String, link: String): Camera? {
    val address = link.trim()
    if (PLAYABLE.none { address.startsWith(it, ignoreCase = true) }) return null
    val host = Uri.parse(address).host?.takeIf { it.isNotBlank() } ?: return null
    return Camera(name.trim().ifEmpty { host }, address)
}

/** A Reolink from its address and login, or null when [address] isn't one on a home network: the login goes nowhere else. */
internal fun reolinkFrom(name: String, address: String, user: String, password: String): Camera? {
    val host = address.trim()
    val parts = host.split('.').map { part -> part.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == part } ?: return null }
    if (parts.size != 4) return null
    val home = parts[0] == 10 || parts[0] == 192 && parts[1] == 168 || parts[0] == 172 && parts[1] in 16..31
    if (!home) return null
    return Camera(name.trim().ifEmpty { host }, OnvifCameras.withLogin(Camera.REOLINK + host, user.trim().let { if (it.isEmpty() || it.equals("admin", ignoreCase = true)) "admin" else it }, password))
}

private val PLAYABLE = listOf("rtsp://", "http://", "https://")

/**
 * The camera's small second stream, where its link shows which one it is (Dahua and Amcrest `subtype=0`, Hikvision
 * channel 101): light enough to play beside a film. Other links stay as they are.
 */
internal fun lightLink(link: String): String = link
    .replace(Regex("subtype=0\\b", RegexOption.IGNORE_CASE), "subtype=1")
    .replace(Regex("(/Streaming/Channels/\\d+)01\\b", RegexOption.IGNORE_CASE)) { it.groupValues[1] + "02" }
