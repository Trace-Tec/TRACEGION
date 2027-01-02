package com.nuvio.tv.cameras

import android.content.Context
import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Videocam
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.NuvioMenuRow
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlinx.coroutines.delay

@Composable
private fun CameraMoment.words(): String = stringResource(if (what == CameraAlert.Seen.VISITOR) R.string.camera_alert_rang else R.string.camera_alert_person_seen)

/** "Today, 11:25 PM". */
private fun CameraMoment.time(context: Context): String {
    val at = Date.from(from.atZone(ZoneId.systemDefault()).toInstant())
    val day = when (from.toLocalDate()) {
        LocalDate.now() -> context.getString(R.string.camera_alert_today)
        LocalDate.now().minusDays(1) -> context.getString(R.string.camera_alert_yesterday)
        else -> android.text.format.DateFormat.getMediumDateFormat(context).format(at)
    }
    return context.getString(R.string.camera_alert_when, day, android.text.format.DateFormat.getTimeFormat(context).format(at))
}

/** Who was at the camera, the last first. OK plays what it recorded then. */
@Composable
internal fun AlertsDialog(camera: Camera, moments: List<CameraMoment>, onPlay: (Int) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.camera_alerts),
        subtitle = stringResource(R.string.camera_alerts_list, camera.name),
        contentSpacing = NuvioTheme.spacing.md
    ) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { first.requestFocusAfterFrames() }
        LazyColumn(
            Modifier.heightIn(max = LIST_HEIGHT),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.md, vertical = NuvioTheme.spacing.sm)
        ) {
            itemsIndexed(moments) { index, moment ->
                NuvioMenuRow(
                    moment.words(), onClick = { onPlay(index) }, value = moment.time(context),
                    modifier = if (index == 0) Modifier.focusRequester(first) else Modifier, focusedScale = 1.03f
                )
            }
        }
    }
}

/** Plays what [camera] recorded of [moments]: Left and Right go to the one before and after, OK brings up the buttons, Back goes back to live. */
@Composable
internal fun CameraRecording(camera: Camera, moments: List<CameraMoment>, start: Int, onLive: () -> Unit) {
    val context = LocalContext.current
    var at by remember { mutableIntStateOf(start.coerceIn(moments.indices)) }
    var again by remember { mutableIntStateOf(0) }
    var sound by remember { mutableStateOf(true) }
    var controls by remember { mutableStateOf(true) }
    var pressed by remember { mutableIntStateOf(0) }
    val moment = moments[at]
    val picture = remember { FocusRequester() }
    val firstButton = remember { FocusRequester() }
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val player = remember(moment) { CameraPlayer(app, camera, light = false, scope, clip = moment.clip()) }
    LifecycleStartEffect(player, again) {
        player.start()
        onStopOrDispose { player.stopPlaying() }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player, sound) { player.hear(sound) }
    val state by player.state.collectAsState()
    // At its end the buttons stay, to play it again or go on.
    val ended = state == CameraPlayer.State.OVER || state == CameraPlayer.State.FAILED
    LaunchedEffect(ended) { if (ended) controls = true }
    LaunchedEffect(controls, pressed, ended) {
        if (!controls || ended) return@LaunchedEffect
        delay(CONTROLS_MS)
        controls = false
    }
    LaunchedEffect(controls) { (if (controls) firstButton else picture).requestFocusAfterFrames() }
    // The list has the last one first.
    fun step(by: Int) { at = (at + by).coerceIn(moments.indices) }

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            val key = event.nativeKeyEvent
            val down = key.action == KeyEvent.ACTION_DOWN
            if (key.keyCode == KeyEvent.KEYCODE_HOME && !down) CameraView.closeAll()
            if (down) pressed++
            if (controls) return@onPreviewKeyEvent false
            when (key.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (down && key.repeatCount == 0) step(1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (down && key.repeatCount == 0) step(-1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (!down) controls = true
                else -> return@onPreviewKeyEvent false
            }
            true
        }
    ) {
        Box(Modifier.fillMaxSize().focusRequester(picture).clickable(remember { MutableInteractionSource() }, indication = null) { controls = !controls }) {
            key(player) { CameraPicture(player) }
        }
        AnimatedVisibility(controls, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            CameraBar(stringResource(R.string.camera_alert_title, camera.name, moment.words()), dot = null, line = moment.time(context)) {
                CameraButton(Icons.Default.Replay, stringResource(R.string.camera_alert_again), onClick = { again++ }, modifier = Modifier.focusRequester(firstButton))
                if (at < moments.lastIndex) CameraButton(Icons.Default.SkipPrevious, stringResource(R.string.camera_alert_earlier), onClick = { step(1) })
                if (at > 0) CameraButton(Icons.Default.SkipNext, stringResource(R.string.camera_alert_later), onClick = { step(-1) })
                CameraButton(
                    if (sound) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                    stringResource(if (sound) R.string.camera_mute else R.string.camera_sound_on), onClick = { sound = !sound }
                )
                CameraButton(Icons.Default.Videocam, stringResource(R.string.camera_alert_live), onClick = onLive)
            }
        }
    }
}

private val LIST_HEIGHT = 340.dp
