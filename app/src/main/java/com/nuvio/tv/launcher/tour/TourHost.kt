package com.nuvio.tv.launcher.tour

import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.navigation.NavHostController
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.MenuPageChange
import com.nuvio.tv.R
import com.nuvio.tv.cameras.CameraView
import com.nuvio.tv.cameras.Cameras
import com.nuvio.tv.core.performance.PerformanceMode
import com.nuvio.tv.livetv.startup.AppSettled
import com.nuvio.tv.navigateToDrawerRoute
import com.nuvio.tv.ui.components.NuvioActionButton
import com.nuvio.tv.ui.components.SkinPanelKind
import com.nuvio.tv.ui.components.skinPanel
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.screens.ambient.AmbientDialogEffect
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlin.random.Random
import kotlinx.coroutines.delay

/**
 * Shows the tour that runs ([Tours]), and starts the one that is due once Home is up and nothing else is asking ([free]).
 * [menu] has the pages in the side menu.
 *
 * It is kept light for a slow box: one still layer and a card. A page is built while nothing on screen moves, behind a
 * darker shade, and the card comes when the frames are on time again.
 */
@Composable
internal fun TourHost(navController: NavHostController, route: String?, menu: Set<String>, free: Boolean) {
    val context = LocalContext.current
    val phone = com.nuvio.tv.mobile.rememberIsPhoneDevice()
    val ready = free && !phone && !Tours.held && Tours.running == null && route == Screen.Home.route
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        val due = Tours.due(context) ?: return@LaunchedEffect
        AppSettled.awaitDrawn(HOME_MS)
        delay(START_MS)
        untilSmooth(CALM_MS)
        Tours.start(context, due)
    }
    Tours.running?.let { kind -> key(kind) { Tour(navController, route, kind, menu) } }
}

@Composable
private fun Tour(navController: NavHostController, route: String?, kind: Tours.Kind, menu: Set<String>) {
    val context = LocalContext.current
    val steps = remember {
        Cameras.load(context)
        Tours.steps(kind, menu, Cameras.saved.value.isNotEmpty())
    }
    var at by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf<TourStep?>(null) } // null on the way to the next one
    var window by remember { mutableIntStateOf(0) }
    val now by rememberUpdatedState(route)
    val step = steps[at]

    fun end() {
        CameraView.closeAll()
        if (now != Screen.Home.route) navigateToDrawerRoute(navController, now, Screen.Home.route)
        Tours.end()
    }

    LaunchedEffect(at) {
        if (shown != null) { shown = null; delay(FADE_MS.toLong()) }
        if (step.place == TourPlace.PAGE && (CameraView.grid || CameraView.camera != null)) CameraView.closeAll()
        if (step.route != null && step.route != now) {
            navigateToDrawerRoute(navController, now, step.route)
            delay(PAGE_MS)
        }
        val camera = Cameras.saved.value.firstOrNull()
        if (camera != null && step.place != TourPlace.PAGE) {
            val opens = if (step.place == TourPlace.CAMERAS) !CameraView.grid || CameraView.camera != null else CameraView.camera == null
            if (opens) {
                if (step.place == TourPlace.CAMERAS || !CameraView.grid) CameraView.openGrid()
                if (step.place == TourPlace.CAMERA) CameraView.open(camera)
                repeat(3) { withFrameNanos { } }
                window++ // Cameras have a window of their own: the card's goes over it again
            }
        }
        untilSmooth(CALM_MS)
        // What is pointed at on Home is at its top. Home first goes to where it was, so it is asked once it is there.
        if (step.route == Screen.Home.route && step.spot?.startsWith("home:") == true) {
            navigateToDrawerRoute(navController, Screen.Home.route, Screen.Home.route)
            delay(TOP_MS)
            untilSmooth(CALM_MS)
        }
        shown = step
    }
    // The Home button on the remote: that is the end of it.
    LaunchedEffect(route, shown) {
        if (shown?.route != null && shown?.route != Screen.Home.route && route == Screen.Home.route) Tours.end()
    }
    DisposableEffect(Unit) { onDispose { Tours.end() } }

    key(window) {
        Dialog(
            onDismissRequest = { if (shown != null) { if (at > 0) at-- else end() } },
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
        ) {
            (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
            AmbientDialogEffect(::end)
            TourCards(
                steps, at, shown,
                onBack = { if (at > 0) at-- }, onNext = { if (at < steps.lastIndex) at++ else end() }, onSkip = ::end
            )
        }
    }
}

