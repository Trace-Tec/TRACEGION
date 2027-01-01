package com.nuvio.tv.core.player

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.livetv.ondemand.OnDemandStreams

/**
 * What this TV plays by itself: with [on], only sources that say 1080p or 720p, and say nothing of 4K, HDR or Dolby
 * Vision. Unlike the Quality rules it never gives way: with no such source nothing is picked, and the list shows.
 * Those of the add-on [first] come before all others. Choosing a source by hand is never held back.
 * Kept on the device: another TV may show 4K.
 */
object PlainSources {
    private const val KEY_ON = "on"
    private const val KEY_FIRST = "first"
    const val USUAL_FIRST = "Debridio"

    @Volatile private var prefs: SharedPreferences? = null
    @Volatile var on = false
        private set

    /** Part of the add-on's name, or blank for none. */
    @Volatile var first = ""
        private set

    fun init(context: Context) {
        val kept = context.applicationContext.getSharedPreferences("plain_sources", Context.MODE_PRIVATE)
        prefs = kept
        set(kept.getBoolean(KEY_ON, true), kept.getString(KEY_FIRST, USUAL_FIRST).orEmpty())
    }

    fun change(on: Boolean = this.on, first: String = this.first) {
        set(on, first)
        prefs?.edit()?.putBoolean(KEY_ON, on)?.putString(KEY_FIRST, first)?.apply()
    }

    internal fun set(on: Boolean, first: String) {
        this.on = on
        this.first = first.trim()
    }

    /** Whether it may be picked without being asked for. Your own servers and provider say little about their videos, and fit theirs to the TV. */
    fun plays(stream: Stream): Boolean = !on || stream.serverTarget != null ||
        stream.addonName == OnDemandStreams.GROUP_NAME || isPlain(texts(stream))

    /** A link kept from last time says less: only one known to be too much is left out. */
    fun playsAgain(vararg said: String?): Boolean = !on || !TOO_MUCH.containsMatchIn(said.filterNotNull().joinToString(" "))

    fun isFirst(addonName: String): Boolean = on && first.isNotEmpty() && addonName.contains(first, ignoreCase = true)

    /** The order automatic picks go in: working ones of [first], working ones of the others, then the rest. */
    fun place(stream: Stream): Int = when {
        SourceHealth.isResting(stream) || EarlyAutoPlay.saysNotReady(stream) -> 2
        isFirst(stream.addonName) -> 0
        else -> 1
    }

    internal fun isPlain(text: String): Boolean {
        if (!PLAIN.containsMatchIn(text) || TOO_MUCH.containsMatchIn(text)) return false
        // H.264 in 10 bits (some anime): hardly any stick has a decoder for it.
        if (TEN_BIT.containsMatchIn(text) && AVC.containsMatchIn(text)) return false
        return PlaybackDeviceSupport.hardwareAv1 || !AV1.containsMatchIn(text)
    }

    private fun texts(stream: Stream): String {
        val resolve = stream.clientResolve
        val raw = resolve?.stream?.raw
        return (listOf(
            stream.name, stream.title, stream.description, stream.quality, stream.behaviorHints?.filename,
            resolve?.torrentName, resolve?.filename, raw?.torrentName, raw?.filename,
            raw?.parsed?.resolution, raw?.parsed?.quality, raw?.parsed?.codec
        ) + raw?.parsed?.hdr.orEmpty()).filterNotNull().joinToString(" ")
    }

    private fun words(any: String) = Regex("(?<![a-z0-9])(?:$any)(?![a-z0-9])", RegexOption.IGNORE_CASE)
    private val PLAIN = words("1080[pi]?|720p?|fhd")
    private val TOO_MUCH = words(
        "2160[pi]?|4320p?|1440p?|[248]k|uhd|hdr(?:10)?(?:\\+|plus|p)?|hlg|pq10|dv|dovi|dolby[ ._-]?vision|h?-?sbs|half[ ._-]?sbs|h-?ou"
    )
    private val TEN_BIT = words("10[ ._-]?bits?|hi10p?")
    private val AVC = words("[xh][ ._]?264|avc|hi10p?")
    private val AV1 = words("av1")
}
