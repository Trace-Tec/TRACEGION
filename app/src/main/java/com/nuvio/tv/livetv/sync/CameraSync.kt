package com.nuvio.tv.livetv.sync

import android.content.Context
import com.nuvio.tv.cameras.Cameras
import org.json.JSONObject

/**
 * The cameras with their logins, in Setup Sync's "Playlists and logins" part: a new TV has them without typing anything.
 * On each TV they stay locked in the app's own storage ([Cameras]); in the saved copy they are kept as the playlists'
 * logins are. One entry for all of them, so taking a camera off one TV takes it off the others.
 */
internal object CameraSync {
    const val KEY = TvSharedSettingsSync.PREFIX + "home_cameras"

    fun exportInto(context: Context, data: JSONObject) {
        // Nothing for a TV that never had any: it must not empty the others.
        Cameras.export(context)?.let { data.put(KEY, JSONObject().put("t", "str").put("v", it)) }
    }

    fun validate(data: JSONObject) {
        val entry = data.optJSONObject(KEY) ?: return
        require(entry.getString("t") == "str" && Cameras.readable(entry.get("v") as? String)) { "Invalid cameras" }
    }

    fun restoreFrom(context: Context, data: JSONObject) {
        val text = data.optJSONObject(KEY)?.optString("v")?.takeIf { it.isNotEmpty() } ?: return
        if (text != Cameras.export(context)) Cameras.restore(context, text)
    }

    fun observeChanges(context: Context, onChange: () -> Unit): AutoCloseable = Cameras.observe(context, onChange)
}
