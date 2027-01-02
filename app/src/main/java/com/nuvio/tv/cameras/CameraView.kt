package com.nuvio.tv.cameras

import android.view.KeyEvent
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import com.nuvio.tv.mobile.MobileTouchDialog as Dialog
import com.nuvio.tv.mobile.mobileSwipeAcross
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.launcher.tour.Tours
import com.nuvio.tv.launcher.tour.tourSpot
import com.nuvio.tv.livetv.ui.KeepScreenAwake
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay

/**
 * The camera being watched, full screen or in the picture-in-picture window ([com.nuvio.tv.launcher.PipWindowHost]
 * draws both, with one player, so going from one to the other doesn't connect again).
 */
object CameraView {
    var camera by mutableStateOf<Camera?>(null)
        private set
    var fullScreen by mutableStateOf(false)
        private set

    /** All of them at once ([CameraGrid]): what a camera watched full screen from there goes back to. */
    var grid by mutableStateOf(false)
        private set

    /** The link of the camera watched last. */
    var lastWatched: String? = null
        private set

    /** [camera], opened from the grid, plays by itself now: the grid behind it rests. */
    var sharp by mutableStateOf<String?>(null)

    /** The grid's own small pictures ([GridPictures]), while it is there. */
    internal var fromGrid by mutableStateOf<GridPictures?>(null)

    fun open(camera: Camera, fullScreen: Boolean = true) {
        this.camera = camera
        this.fullScreen = fullScreen
        lastWatched = camera.link
        sharp = null
        if (!fullScreen) grid = false
    }

    fun openGrid() { camera = null; grid = true }

    /** The camera button: all of them at once. False with none saved yet. */
    fun openAll(context: android.content.Context): Boolean {
        Cameras.load(context)
        if (Cameras.saved.value.isEmpty()) return false
        openGrid()
        return true
    }

    fun toWindow() { fullScreen = false; grid = false }
    fun toFullScreen() { fullScreen = true }
    /** The camera; back to all of them when it was opened from there. */
    fun close() { camera = null }
    fun closeAll() { camera = null; grid = false }
}