@Composable
private fun TourCards(steps: List<TourStep>, at: Int, shown: TourStep?, onBack: () -> Unit, onNext: () -> Unit, onSkip: () -> Unit) {
    val slow by PerformanceMode.active.collectAsState()
    val card = remember { Animatable(0f) }
    LaunchedEffect(shown) { card.animateTo(if (shown != null) 1f else 0f, tween(FADE_MS)) }
    // What is fading out keeps its words.
    var last by remember { mutableStateOf(steps[at]) }
    if (shown != null) last = shown
    val spot = shown?.spot?.let { Tours.spots[it] ?: if (it == "camera:alerts") Tours.spots["camera:buttons"] else null }
    val next = remember { FocusRequester() }
    LaunchedEffect(shown) { if (shown != null) next.requestFocusAfterFrames() }
    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            // Nothing to press on the way to the next page.
            shown == null && event.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_BACK
        }
    ) {
        Shade(spot, shown != null, slow)
        if (shown != null && shown === steps.last() && !slow) Confetti()
        Box(
            Modifier
                .align(if (last.high) Alignment.TopCenter else Alignment.BottomCenter)
                .padding(NuvioTheme.spacing.xxxl)
                .graphicsLayer { alpha = card.value; translationY = (1f - card.value) * (if (last.high) -RISE else RISE).toPx() }
        ) { TourCard(last, at, steps.size, next, onBack, onNext, onSkip) }
    }
}

@Composable
private fun TourCard(step: TourStep, at: Int, count: Int, next: FocusRequester, onBack: () -> Unit, onNext: () -> Unit, onSkip: () -> Unit) {
    val end = at == count - 1
    Column(
        Modifier.width(CARD_WIDTH).skinPanel(RoundedCornerShape(NuvioTheme.skin.parts.dialogCorner), kind = SkinPanelKind.OVER_VIDEO).padding(NuvioTheme.spacing.xl),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(BADGE).clip(CircleShape).background(NuvioTheme.colors.FocusRing.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                Icon(step.icon, contentDescription = null, tint = NuvioTheme.colors.FocusRing, modifier = Modifier.size(ICON))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)) {
                Text(stringResource(step.title), style = MaterialTheme.typography.titleLarge, color = NuvioTheme.colors.TextPrimary)
                Text(stringResource(step.text), style = MaterialTheme.typography.bodyLarge, color = NuvioTheme.colors.TextSecondary)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md), verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                repeat(count) { i ->
                    Box(Modifier.size(if (i == at) DOT_NOW else DOT).clip(CircleShape).background(if (i <= at) NuvioTheme.colors.FocusRing else NuvioTheme.colors.TextPrimary.copy(alpha = 0.25f)))
                }
            }
            Spacer(Modifier.weight(1f))
            if (!end) NuvioActionButton(stringResource(R.string.tour_skip), onSkip)
            if (at > 0) NuvioActionButton(stringResource(R.string.tour_back), onBack)
            NuvioActionButton(stringResource(if (end) R.string.tour_finish else R.string.tour_next), onNext, Modifier.focusRequester(next), primary = true)
        }
    }
}

