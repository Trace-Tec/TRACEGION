package com.nuvio.tv.ui.components

import android.graphics.PixelFormat
import android.view.SurfaceView
import androidx.annotation.DrawableRes
import androidx.annotation.RawRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val IconSize = 288.dp
private const val OPENING_HOLD_MS = 350L

internal class LaunchAnimationState(
    @param:RawRes val resource: Int,
    @param:DrawableRes val icon: Int,
    /** The app icon colour the animation is drawn in. */
    val option: com.nuvio.tv.domain.model.AppIconOption = com.nuvio.tv.domain.model.AppIconOption.ORIGINAL,
    /** The word LAUNCHER in the icon colours instead of white. */
    val colouredLauncher: Boolean = false,
    /** Back after the TV closed the app for its memory: the finished picture at once, silent, gone as soon as Home is ready. */
    val quick: Boolean = false
) {
    val windowEntered = CompletableDeferred<Unit>()
    var playing by mutableStateOf(true)
}

/**
 * The launch splash. Once its surface shows the first frame, [LaunchAnimationPlayer] draws everything,
 * including the fade-out when [fadingOut] turns true. The Compose icon below is only visible before that, or if the
 * animation fails to load.
 */
@Composable
internal fun LaunchAnimation(state: LaunchAnimationState, fadingOut: Boolean, modifier: Modifier = Modifier) {
    val appContext = LocalContext.current.applicationContext
    val surfaceSupported by produceState<Boolean?>(null) {
        value = withContext(Dispatchers.Default) { LaunchAnimationGpu.surfaceSupported(appContext) }
    }
    when (surfaceSupported) {
        true -> SurfaceLaunchAnimation(state, fadingOut, modifier)
        false -> WindowLaunchAnimation(state, modifier)
        null -> Box(
            modifier = modifier.fillMaxSize().background(colorResource(R.color.splash_background)),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(state.icon),
                contentDescription = stringResource(R.string.cd_nuvio_logo),
                modifier = Modifier.size(IconSize)
            )
        }
    }
}

@Composable
private fun SurfaceLaunchAnimation(state: LaunchAnimationState, fadingOut: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val background = colorResource(R.color.splash_background)
    var surfaceShowing by remember { mutableStateOf(false) }
    var surfaceFailed by remember { mutableStateOf(false) }
    val player = remember(state) {
        LaunchAnimationPlayer(
            context = context,
            background = background.toArgb(),
            startMs = if (state.quick) MonolithScene.INTRO_MS else 0L,
            onFirstFrame = { surfaceShowing = true }
        )
    }
    DisposableEffect(player) {
        LaunchAnimationGpu.markSurfaceStarted(context.applicationContext)
        onDispose {
            player.release()
            LaunchAnimationGpu.markSurfaceFinished(context.applicationContext)
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state, lifecycle) {
        lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        val opening = launch {
            withFrameNanos { }
            if (!state.quick) delay(OPENING_HOLD_MS)
        }
        withTimeoutOrNull(500) { state.windowEntered.await() }
        val duration = player.prepared.await()
        opening.join()
        if (duration != null) {
            val finished = CompletableDeferred<Unit>()
            if (!state.quick) com.nuvio.tv.core.launcher.NavigationSounds.onStart(context)
            player.play(duration) { finished.complete(Unit) }
            finished.await()
        } else {
            surfaceFailed = true
        }
        state.playing = false
    }
    LaunchedEffect(fadingOut) {
        if (fadingOut) player.fadeOut()
    }

    // Compose must stay transparent under a visible surface, or the overlay's own fade would
    // darken Home twice while the surface fades out.
    val composeSplash = !surfaceShowing || surfaceFailed
    Box(
        modifier = modifier
            .fillMaxSize()
            .then(if (composeSplash) Modifier.background(background) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        if (composeSplash) {
            Image(
                painter = painterResource(state.icon),
                contentDescription = stringResource(R.string.cd_nuvio_logo),
                modifier = Modifier.size(IconSize)
            )
        }
        if (!surfaceFailed) {
            AndroidView(
                factory = { viewContext ->
                    SurfaceView(viewContext).apply {
                        setZOrderOnTop(true)
                        holder.setFormat(PixelFormat.TRANSLUCENT)
                        holder.addCallback(player)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
        if (surfaceFailed && !state.playing) LoadingIndicator(modifier = Modifier.offset(y = 176.dp).size(NuvioTheme.spacing.xxxl))
    }
}

/** The same picture drawn in the window, where a surface of its own isn't to be trusted. */
@Composable
private fun WindowLaunchAnimation(state: LaunchAnimationState, modifier: Modifier) {
    val context = LocalContext.current
    val scene by produceState<Result<MonolithScene>?>(null, state) {
        value = withContext(Dispatchers.IO) { runCatching { MonolithScene(context) } }
    }
    val at = remember(state) { androidx.compose.runtime.mutableFloatStateOf(-1f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state, lifecycle) {
        lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        withTimeoutOrNull(500) { state.windowEntered.await() }
        if (!state.quick) delay(OPENING_HOLD_MS)
        if (androidx.compose.runtime.snapshotFlow { scene }.first { it != null }?.isSuccess == true) {
            if (!state.quick) com.nuvio.tv.core.launcher.NavigationSounds.onStart(context)
            val start = withFrameNanos { it } - if (state.quick) MonolithScene.INTRO_MS * 1_000_000L else 0L
            while (true) {
                at.floatValue = withFrameNanos { (it - start) / 1_000_000f }
                if (at.floatValue >= MonolithScene.INTRO_MS) state.playing = false
            }
        }
        state.playing = false
    }
    Box(
        modifier = modifier.fillMaxSize().background(colorResource(R.color.splash_background)).drawBehind {
            val ms = at.floatValue
            if (ms >= 0f) drawIntoCanvas { canvas -> scene?.getOrNull()?.draw(canvas.nativeCanvas, ms, size.width, size.height) }
        },
        contentAlignment = Alignment.Center
    ) {
        if (remember(state) { derivedStateOf { at.floatValue < 0f } }.value) {
            Image(
                painter = painterResource(state.icon),
                contentDescription = stringResource(R.string.cd_nuvio_logo),
                modifier = Modifier.size(IconSize)
            )
        }
    }
}
