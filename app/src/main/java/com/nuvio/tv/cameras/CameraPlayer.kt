package com.nuvio.tv.cameras

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.HandlerThread
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import com.nuvio.tv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One camera playing. A dropped stream is connected again; a Home Assistant camera that has no stream shows its still
 * picture every second instead. How the player is set up is from Glassio (GPL-3.0, github.com/mohammadmrh12/glassio).
 *
 * [light]: a film is playing too. TVs have few hardware video decoders, so on a small or older one the camera's small
 * stream is decoded by the processor instead of taking the film's. [clip]: not live, but what the camera recorded. Everything here runs on the main thread.
 */
@OptIn(UnstableApi::class)
internal class CameraPlayer(private val context: Context, private val camera: Camera, light: Boolean, private val scope: CoroutineScope, small: Boolean = false, private val clip: CameraClip? = null) {
    enum class State { CONNECTING, LIVE, PAUSED, FAILED, /** A recording has played to its end. */ OVER }

    private enum class Stream { WAITING, PLAYING, OVER }

    private val light = light && fewDecoders(context)
    private val smallPicture = light || small
    // Several at once are decoded by the processor: TVs have few hardware decoders, and the small pictures are light work.
    private val reolink = if (camera.reolink != null) ReolinkPlayer(context, software = this.light || small, orHardware = small) else null
    // A Reolink has a player of its own: this one isn't made for it.
    private val thread = if (reolink == null) playbackThread() else null
    val link: String get() = camera.link
    /** Whether it can be asked to move, and whether it has said it can't. */
    val movable: Boolean get() = reolink != null
    val fixed: StateFlow<Boolean> = reolink?.fixed ?: MutableStateFlow(false)
    private val stream = MutableStateFlow(Stream.WAITING)
    private var job: Job? = null

    private val _state = MutableStateFlow(State.CONNECTING)
    val state: StateFlow<State> = _state.asStateFlow()
    /** The picture's width over its height. */
    private val _shape = MutableStateFlow(WIDE)
    val shape: StateFlow<Float> = _shape.asStateFlow()
    /** The still picture of a camera without a stream. */
    private val _picture = MutableStateFlow<Bitmap?>(null)
    val picture: StateFlow<Bitmap?> = _picture.asStateFlow()

    /** It plays what the camera recorded ([clip]). */
    val recording: Boolean get() = clip != null
    /** The words for [State.CONNECTING]. */
    val waitingWords: Int get() = if (clip != null) R.string.camera_alert_opening else R.string.camera_connecting
    /** The words for [State.FAILED]. */
    var failedBecause = R.string.camera_cannot_reach
        private set