/** The page under a shade, but for [spot], which has a bright line around it. Darker on the way to another page. */
@Composable
private fun Shade(spot: Rect?, settled: Boolean, slow: Boolean) {
    val dark = remember { Animatable(0f) }
    LaunchedEffect(settled) { dark.animateTo(if (settled) 0.5f else 0.85f, tween(FADE_MS)) }
    // The line closes in on what it is about.
    val closing = remember { Animatable(1f) }
    LaunchedEffect(spot) {
        if (spot == null || slow) { closing.snapTo(1f); return@LaunchedEffect }
        closing.snapTo(0f)
        closing.animateTo(1f, tween(CLOSING_MS))
    }
    val shade = NuvioTheme.colors.Background
    val line = NuvioTheme.colors.FocusRing
    val path = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        path.reset()
        path.fillType = PathFillType.EvenOdd
        path.addRect(Rect(Offset.Zero, size))
        if (spot != null) {
            val room = ROOM.toPx() + (1f - closing.value) * FAR.toPx()
            val hole = RoundRect(
                (spot.left - room).coerceAtLeast(0f), (spot.top - room).coerceAtLeast(0f),
                (spot.right + room).coerceAtMost(size.width), (spot.bottom + room).coerceAtMost(size.height), CornerRadius(CORNER.toPx())
            )
            path.addRoundRect(hole)
            drawPath(path, shade, alpha = dark.value)
            drawRoundRect(line, Offset(hole.left, hole.top), Size(hole.width, hole.height), CornerRadius(CORNER.toPx()), Stroke(LINE.toPx()), alpha = closing.value)
        } else drawPath(path, shade, alpha = dark.value)
    }
}

/** A moment of it, at the end. */
@Composable
private fun Confetti() {
    val time = remember { Animatable(0f) }
    LaunchedEffect(Unit) { time.animateTo(1f, tween(CONFETTI_MS, easing = LinearEasing)) }
    if (time.value >= 1f) return
    val colors = listOf(NuvioTheme.colors.FocusRing, NuvioTheme.palette.secondaryVariant, NuvioTheme.colors.Success, NuvioTheme.colors.TextPrimary)
    val pieces = remember { List(CONFETTI) { floatArrayOf(Random.nextFloat(), Random.nextFloat(), Random.nextFloat()) } }
    Canvas(Modifier.fillMaxSize()) {
        pieces.forEachIndexed { i, (x, speed, turn) ->
            val t = time.value
            val center = Offset(size.width * (x + 0.06f * (turn - 0.5f) * t), size.height * (-0.1f + t * (0.7f + 0.6f * speed)))
            rotate(360f * turn * t * 3, center) {
                drawRect(colors[i % colors.size], center, Size(PIECE.toPx(), PIECE.toPx() * 0.6f), alpha = (1f - t).coerceIn(0f, 1f))
            }
        }
    }
}

/** Until a few frames in a row kept time, at most [longest] ms. */
private suspend fun untilSmooth(longest: Long) {
    var last = withFrameNanos { it }
    val end = last + longest * 1_000_000L
    var calm = 0
    while (calm < CALM_FRAMES && last < end) {
        val frame = withFrameNanos { it }
        calm = if (MenuPageChange.isCalm(frame - last)) calm + 1 else 0
        last = frame
    }
}

private const val HOME_MS = 30_000L
private const val START_MS = 2_500L
private const val FADE_MS = 160
private const val PAGE_MS = 120L
private const val TOP_MS = 250L
private const val CALM_MS = 1_200L
private const val CALM_FRAMES = 6
private const val CLOSING_MS = 320
private const val CONFETTI = 40
private const val CONFETTI_MS = 2_600
private val CARD_WIDTH = 620.dp
private val BADGE = 56.dp
private val ICON = 30.dp
private val DOT = 6.dp
private val DOT_NOW = 9.dp
private val RISE = 24.dp
private val ROOM = 6.dp
private val FAR = 60.dp
private val CORNER = 16.dp
private val LINE = 2.5.dp
private val PIECE = 10.dp
