package com.nuvio.tv.cameras

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.TextureView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * The connection to one Reolink camera: native/reolink, a program of its own. Go can't be loaded into this app a second
 * time (the VPN is the first), and a program that fails can't take the launcher with it.
 */
/** With [ask] it doesn't play: it ends with "NAME " and the camera's own name when [login] is right. */
internal class ReolinkHelper private constructor(context: Context, request: JSONObject) : Closeable {
    constructor(context: Context, login: ReolinkLogin, high: Boolean, ask: Boolean = false) : this(context, of(login).put("High", high).put("Ask", ask))

    /** Plays what [login]'s camera recorded ([clip]), or with [alertsOn] (a day, 2027-01-31) only tells what it saw: [ALERTS], as JSON. */
    constructor(context: Context, login: ReolinkLogin, high: Boolean, clip: CameraClip?, alertsOn: String? = null) : this(
        context, of(login).put("High", high).apply {
            if (clip != null) put("From", clip.from).put("To", clip.to)
            if (alertsOn != null) put("Events", alertsOn)
        }
    )

    private val program = ProcessBuilder(File(context.applicationInfo.nativeLibraryDir, "libnuvio_reolink.so").absolutePath).start()
    private val frames = DataInputStream(program.inputStream.buffered(1 shl 16))

    init {
        runCatching { program.outputStream.run { write("$request\n".toByteArray()); flush() } }.onFailure { close() }
    }

    /**
     * Waits a tenth of a second at most. [facts]: kind, microseconds, width, height, codec, frames left out, low
     * resolution. With [OVER] comes why, as text. Throws an IOException when the program is gone.
     */
    fun next(facts: LongArray): ByteArray? {
        for (i in facts.indices) facts[i] = frames.readLong()
        val size = frames.readLong()
        if (size !in 0..MOST_BYTES) throw IOException("not a frame")
        return if (size == 0L) null else ByteArray(size.toInt()).also(frames::readFully)
    }

    /** Turns the camera [way] (up, down, left, right) or stops it ("stop"). */
    fun move(way: String) = tell(way)

    /** Asks the camera for something, one line at a time: a way to move, "alarm", "quiet", or "say" with the sound. */
    fun tell(line: String) { runCatching { program.outputStream.run { write("$line\n".toByteArray()); flush() } } }

    /** Closing its input tells it to stop: it then frees its place on the camera. */
    override fun close() {
        runCatching { program.outputStream.close() }
        runCatching { frames.close() }
        thread(name = "camera-close") {
            val deadline = SystemClock.elapsedRealtime() + 1_500
            while (SystemClock.elapsedRealtime() < deadline && runCatching { program.exitValue() }.isFailure) Thread.sleep(50)
            program.destroy()
        }
    }

    companion object {
        const val KEY_FRAME = 1
        const val FRAME = 2
        const val SOUND = 3
        const val OVER = 5
        /** The camera can't be moved. */
        const val FIXED = 6
        /** Someone or something came into view: which camera is where a frame has its time, what it is comes as text. */
        const val SEEN = 7
        /** A "say", "alarm" or "quiet" is over: its name comes as text, with " no" when the camera refused. */
        const val DONE = 8
        /** A JPEG of one of the cameras: which one is where a frame has its time. Empty: it gives none. */
        const val PICTURE = 9
        /** What the camera has seen and recorded, as JSON. */
        const val ALERTS = 10

        private fun of(login: ReolinkLogin) = JSONObject().put("Host", login.host).put("User", login.user).put("Password", login.password)

        /** Tells what the cameras see, without playing them: [next] waits until there is something. */
        fun watching(context: Context, logins: List<ReolinkLogin>) =
            ReolinkHelper(context, JSONObject().put("Watch", org.json.JSONArray(logins.map(::of))))

        /** A small picture of each camera about once a second, without playing any: [next] waits for the next one. */
        fun picturing(context: Context, logins: List<ReolinkLogin>) =
            ReolinkHelper(context, JSONObject().put("Pictures", org.json.JSONArray(logins.map(::of))))
        private const val MOST_BYTES = 16L shl 20
    }
}

