package com.nuvio.tv.cameras

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioMenuRow
import com.nuvio.tv.youtube.YouTubeVoiceSearch
import com.nuvio.tv.youtube.rememberYouTubeVoiceSearch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What is said through a camera and its alarm: what happens now, in words for the screen. */
@Stable
internal class CameraSpeaker(private val player: CameraPlayer, private val scope: CoroutineScope) {
    /** [words] is what the camera says, for [Now.SAYING]. */
    enum class Now(val text: Int) {
        LISTENING(R.string.camera_speak_listening),
        SAYING(R.string.camera_speak_saying),
        SAID(R.string.camera_speak_said),
        CANNOT_SPEAK(R.string.camera_speak_refused),
        NO_VOICE(R.string.camera_speak_no_voice),
        ALARM(R.string.camera_alarm_on),
        ALARM_OVER(R.string.camera_alarm_over),
        CANNOT_SOUND(R.string.camera_alarm_refused),
        NO_ANSWER(R.string.camera_no_answer)
    }

    var now by mutableStateOf<Now?>(null)
        private set
    var words by mutableStateOf("")
        private set

    /** When the alarm ends by itself, on the clock that runs since the TV was switched on; 0 while it is quiet. */
    private var alarmEnds by mutableLongStateOf(0L)
    val alarm: Boolean get() = alarmEnds != 0L

    fun say(context: android.content.Context, words: String) {
        this.words = words
        now = Now.SAYING
        scope.launch {
            val line = CameraVoice.line(context, words)
            if (line == null) now = Now.NO_VOICE else if (!player.ask(line)) now = Now.NO_ANSWER
        }
    }

    fun sound() {
        now = Now.ALARM
        alarmEnds = SystemClock.elapsedRealtime() + ALARM_MS
        if (!player.ask("alarm")) { alarmEnds = 0L; now = Now.NO_ANSWER }
    }

    fun quiet() {
        alarmEnds = 0L
        now = if (player.ask("quiet")) Now.ALARM_OVER else Now.NO_ANSWER
    }

    fun told(what: String) {
        when (what) {
            "say" -> if (now == Now.SAYING) now = Now.SAID
            "say no" -> if (now == Now.SAYING) now = Now.CANNOT_SPEAK
            "alarm no" -> { alarmEnds = 0L; now = Now.CANNOT_SOUND }
            // Still sounding as far as anyone knows: the button goes back to stopping it.
            "quiet no" -> { alarmEnds = SystemClock.elapsedRealtime() + ALARM_MS; now = Now.NO_ANSWER }
        }
    }

    /** Takes the words off the screen again once they have been up long enough. */
    suspend fun tidy() {
        when (now) {
            null, Now.LISTENING, Now.ALARM -> return
            Now.SAYING -> { delay(SAY_MS); now = Now.NO_ANSWER }
            else -> { delay(WORDS_MS); now = null }
        }
    }

    /** Waits for the alarm to end by itself. */
    suspend fun untilQuiet() {
        if (!alarm) return
        delay((alarmEnds - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        alarmEnds = 0L
        if (now == Now.ALARM) now = Now.ALARM_OVER
    }

    fun listening(on: Boolean) {
        if (on) now = Now.LISTENING else if (now == Now.LISTENING) now = null
    }

    private companion object {
        /** The helper has it sound twice, about five seconds each. */
        const val ALARM_MS = 10_000L
        const val WORDS_MS = 4_000L
        const val SAY_MS = 45_000L
    }
}

@Composable
internal fun rememberCameraSpeaker(player: CameraPlayer): CameraSpeaker {
    val scope = rememberCoroutineScope()
    val speaker = remember(player) { CameraSpeaker(player, scope) }
    LaunchedEffect(speaker) { player.told.collect(speaker::told) }
    LaunchedEffect(speaker, speaker.now) { speaker.tidy() }
    LaunchedEffect(speaker, speaker.alarm) { speaker.untilQuiet() }
    return speaker
}

/** The remote's microphone for [speaker]; null on a TV that understands no speech. */
@Composable
internal fun rememberCameraMicrophone(speaker: CameraSpeaker): YouTubeVoiceSearch? {
    val context = LocalContext.current
    val microphone = rememberYouTubeVoiceSearch { speaker.say(context, it) }
    val listening = microphone?.listening == true
    LaunchedEffect(speaker, listening) { speaker.listening(listening) }
    return microphone
}

/** What to say through the camera: into the remote, or one of a few things people say at a door. */
@Composable
internal fun SpeakDialog(speaker: CameraSpeaker, microphone: YouTubeVoiceSearch?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    FormDialog(R.string.camera_speak, onDismiss, if (microphone != null) R.string.camera_speak_how else R.string.camera_speak_how_no_mic) { first ->
        if (microphone != null) NuvioMenuRow(
            stringResource(R.string.camera_speak_remote),
            onClick = { onDismiss(); microphone.press() },
            modifier = Modifier.focusRequester(first)
        )
        PHRASES.forEachIndexed { index, phrase ->
            val words = stringResource(phrase)
            NuvioMenuRow(
                words, onClick = { onDismiss(); speaker.say(context, words) },
                modifier = if (microphone == null && index == 0) Modifier.focusRequester(first) else Modifier
            )
        }
    }
}

@Composable
internal fun AlarmDialog(speaker: CameraSpeaker, onDismiss: () -> Unit) {
    FormDialog(R.string.camera_alarm_ask, onDismiss, R.string.camera_alarm_ask_sub) { first: FocusRequester ->
        NuvioMenuRow(stringResource(R.string.camera_alarm), onClick = { onDismiss(); speaker.sound() }, modifier = Modifier.focusRequester(first))
        NuvioMenuRow(stringResource(R.string.action_cancel), onClick = onDismiss)
    }
}

private val PHRASES = listOf(
    R.string.camera_phrase_help, R.string.camera_phrase_moment, R.string.camera_phrase_package,
    R.string.camera_phrase_recorded, R.string.camera_phrase_leave
)
