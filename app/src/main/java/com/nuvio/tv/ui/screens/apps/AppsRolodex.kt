package com.nuvio.tv.ui.screens.apps

import android.graphics.Bitmap
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.apps.AppTileImages
import com.nuvio.tv.core.apps.AppTileShape
import com.nuvio.tv.core.apps.InstalledApp
import com.nuvio.tv.ui.components.AppMoveState
import com.nuvio.tv.ui.components.drawFocusGlow
import com.nuvio.tv.ui.components.knownToMenu
import com.nuvio.tv.ui.components.outsideOutline
import com.nuvio.tv.ui.components.rememberBreath
import com.nuvio.tv.ui.components.skinCard
import com.nuvio.tv.ui.components.skinWord
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The Apps page as a Rolodex: one full-size card in front, the ones before and after it leaning away on a wheel. Up and
 * Down turn it (held: it spins), OK opens the app in front, holding OK opens its menu, and Left still reaches the side
 * menu. The wheel itself holds the highlight, so turning it moves no focus: only a few cards are drawn in new places.
 */
@Composable
internal fun AppsRolodex(
    apps: List<InstalledApp>,
    loadImage: suspend (InstalledApp, AppTileShape) -> Bitmap?,
    move: AppMoveState,
    focus: FocusRequester,
    onOpen: (InstalledApp) -> Unit,
    onMenu: (InstalledApp) -> Unit,
    modifier: Modifier = Modifier
) {
    // The app in front by name, so one that is moved, hidden or installed doesn't change what you were on.
    var inFront by rememberSaveable { mutableStateOf(apps.first().packageName) }
    var lastPlace by rememberSaveable { mutableStateOf(0) }
    val at = apps.indexOfFirst { it.packageName == inFront }.let { if (it >= 0) it else lastPlace.coerceIn(0, apps.lastIndex) }
    LaunchedEffect(at, apps) { lastPlace = at; inFront = apps[at].packageName }
    val app = apps[at]
    val turn = remember { Animatable(at.toFloat()) }
    LaunchedEffect(at) { turn.animateTo(at.toFloat(), spring(dampingRatio = 0.92f, stiffness = 620f)) }
    val middle by remember { derivedStateOf { turn.value.roundToInt() } }

    val list by rememberUpdatedState(apps)
    val place by rememberUpdatedState(at)
    val open by rememberUpdatedState(onOpen)
    val menu by rememberUpdatedState(onMenu)
    var lit by remember { mutableStateOf(false) }
    val press = remember { Press() }

    fun step(by: Int): Boolean {
        list.getOrNull(place + by)?.let { inFront = it.packageName }
        return true // At either end the wheel stops: the highlight has nowhere else to go up or down
    }

    Box(
        modifier
            .fillMaxSize()
            .knownToMenu()
            .focusRequester(focus)
            .onFocusChanged { lit = it.isFocused; if (!it.isFocused) press.down = false }
            .onKeyEvent { event ->
                val key = event.nativeKeyEvent
                val down = key.action == AndroidKeyEvent.ACTION_DOWN
                when (key.keyCode) {
                    AndroidKeyEvent.KEYCODE_DPAD_UP -> if (down) step(-1) else true
                    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> if (down) step(1) else true
                    AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER,
                    AndroidKeyEvent.KEYCODE_NUMPAD_ENTER, AndroidKeyEvent.KEYCODE_BUTTON_A -> {
                        val held = key.eventTime - key.downTime >= HOLD_MS
                        when {
                            down && key.repeatCount == 0 -> { press.down = true }
                            // Repeats while it is held; a remote that sends none is judged when it is let go.
                            press.down && (if (down) key.isLongPress || held else held) -> { press.down = false; menu(list[place]) }
                            press.down && !down -> { press.down = false; open(list[place]) }
                        }
                        true
                    }
                    else -> false
                }
            }
            .focusable()
            .semantics {
                role = Role.Button
                onClick { open(list[place]); true }
                onLongClick { menu(list[place]); true }
            }
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(NAME_WIDTH), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                Text(
                    app.label, style = MaterialTheme.typography.displaySmall.skinWord(), color = NuvioTheme.colors.TextPrimary,
                    maxLines = 3, overflow = TextOverflow.Ellipsis
                )
                Text(
                    stringResource(R.string.apps_place, at + 1, apps.size), style = MaterialTheme.typography.titleMedium,
                    color = NuvioTheme.colors.Secondary
                )
                Text(
                    stringResource(if (move.carrying != null) R.string.apps_rolodex_moving else R.string.apps_rolodex_hint),
                    style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary, maxLines = 3
                )
            }
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                for (index in (middle - REACH).coerceAtLeast(0)..(middle + REACH).coerceAtMost(apps.lastIndex)) {
                    val shown = apps[index]
                    key(shown.packageName) {
                        RolodexCard(
                            app = shown, loadImage = loadImage, front = index == at && lit, carried = move.carrying == shown.packageName,
                            shade = { (1f - cos((abs(index - turn.value) * LEAN).coerceAtMost(90f) * PI.toFloat() / 180f)).coerceIn(0f, 1f) },
                            modifier = Modifier.zIndex(-abs(index - middle).toFloat()).graphicsLayer {
                                val away = index - turn.value
                                val angle = away * LEAN
                                val towards = cos(angle * PI.toFloat() / 180f).coerceAtLeast(0f)
                                translationY = WHEEL.toPx() * sin(angle.coerceIn(-90f, 90f) * PI.toFloat() / 180f)
                                val size = 0.62f + 0.38f * towards
                                scaleX = size
                                scaleY = size
                                rotationX = -angle * 0.9f
                                cameraDistance = 14f
                                alpha = if (abs(angle) >= 88f) 0f else 1f
                            }
                        )
                    }
                }
            }
        }
    }
}

