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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import com.nuvio.tv.livetv.ui.KeepScreenAwake
import com.nuvio.tv.ui.components.NuvioMenuRow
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

    fun open(camera: Camera, fullScreen: Boolean = true) {
        this.camera = camera
        this.fullScreen = fullScreen
        lastWatched = camera.link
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
 */
@Composable
internal fun BoxScope.CameraPicture(player: CameraPlayer, inTurns: Boolean = false, under: android.graphics.Bitmap? = null) {
    val state by player.state.collectAsState()
    var seen by remember(player) { mutableStateOf(false) }
    LaunchedEffect(player, state) { if (state == CameraPlayer.State.LIVE) seen = true }
    val shape by player.shape.collectAsState()
    val still by player.picture.collectAsState()
    KeepScreenAwake(state == CameraPlayer.State.LIVE)
    BoxWithConstraints(Modifier.matchParentSize().background(Color.Black), contentAlignment = Alignment.Center) { // theme-check: ok: black around the video
        val picture = Modifier.aspectRatio(shape, matchHeightConstraintsFirst = shape < maxWidth / maxHeight)
        val image = still
        // While it connects, what it showed last: dimmed, under the words.
        val kept = remember(player) { CameraStills[player.link] }
        val before = under ?: kept
        if (image == null && before != null && state != CameraPlayer.State.LIVE) {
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
                    if (view.isAvailable) runCatching { view.getBitmap(STILL_WIDTH, STILL_WIDTH * 9 / 16) }.getOrNull()?.let { CameraStills[player.link] = it }
                    delay(STILL_EVERY_MS)
                }
            }
            AndroidView(
                // See-through until its first frame, so the last picture shows behind it.
                factory = { TextureView(it).also { view -> view.isOpaque = false; player.show(view); texture = view } },
                modifier = picture,
                onRelease = { player.hide(it) }
            )
        }
    }
    if (inTurns && (seen || under != null) && state == CameraPlayer.State.CONNECTING) return
    val words = when (state) {
        CameraPlayer.State.CONNECTING -> R.string.camera_connecting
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
private const val CONTROLS_MS = 5_000L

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
    LaunchedEffect(controls, pressed) {
        if (!controls) return@LaunchedEffect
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
        onDismissRequest = { if (moving) { player.move(null); moving = false } else if (controls && com.nuvio.tv.mobile.keyHintsShown) controls = false else CameraView.close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
    ) {
        LaunchedEffect(controls) { (if (controls) firstButton else picture).requestFocusAfterFrames() }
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
            Box(Modifier.fillMaxSize().focusRequester(picture).clickable(remember { MutableInteractionSource() }, indication = null) { controls = if (com.nuvio.tv.mobile.keyHintsShown) true else !controls }.mobileSwipeAcross(::step)) { CameraPicture(player) }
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
            AnimatedVisibility(controls, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, NuvioTheme.colors.VideoControlsScrim)))
                        .padding(NuvioTheme.spacing.xxl),
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
                ) {
                    Text(camera.name, style = MaterialTheme.typography.headlineSmall, color = NuvioTheme.colors.TextPrimary)
                    if (cameras.size > 1 && com.nuvio.tv.mobile.keyHintsShown) {
                        Text(stringResource(R.string.camera_switch_hint), style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary)
                    }
                    Row(Modifier.fillMaxWidth(if (com.nuvio.tv.mobile.rememberIsPhoneDevice() || player.speaks) 1f else 0.6f), horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
                        NuvioMenuRow(
                            stringResource(R.string.camera_picture_in_picture),
                            onClick = { CameraView.toWindow() },
                            modifier = Modifier.weight(1f).focusRequester(firstButton)
                        )
                        NuvioMenuRow(
                            stringResource(if (sound) R.string.camera_mute else R.string.camera_sound_on),
                            onClick = { sound = !sound },
                            modifier = Modifier.weight(1f)
                        )
                        if (player.movable && com.nuvio.tv.mobile.keyHintsShown) NuvioMenuRow(
                            stringResource(R.string.camera_move),
                            onClick = { controls = false; moving = true },
                            modifier = Modifier.weight(1f)
                        )
                        if (player.speaks) {
                            NuvioMenuRow(stringResource(R.string.camera_speak), onClick = { speaking = true }, modifier = Modifier.weight(1f))
                            NuvioMenuRow(
                                stringResource(if (speaker.alarm) R.string.camera_alarm_stop else R.string.camera_alarm),
                                onClick = { if (speaker.alarm) speaker.quiet() else alarming = true },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        // A phone has no remote to change camera or leave with.
                        if (com.nuvio.tv.mobile.rememberIsPhoneDevice()) {
                            if (cameras.size > 1) NuvioMenuRow(stringResource(R.string.now_playing_next), onClick = { pressed++; step(1) }, modifier = Modifier.weight(1f))
                            NuvioMenuRow(stringResource(R.string.pip_close), onClick = { CameraView.close() }, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