/**
 * Plays a Reolink camera that has no RTSP. Each frame shows as soon as it is decoded: a camera is watched live, so
 * nothing is buffered. The picture moves between the full screen and the window without connecting again.
 * [orHardware]: when the processor's decoder gives no picture, the TV's video chip is tried, and so on in turn.
 */
internal class ReolinkPlayer(private val context: Context, private val software: Boolean, private val orHardware: Boolean = false) {
    /** What decodes at the moment. */
    private var onProcessor = software
    /** Why playing ended. */
    enum class End { STOPPED, WRONG_LOGIN, ACCOUNT_ONLY, LOCKED, FULL, NO_ANSWER, NO_PICTURE, OTHER_DECODER, /** The recording has played to its end. */ FINISHED }

    @Volatile var hears = false

    // One connection at a time: a new one waits until the last has let go of the picture.
    private val turn = Mutex()
    private val lock = Any()
    private var view: TextureView? = null
    private var screen: Surface? = null
    private var decoder: MediaCodec? = null
    private var nowhere: Surface? = null
    @Volatile private var renew = false
    private var lowDelay = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LOW_DELAY, true)
    private var lowOnly = false

    private val _fixed = MutableStateFlow(false)
    /** The camera has said it can't be moved. */
    val fixed: StateFlow<Boolean> = _fixed.asStateFlow()
    private val _told = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** What came of [ask]: its first word, with " no" when the camera refused. */
    val told: SharedFlow<String> = _told.asSharedFlow()
    @Volatile private var helper: ReolinkHelper? = null
    private var turning = false

    /** Turns the camera [way] until it's called with null. */
    fun move(way: String?) {
        if (way == null && !turning) return
        turning = way != null
        val to = helper ?: return
        steering.execute { to.move(way ?: "stop") }
    }

    /** Asks the camera being played for [line] ([ReolinkHelper.tell]); the answer comes in [told]. False when none plays. */
    fun ask(line: String): Boolean {
        val to = helper ?: return false
        steering.execute { to.tell(line) }
        return true
    }

    fun show(view: TextureView) {
        this.view = view
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) = drawOn(Surface(texture)) // theme-check: ok: what the video is drawn on
            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                if (this@ReolinkPlayer.view === view) drawOn(null)
                return true
            }
        }
        view.surfaceTexture?.takeIf { view.isAvailable }?.let { drawOn(Surface(it)) } // theme-check: ok: what the video is drawn on
    }

    fun hide(view: TextureView) {
        if (this.view !== view) return
        this.view = null
        view.surfaceTextureListener = null
        drawOn(null)
    }

    private fun drawOn(surface: Surface?) {
        synchronized(lock) {
            val before = screen
            screen = surface
            decoder?.let { playing ->
                // Some decoders can't change over: they start again at the next key frame.
                runCatching { playing.setOutputSurface(surface ?: checkNotNull(nowhere)) }.onFailure { renew = true }
            }
            before?.release()
        }
    }

    /** Plays [login]'s camera until it stops, or what it recorded ([clip]) to its end. [onShape] gets width over height, [onLive] the first picture. */
    suspend fun play(login: ReolinkLogin, high: Boolean, clip: CameraClip? = null, onShape: (Float) -> Unit, onLive: () -> Unit): End = turn.withLock {
        withContext(Dispatchers.IO) {
            val connection = try { ReolinkHelper(context, login, high && !lowOnly, clip) } catch (_: IOException) { return@withContext End.NO_ANSWER }
            helper = connection
            val picture = Picture(onLive)
            var sound: Sound? = null
            val facts = LongArray(7)
            try {
                while (currentCoroutineContext().isActive) {
                    val data = connection.next(facts)
                    val kind = facts[0].toInt()
                    if (kind == ReolinkHelper.OVER) return@withContext if (clip != null && data?.decodeToString() == "DONE") End.FINISHED else if (picture.shown) End.STOPPED else end(data)
                    if (kind == ReolinkHelper.FIXED) { _fixed.value = true; continue }
                    if (kind == ReolinkHelper.DONE) { data?.let { _told.tryEmit(it.decodeToString()) }; continue }
                    if (data == null) { picture.check(); continue }
                    if (kind == ReolinkHelper.SOUND) {
                        if (!hears) { sound?.release(); sound = null; continue }
                        // A camera without sound we can play is still worth watching.
                        runCatching { (sound ?: Sound(data).also { sound = it }).play(data, facts[1]) }.onFailure { hears = false }
                        continue
                    }
                    if (kind == ReolinkHelper.KEY_FRAME && facts[2] > 0 && facts[3] > 0) onShape(facts[2].toFloat() / facts[3])
                    picture.add(data, facts, key = kind == ReolinkHelper.KEY_FRAME)
                }
                End.STOPPED
            } catch (e: IOException) {
                Log.w("Cameras", "the Reolink helper stopped: $e")
                if (picture.shown) End.STOPPED else End.NO_ANSWER
            } catch (e: RuntimeException) {
                Log.w("Cameras", "a Reolink picture stopped: $e")
                if (picture.worked) return@withContext End.STOPPED
                // The decoder never gave a picture: its usual mode next (kept for next time, so the seconds it takes to
                // find out are lost only once), then the small picture.
                if (lowDelay && !software) {
                    lowDelay = false
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_LOW_DELAY, false).apply()
                } else if (orHardware) onProcessor = !onProcessor
                else lowOnly = true
                End.OTHER_DECODER
            } finally {
                if (helper === connection) helper = null
                connection.close()
                picture.release()
                sound?.release()
            }
        }
    }

    private inner class Picture(private val onLive: () -> Unit) {
        @Volatile var shown = false
        /** The decoder now in use has given a picture. */
        @Volatile var worked = false
        private var kind = Triple(0L, 0L, 0L)
        @Volatile private var done = false
        @Volatile private var lastFrame = 0L
        private var startedAt = 0L
        @Volatile private var problem: RuntimeException? = null
        private var codec: MediaCodec? = null
        private var output: Thread? = null

        fun check() { problem?.let { throw it } }

        fun add(data: ByteArray, facts: LongArray, key: Boolean) {
            check()
            // The small picture comes first, then the camera's best (cam.go): another size needs a decoder of its own.
            val now = Triple(facts[2], facts[3], facts[4])
            if (key && (renew || codec != null && kind != now)) release()
            if (key) kind = now
            val playing = codec ?: if (key) start(data, facts) else return
            val since = SystemClock.elapsedRealtime()
            // It can also take everything in and never give a picture.
            if (!worked && since - startedAt > FIRST_MS) throw IllegalStateException("decoder silent")
            var slot: Int
            do {
                slot = playing.dequeueInputBuffer(20_000)
                check()
                // A slow decoder still gives a frame now and then; a stuck one gives none.
                if (slot < 0 && SystemClock.elapsedRealtime() - maxOf(since, lastFrame) > (if (onProcessor) SLOW_MS else STUCK_MS)) throw IllegalStateException("decoder stuck")
            } while (slot < 0)
            val room = checkNotNull(playing.getInputBuffer(slot))
            room.clear()
            val fits = data.size <= room.capacity()
            if (fits) room.put(data)
            playing.queueInputBuffer(slot, 0, if (fits) data.size else 0, facts[1], 0)
        }

        private fun start(data: ByteArray, facts: LongArray): MediaCodec {
            val hevc = facts[4] == 265L
            val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
            val width = facts[2].toInt().takeIf { it > 0 } ?: 1920
            val height = facts[3].toInt().takeIf { it > 0 } ?: 1080
            val format = MediaFormat.createVideoFormat(mime, width, height).apply {
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(1 shl 20, width * height / 2))
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                if (hevc) setByteBuffer("csd-0", ByteBuffer.wrap(headers(data, true, 32, 33, 34)))
                else {
                    setByteBuffer("csd-0", ByteBuffer.wrap(headers(data, false, 7)))
                    setByteBuffer("csd-1", ByteBuffer.wrap(headers(data, false, 8)))
                }
            }
            val name = decoderFor(mime, width, height)
            val made = if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createDecoderByType(mime)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    made.codecInfo.getCapabilitiesForType(mime).isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
                ) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                synchronized(lock) {
                    val aside = Surface(SurfaceTexture(0)) // theme-check: ok: what the video is drawn on
                    nowhere = aside
                    made.configure(format, screen ?: aside, null, 0)
                    made.start()
                    decoder = made
                    renew = false
                }
            } catch (e: Exception) {
                made.release()
                throw IllegalStateException(e)
            }
            codec = made
            startedAt = SystemClock.elapsedRealtime()
            worked = false
            done = false
            output = thread(name = "camera-picture") { show(made) }
            return made
        }

        /** On its own thread, so a frame never waits for the next one to arrive. */
        private fun show(playing: MediaCodec) {
            val info = MediaCodec.BufferInfo()
            try {
                while (!done) {
                    val slot = playing.dequeueOutputBuffer(info, 20_000)
                    if (slot < 0) continue
                    lastFrame = SystemClock.elapsedRealtime()
                    worked = true
                    val visible = synchronized(lock) { screen != null }
                    playing.releaseOutputBuffer(slot, visible)
                    if (visible && !shown) { shown = true; onLive() }
                }
            } catch (e: RuntimeException) {
                if (!done) problem = e
            }
        }

        fun release() {
            done = true
            output?.join(1_500)
            output = null
            synchronized(lock) {
                decoder = null
                codec?.let { runCatching { it.stop() }; it.release() }
                codec = null
                nowhere?.release()
                nowhere = null
            }
        }
    }

    /** The decoder to ask for by name, or null for Android's own choice. */
    private fun decoderFor(mime: String, width: Int, height: Int): String? {
        if (!onProcessor && (!lowDelay || Build.VERSION.SDK_INT < Build.VERSION_CODES.R)) return null
        return decoders.firstOrNull { codec ->
            if (codec.isEncoder || codec.supportedTypes.none { it.equals(mime, ignoreCase = true) }) return@firstOrNull false
            val can = codec.getCapabilitiesForType(mime)
            if (can.videoCapabilities?.isSizeSupported(width, height) != true) return@firstOrNull false
            if (onProcessor) codec.name.startsWith("c2.android.") || codec.name.startsWith("OMX.google.")
            else Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && codec.isHardwareAccelerated &&
                can.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency) &&
                !can.isFeatureRequired(MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback)
        }?.name
    }

    /** AAC sound. What would put it behind the picture is left out. */
    private class Sound(frame: ByteArray) {
        private val codec: MediaCodec
        private val track: AudioTrack
        private val info = MediaCodec.BufferInfo()

        init {
            val profile = (frame[2].toInt() shr 6 and 3) + 1
            val rateIndex = frame[2].toInt() shr 2 and 15
            val channels = (frame[2].toInt() and 1 shl 2) or (frame[3].toInt() shr 6 and 3)
            val rate = RATES[rateIndex]
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
                setInteger(MediaFormat.KEY_IS_ADTS, 1)
                setByteBuffer("csd-0", ByteBuffer.wrap(byteArrayOf((profile shl 3 or (rateIndex shr 1)).toByte(), (rateIndex and 1 shl 7 or (channels shl 3)).toByte())))
            }
            codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
                val least = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
                track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(maxOf(least, rate * channels / 2))
                    .build()
                track.play()
            } catch (e: RuntimeException) {
                codec.release()
                throw e
            }
        }

        fun play(frame: ByteArray, time: Long) {
            val free = codec.dequeueInputBuffer(0)
            if (free >= 0) {
                codec.getInputBuffer(free)?.put(frame)
                codec.queueInputBuffer(free, 0, frame.size, time, 0)
            }
            while (true) {
                val slot = codec.dequeueOutputBuffer(info, 0)
                if (slot == MediaCodec.INFO_TRY_AGAIN_LATER) return
                if (slot < 0) continue
                codec.getOutputBuffer(slot)?.let { heard ->
                    heard.position(info.offset)
                    heard.limit(info.offset + info.size)
                    track.write(heard, info.size, AudioTrack.WRITE_NON_BLOCKING)
                }
                codec.releaseOutputBuffer(slot, false)
            }
        }

        fun release() {
            runCatching { codec.stop() }
            codec.release()
            track.release()
        }
    }

    companion object {
        private const val STUCK_MS = 2_000L
        /** Six at once on a small box: the processor can take a while over a first picture. */
        private const val SLOW_MS = 8_000L
        /** How long a decoder that takes the camera's pictures may show none. */
        private const val FIRST_MS = 10_000L
        private const val PREFS = "camera_decoder"
        private const val KEY_LOW_DELAY = "low_delay"
        /** Listing them takes a moment, so it is done once. */
        private val decoders by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos }
        /** Moves are sent from here, in their order: writing to the helper must not hold up the screen. */
        private val steering by lazy { Executors.newSingleThreadExecutor() }
        private const val CHECK_MS = 12_000L
        private val RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000)

        /** The number the last camera turned a login away with, when it was neither the password nor its account. */
        @Volatile var refusedWith = ""
            private set

        private fun end(why: ByteArray?) = when (why?.decodeToString()?.also { refusedWith = it.substringAfter("LOCKED ", "") }?.substringBefore(' ')) {
            "LOGIN" -> End.WRONG_LOGIN
            "ACCOUNT" -> End.ACCOUNT_ONLY
            "LOCKED" -> End.LOCKED
            "FULL" -> End.FULL
            "LOST", "REFUSED" -> End.NO_PICTURE
            else -> End.NO_ANSWER
        }

        /** Tries [login] once, with the small picture: null when the camera plays, or why it doesn't. */
        suspend fun check(context: Context, login: ReolinkLogin): End? = withContext(Dispatchers.IO) {
            val connection = try { ReolinkHelper(context, login, high = false) } catch (_: IOException) { return@withContext End.NO_ANSWER }
            val facts = LongArray(7)
            val deadline = SystemClock.elapsedRealtime() + CHECK_MS
            try {
                while (currentCoroutineContext().isActive && SystemClock.elapsedRealtime() < deadline) {
                    val data = connection.next(facts)
                    when (facts[0].toInt()) {
                        ReolinkHelper.KEY_FRAME -> return@withContext null
                        ReolinkHelper.OVER -> return@withContext end(data)
                    }
                }
                End.NO_ANSWER
            } catch (_: IOException) {
                End.NO_ANSWER
            } finally {
                connection.close()
            }
        }

        /** The decoder's setup, from the start of a key frame: the parts of [types], up to where the picture begins. */
        internal fun headers(frame: ByteArray, hevc: Boolean, vararg types: Int): ByteArray {
            val out = ByteArrayOutputStream()
            fun startsAt(i: Int) = i + 2 < frame.size && frame[i].toInt() == 0 && frame[i + 1].toInt() == 0 && frame[i + 2].toInt() == 1
            var i = 0
            while (i + 3 < frame.size) {
                if (!startsAt(i)) { i++; continue }
                val from = i + 3
                val type = if (hevc) frame[from].toInt() shr 1 and 0x3f else frame[from].toInt() and 0x1f
                if (if (hevc) type < 32 else type == 1 || type == 5) break
                var to = from
                while (to < frame.size && !startsAt(to)) to++
                i = to
                if (to < frame.size) while (to > from && frame[to - 1].toInt() == 0) to--
                if (type in types) {
                    out.write(byteArrayOf(0, 0, 0, 1))
                    out.write(frame, from, to - from)
                }
            }
            return out.toByteArray()
        }
    }
}