private class Press { var down = false }

@Composable
private fun RolodexCard(
    app: InstalledApp,
    loadImage: suspend (InstalledApp, AppTileShape) -> Bitmap?,
    front: Boolean,
    carried: Boolean,
    /** How far it has turned out of the light: 0 in front. Asked only while drawing. */
    shade: () -> Float,
    modifier: Modifier
) {
    val image by produceState(AppTileImages.peek(app, AppTileShape.BANNER), app.packageName, app.iconKey) { value = loadImage(app, AppTileShape.BANNER) }
    val shape: Shape = NuvioTheme.shapes.posterCard
    val ring = if (carried) NuvioTheme.colors.Secondary else NuvioTheme.colors.FocusRing
    val ground = NuvioTheme.colors.Background
    val glows = front && NuvioTheme.skin.glow
    val breath = rememberBreath(glows)
    Box(
        modifier.size(CARD_WIDTH, CARD_HEIGHT)
            .drawBehind { if (glows) drawFocusGlow(ring, breath.value) { by -> outsideOutline(shape, size, layoutDirection, this, by) } }
            // Solid: the cards behind it must not show through.
            .skinCard(shape, NuvioTheme.colors.BackgroundElevated.compositeOver(NuvioTheme.colors.Background))
            .drawWithContent { drawContent(); drawRect(ground, alpha = (shade() * 1.5f).coerceAtMost(SHADE)) }
            .then(if (front) Modifier.border(NuvioTheme.skin.parts.tileRing, ring, shape) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        val picture = image
        if (app.isTvApp && picture != null) {
            // A TV app's banner fills the card and carries its own name.
            Image(picture.asImageBitmap(), app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = if (app.hidden) HIDDEN_ALPHA else 1f)
        } else Row(
            Modifier.fillMaxSize().padding(NuvioTheme.spacing.xl).graphicsLayer { alpha = if (app.hidden) HIDDEN_ALPHA else 1f },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
        ) {
            if (picture != null) Image(picture.asImageBitmap(), null, Modifier.size(ICON_SIZE), contentScale = ContentScale.Fit)
            Text(
                app.label, style = MaterialTheme.typography.headlineSmall, color = NuvioTheme.colors.TextPrimary,
                maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
        }
    }
}

/** Cards drawn on each side of the one in front. */
private const val REACH = 3

/** How far each card leans further than the one before it, in degrees. */
private const val LEAN = 29f
/** The darkest a card gets on its way round. */
private const val SHADE = 0.82f
private const val HOLD_MS = 500L
private const val HIDDEN_ALPHA = 0.45f
private val WHEEL = 232.dp
private val CARD_WIDTH = 400.dp
private val CARD_HEIGHT = 225.dp
private val ICON_SIZE = 96.dp
private val NAME_WIDTH = 300.dp