    private val player: ExoPlayer? = if (thread == null) null else ExoPlayer.Builder(context)
        .setRenderersFactory(
            DefaultRenderersFactory(context).setEnableDecoderFallback(true).apply {
                if (this@CameraPlayer.light) setMediaCodecSelector { mime, secure, tunneling ->
                    MediaCodecUtil.getDecoderInfos(mime, secure, tunneling).sortedBy { !it.softwareOnly }
                }
            }
        )
        // Live wants little buffer: the usual amounts put the picture seconds behind.
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(3_000, 6_000, 500, 1_000).build())
        .setPlaybackLooper(thread.looper)
        .build()

    init {
        player?.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) stream.value = Stream.PLAYING
                if (playbackState == Player.STATE_ENDED) stream.value = Stream.OVER
            }

            override fun onPlayerError(error: PlaybackException) {
                // The code only: the message can hold the camera's link, and so its password.
                Log.w(TAG, "camera stopped: ${error.errorCodeName}")
                stream.value = Stream.OVER
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) _shape.value = size.width * size.pixelWidthHeightRatio / size.height
            }
        })
        hear(false)
    }

    /** Takes a picture of what is on screen, for whoever shows this camera next. */
    var still: (() -> Bitmap?)? = null

    fun keepStill() {
        if (_state.value == State.LIVE && clip == null) runCatching { still?.invoke() }.getOrNull()?.let { CameraStills[link] = it }
    }

    fun start(after: Long = 0) {
        job?.cancel()
        job = scope.launch {
            delay(after)
            play()
        }
    }

    /** Turns the camera [way] (up, down, left or right) until it's called with null. */
    fun move(way: String?) { reolink?.move(way) }

    /** Whether it can be asked to sound its alarm and to talk. */
    val speaks: Boolean get() = reolink != null

    /** Asks the camera to do [line]; what came of it is in [told]. False while it isn't connected. */
    fun ask(line: String): Boolean = reolink?.ask(line) == true
    val told: Flow<String> get() = reolink?.told ?: emptyFlow()

    fun pause() {
        stopPlaying()
        _state.value = State.PAUSED
    }

    /** Stops the camera; [start] connects again. */
    fun stopPlaying() {
        job?.cancel()
        job = null
        player?.stop()
    }

    fun show(view: TextureView) { if (reolink != null) reolink.show(view) else player?.setVideoTextureView(view) }

    fun hide(view: TextureView) { if (reolink != null) reolink.hide(view) else player?.clearVideoTextureView(view) }

    /** Whether the camera is heard. Unheard, its sound isn't even decoded. */
    fun hear(on: Boolean) {
        reolink?.hears = on
        player?.run { trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !on).build() }
    }

    fun release() {
        job?.cancel()
        player?.release()
        thread?.quitSafely()
    }

    private suspend fun play() {
        _picture.value = null
        val direct = camera.reolink
        if (direct != null && reolink != null) { playReolink(reolink, direct); return }
        val id = camera.homeAssistantId
        val login = if (id != null) Cameras.homeAssistant(context) else null
        if (id != null && login == null) { _state.value = State.FAILED; return }
        var failures = 0
        while (failures < TRIES) {
            _state.value = State.CONNECTING
            val link = if (id != null && login != null) HomeAssistantCameras.stream(login, id) ?: break
                else if (light) lightLink(camera.link) else camera.link
            failures = if (playStream(link)) 0 else failures + 1
            player?.stop()
            delay(RETRY_MS)
        }
        if (id != null && login != null) showPictures(login, id)
        _state.value = State.FAILED
    }

    /**
     * It is tried for as long as it is watched; from the third failure in a row on, why it doesn't play shows meanwhile.
     * A wrong login is tried once: more would lock the camera.
     */
    private suspend fun playReolink(player: ReolinkPlayer, login: ReolinkLogin) {
        var failures = 0
        while (true) {
            if (failures < TRIES) _state.value = State.CONNECTING
            val end = player.play(login, high = !smallPicture, clip, onShape = { _shape.value = it }, onLive = { _state.value = State.LIVE })
            if (end == ReolinkPlayer.End.FINISHED) { _state.value = State.OVER; return }
            // It can say there is none at once, and is asked only twice more when it doesn't answer.
            if (clip != null && (end == ReolinkPlayer.End.NO_PICTURE || end == ReolinkPlayer.End.STOPPED || failures > 1)) {
                failedBecause = if (end == ReolinkPlayer.End.NO_PICTURE) R.string.camera_alert_no_recording else cannotReach(context)
                break
            }
            failedBecause = when (end) {
                ReolinkPlayer.End.WRONG_LOGIN, ReolinkPlayer.End.ACCOUNT_ONLY, ReolinkPlayer.End.LOCKED -> loginRefused(end)
                ReolinkPlayer.End.FULL -> R.string.camera_full
                ReolinkPlayer.End.NO_PICTURE -> R.string.camera_no_picture
                ReolinkPlayer.End.OTHER_DECODER -> R.string.camera_tv_busy
                else -> cannotReach(context)
            }
            if (end == ReolinkPlayer.End.WRONG_LOGIN || end == ReolinkPlayer.End.ACCOUNT_ONLY || end == ReolinkPlayer.End.LOCKED) break
            if (end == ReolinkPlayer.End.STOPPED) failures = 0 else failures++
            if (failures >= TRIES) _state.value = State.FAILED
            // Another way to decode is tried at once: the camera itself is fine.
            delay(if (end == ReolinkPlayer.End.OTHER_DECODER && failures < TRIES) 100 else RETRY_MS * (failures + 1).coerceAtMost(6))
        }
        _state.value = State.FAILED
    }

    /** Plays [link] until it stops; false when it never started. */
    private suspend fun playStream(link: String): Boolean {
        val player = player ?: return false
        val item = MediaItem.fromUri(link)
        stream.value = Stream.WAITING
        if (link.startsWith("rtsp", ignoreCase = true)) {
            player.setMediaSource(RtspMediaSource.Factory().setForceUseRtpTcp(true).setTimeoutMs(8_000).createMediaSource(item))
        } else player.setMediaItem(item)
        player.prepare()
        player.playWhenReady = true
        if (withTimeoutOrNull(START_MS) { stream.first { it != Stream.WAITING } } != Stream.PLAYING) return false
        _state.value = State.LIVE
        stream.first { it == Stream.OVER }
        return true
    }

    /** A still picture every second, until several in a row don't come. */
    private suspend fun showPictures(login: HomeAssistantLogin, id: String) {
        var missed = 0
        while (missed < 5) {
            val now = HomeAssistantCameras.picture(login, id)
            if (now == null) missed++ else {
                missed = 0
                _shape.value = now.width.toFloat() / now.height
                _picture.value = now
                _state.value = State.LIVE
            }
            delay(1_000)
        }
        _picture.value = null
    }

    private companion object {
        const val TAG = "CameraPlayer"
        const val WIDE = 16f / 9f
        const val TRIES = 3
        const val RETRY_MS = 1_500L
        const val START_MS = 15_000L

        fun fewDecoders(context: Context): Boolean {
            val memory = ActivityManager.MemoryInfo()
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
            return memory.totalMem < 3L * 1024 * 1024 * 1024 || Build.VERSION.SDK_INT <= Build.VERSION_CODES.R
        }

        /**
         * The player's thread. It goes on after an exception: Media3's RTSP client throws on a reply it can't read
         * (a camera that leaves out a header), which would close the app. The stream then goes on or times out.
         */
        fun playbackThread(): HandlerThread = HandlerThread("camera-player", Process.THREAD_PRIORITY_AUDIO).apply {
            start()
            Handler(looper).post {
                while (true) {
                    try {
                        Looper.loop()
                        return@post
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "a camera's reply was left out: ${e.javaClass.simpleName}")
                    }
                }
            }
        }
    }
}