/** The player for [CameraView]'s camera, or null when none is watched. It lets go of the camera while the app isn't on screen. */
@Composable
internal fun rememberCameraPlayer(filmPlaying: Boolean): CameraPlayer? {
    val camera = CameraView.camera ?: return null
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val light = filmPlaying && !CameraView.fullScreen
    val player = remember(camera.link, light) { CameraPlayer(context, camera, light, scope) }
    LifecycleStartEffect(player) {
        player.start()
        onStopOrDispose { player.stopPlaying() }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    return player
}

/**
 * The camera's picture in its own shape, and what's going on while there is none. [inTurns]: it plays now and then, and
 * its last picture stays up in between, without words. [under]: a picture of this second, to show until it plays.
 * [over]: something moving is behind it already, so until it plays it shows nothing of its own but what is wrong.
 */
@Composable
internal fun BoxScope.CameraPicture(player: CameraPlayer, inTurns: Boolean = false, under: android.graphics.Bitmap? = null, over: Boolean = false) {
    val state by player.state.collectAsState()
    var seen by remember(player) { mutableStateOf(false) }
    LaunchedEffect(player, state) { if (state == CameraPlayer.State.LIVE) seen = true }
    val shape by player.shape.collectAsState()
    val still by player.picture.collectAsState()
    KeepScreenAwake(state == CameraPlayer.State.LIVE)
    BoxWithConstraints(if (over) Modifier.matchParentSize() else Modifier.matchParentSize().background(Color.Black), contentAlignment = Alignment.Center) { // theme-check: ok: black around the video
        val picture = Modifier.aspectRatio(shape, matchHeightConstraintsFirst = shape < maxWidth / maxHeight)
        val image = still
        // While it connects, what it showed last: dimmed, under the words.
        val kept = remember(player) { if (player.recording) null else CameraStills[player.link] }
        val before = under ?: kept
        if (!over && image == null && before != null && state != CameraPlayer.State.LIVE) {
            Image(before.asImageBitmap(), contentDescription = null, modifier = picture, alpha = if (under != null) 1f else 0.5f)
        }
        if (image != null) Image(image.asImageBitmap(), contentDescription = null, modifier = picture)
        else key(player) {
            var texture by remember { mutableStateOf<TextureView?>(null) }
            LaunchedEffect(texture, state) {
                val view = texture ?: return@LaunchedEffect
                if (state != CameraPlayer.State.LIVE) return@LaunchedEffect
                delay(STILL_AFTER_MS)
                while (true) {
                    player.keepStill()
                    delay(STILL_EVERY_MS)
                }
            }
            AndroidView(
                // See-through until its first frame, so the last picture shows behind it.
                factory = { TextureView(it).also { view -> view.isOpaque = false; player.show(view); texture = view } },
                modifier = picture,
                onRelease = { player.hide(it) }
            )
            DisposableEffect(texture) {
                val view = texture
                val still = { if (view?.isAvailable == true) view.getBitmap(STILL_WIDTH, STILL_WIDTH * 9 / 16) else null }
                player.still = still
                onDispose { if (player.still === still) player.still = null }
            }
        }
    }
    if (over && state == CameraPlayer.State.CONNECTING) return
    if (inTurns && (seen || under != null) && state == CameraPlayer.State.CONNECTING) return
    val words = when (state) {
        CameraPlayer.State.CONNECTING -> player.waitingWords
        CameraPlayer.State.FAILED -> player.failedBecause
        else -> return
    }
    Text(
        stringResource(words),
        style = MaterialTheme.typography.bodyMedium,
        color = NuvioTheme.colors.TextPrimary,
        textAlign = TextAlign.Center,
        modifier = Modifier.align(Alignment.Center).padding(NuvioTheme.spacing.md)
    )
}

/** When a picture is kept to show next time, and how big. */
private const val STILL_AFTER_MS = 1_500L
private const val STILL_EVERY_MS = 60_000L
private const val STILL_WIDTH = 480

/** How long the name and buttons stay up. */
internal const val CONTROLS_MS = 5_000L

private val MOVES = mapOf(
    KeyEvent.KEYCODE_DPAD_UP to "up", KeyEvent.KEYCODE_DPAD_DOWN to "down",
    KeyEvent.KEYCODE_DPAD_LEFT to "left", KeyEvent.KEYCODE_DPAD_RIGHT to "right"
)

/** The camera full screen, with its sound: Left and Right go to the next camera, OK brings up the buttons, Back closes it. */
@Composable
internal fun CameraFullScreen(player: CameraPlayer) {
    val camera = CameraView.camera ?: return
    val context = LocalContext.current
    val cameras by Cameras.saved.collectAsState()
    var sound by remember { mutableStateOf(true) }
    var controls by remember { mutableStateOf(true) }
    var pressed by remember { mutableIntStateOf(0) }
    // The arrows move the camera itself.
    var moving by remember(player) { mutableStateOf(false) }
    val fixed by player.fixed.collectAsState()
    DisposableEffect(player) { onDispose { player.move(null) } }
    val picture = remember { FocusRequester() }
    val firstButton = remember { FocusRequester() }
    val alarmButton = remember { FocusRequester() }
    val speaker = rememberCameraSpeaker(player)
    val microphone = if (player.speaks) rememberCameraMicrophone(speaker) else null
    var speaking by remember(player) { mutableStateOf(false) }
    var alarming by remember(player) { mutableStateOf(false) }
    // Not heard while the remote listens: it would take what the camera hears for your words.
    val heard = sound && microphone?.listening != true
    LaunchedEffect(player, heard) { player.hear(heard) }
    // The window is silent.
    DisposableEffect(player) { onDispose { player.hear(false) } }
    LaunchedEffect(Unit) { Cameras.load(context) }
    val state by player.state.collectAsState()
    // Its own picture is there: the small one from the grid can go.
    LaunchedEffect(player, state) {
        if (state != CameraPlayer.State.LIVE) return@LaunchedEffect
        delay(SETTLE_MS)
        CameraView.sharp = camera.link
    }
    // Who was here, from the camera's card and from what it told the launcher.
    var moments by remember(camera.link) { mutableStateOf(CameraAlerts.people(context, camera)) }
    var listing by remember(player) { mutableStateOf(false) }
    var watching by remember(player) { mutableStateOf<Int?>(null) }
    var rests by remember(player) { mutableStateOf(false) }
    val playsNow = state == CameraPlayer.State.LIVE && watching == null
    LaunchedEffect(camera.link, playsNow) {
        if (!playsNow || camera.reolink == null) return@LaunchedEffect
        delay(ASK_AFTER_MS) // The picture comes first
        while (true) {
            val card = CameraMoment.ask(context, camera)
            if (!listing) moments = CameraMoment.together(card, CameraAlerts.people(context, camera))
            delay(ASK_AGAIN_MS)
        }
    }
    // One at a time: a TV has few decoders, and the camera few places.
    LaunchedEffect(watching != null) {
        if (watching != null) { player.stopPlaying(); rests = true } else if (rests) { player.start(); rests = false }
    }
    LaunchedEffect(controls, pressed) {
        if (!controls || Tours.running != null) return@LaunchedEffect
        delay(CONTROLS_MS)
        controls = false
    }

    fun step(by: Int) {
        if (cameras.size < 2) return
        val at = cameras.indexOfFirst { it.link == camera.link }.coerceAtLeast(0)
        CameraView.open(cameras[(at + by).mod(cameras.size)])
    }
    com.nuvio.tv.mobile.MobileFullscreenLandscape()
    Dialog(
        onDismissRequest = { if (watching != null) watching = null else if (moving) { player.move(null); moving = false } else if (controls && com.nuvio.tv.mobile.keyHintsShown) controls = false else CameraView.close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
    ) {
        val from = watching
        if (from != null) CameraRecording(camera, moments, from) { watching = null }
        else {
            LaunchedEffect(controls) {
                // While the alarm sounds, stopping it is one press away.
                (if (!controls) picture else if (speaker.alarm) alarmButton else firstButton).requestFocusAfterFrames()
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent { event ->
                        val key = event.nativeKeyEvent
                        val down = key.action == KeyEvent.ACTION_DOWN
                        if (key.keyCode == KeyEvent.KEYCODE_HOME && !down) CameraView.closeAll()
                        if (down) pressed++
                        if (moving) {
                            val way = MOVES[key.keyCode] ?: return@onPreviewKeyEvent false
                            if (!down) player.move(null) else if (key.repeatCount == 0) player.move(way)
                            return@onPreviewKeyEvent true
                        }
                        if (controls) return@onPreviewKeyEvent false
                        val by = when (key.keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> -1
                            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                            // On release: the press itself must not reach a button that has just come up.
                            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                                if (!down) controls = true
                                return@onPreviewKeyEvent true
                            }
                            else -> return@onPreviewKeyEvent false
                        }
                        if (down && key.repeatCount == 0) step(by)
                        true
                    }
            ) {
                Box(Modifier.fillMaxSize().focusRequester(picture).clickable(remember { MutableInteractionSource() }, indication = null) { controls = if (com.nuvio.tv.mobile.keyHintsShown) true else !controls }.mobileSwipeAcross(::step)) { SharpeningPicture(camera, player) }
                CameraClock()
                if (moving) Text(
                    stringResource(if (fixed) R.string.camera_cannot_move else R.string.camera_move_hint),
                    style = MaterialTheme.typography.titleMedium,
                    color = NuvioTheme.colors.TextPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, NuvioTheme.colors.VideoControlsScrim)))
                        .padding(NuvioTheme.spacing.xl)
                )
                speaker.now?.let { now ->
                    Text(
                        if (now == CameraSpeaker.Now.SAYING) stringResource(now.text, speaker.words) else stringResource(now.text),
                        style = MaterialTheme.typography.titleMedium,
                        color = NuvioTheme.colors.TextPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(NuvioTheme.colors.VideoControlsScrim, Color.Transparent)))
                            .padding(NuvioTheme.spacing.xl)
                    )
                }
                if (speaking) SpeakDialog(speaker, microphone) { speaking = false }
                if (alarming) AlarmDialog(speaker) { alarming = false }
                if (listing) AlertsDialog(camera, moments, onPlay = { listing = false; watching = it }) { listing = false }
                AnimatedVisibility(controls, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                    CameraBar(
                        camera.name,
                        dot = if (playsNow) NuvioTheme.colors.Success else null,
                        line = if (cameras.size > 1 && com.nuvio.tv.mobile.keyHintsShown) stringResource(R.string.camera_switch_hint) else null
                    ) {
                        CameraButton(
                            Icons.Default.PictureInPictureAlt, stringResource(R.string.camera_picture_in_picture),
                            onClick = { CameraView.toWindow() }, modifier = Modifier.focusRequester(firstButton)
                        )
                        CameraButton(
                            if (sound) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                            stringResource(if (sound) R.string.camera_mute else R.string.camera_sound_on), onClick = { sound = !sound }
                        )
                        if (player.movable && com.nuvio.tv.mobile.keyHintsShown) CameraButton(
                            Icons.Default.OpenWith, stringResource(R.string.camera_move), onClick = { controls = false; moving = true }
                        )
                        if (player.speaks) {
                            CameraButton(Icons.Default.Mic, stringResource(R.string.camera_speak), onClick = { speaking = true })
                            CameraButton(
                                Icons.Default.Campaign, stringResource(if (speaker.alarm) R.string.camera_alarm_stop else R.string.camera_alarm),
                                onClick = { if (speaker.alarm) speaker.quiet() else alarming = true },
                                modifier = Modifier.focusRequester(alarmButton), urgent = true
                            )
                        }
                        if (moments.isNotEmpty()) CameraButton(
                            Icons.Default.NotificationsActive, stringResource(R.string.camera_alerts), onClick = { listing = true }, modifier = Modifier.tourSpot("camera:alerts")
                        )
                        // A phone has no remote to change camera or leave with.
                        if (com.nuvio.tv.mobile.rememberIsPhoneDevice()) {
                            if (cameras.size > 1) CameraButton(Icons.Default.SkipNext, stringResource(R.string.now_playing_next), onClick = { pressed++; step(1) })
                            CameraButton(Icons.Default.Close, stringResource(R.string.pip_close), onClick = { CameraView.close() })
                        }
                    }
                }
            }
        }
    }
}

/**
 * A camera coming up full screen. What the grid has of it shows at once, moving where the grid had it moving; its own
 * sharp picture takes that one's place as soon as it is there.
 */
@Composable
private fun BoxScope.SharpeningPicture(camera: Camera, player: CameraPlayer) {
    val sharp = CameraView.sharp == camera.link
    val grid = CameraView.fromGrid
    val small = if (sharp) null else grid?.player(camera)
    val kept = remember(camera.link) { CameraStills.fresh(camera.link) }
    val now = if (sharp) null else grid?.still(camera) ?: kept
    val smallState = small?.state?.collectAsState()?.value
    if (now != null) BoxWithConstraints(Modifier.matchParentSize().background(Color.Black), contentAlignment = Alignment.Center) { // theme-check: ok: black around the video
        val shape = (small ?: player).shape.collectAsState().value
        Image(now.asImageBitmap(), contentDescription = null, modifier = Modifier.aspectRatio(shape, matchHeightConstraintsFirst = shape < maxWidth / maxHeight))
    }
    if (small != null && smallState != CameraPlayer.State.FAILED) key(small) { CameraPicture(small, over = now != null) }
    CameraPicture(player, over = now != null || smallState == CameraPlayer.State.LIVE)
}

/** How long the sharp picture is up before the small one under it goes. */
private const val SETTLE_MS = 300L
/** When the camera is asked who was there, and when again. */
private const val ASK_AFTER_MS = 1_500L
private const val ASK_AGAIN_MS = 120_000L
