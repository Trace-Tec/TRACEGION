package com.nuvio.tv.ui.components

import com.nuvio.tv.mobile.pageBackground
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.Outline
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import com.nuvio.tv.mobile.rememberIsPhoneDevice
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.tv.material3.Border
import com.nuvio.tv.core.performance.PerformanceMode
import com.nuvio.tv.ui.theme.NuvioTheme

/*
 * The surfaces a theme (NuvioSkin) draws its own way. Every panel, menu, drawer and control goes through one of
 * these, so a new theme changes them all at once: docs/THEMES.md, and docs/THEME_SURFACES.md for where they are used.
 */

/** Where a panel sits, which decides what a see-through one shows. */
enum class SkinPanelKind {
    /** Opens over a page (a dialog, a drawer): over one blurred copy of it. */
    FLOATING,
    /** Stays over a page that moves under it (the side menu's pill): see-through, nothing blurred. */
    RESTING,
    /** Opens beside a playing picture (the player's side panels): see-through but dark, as there is no copy of a video. */
    OVER_VIDEO,
    /** Part of its page (Settings' frame): the page's own paint shows through. */
    IN_PAGE
}

/**
 * The body of a panel: clipped to [shape], filled and edged as the theme draws panels. Classic: [fill] with a
 * [border] line. Glass: see-through with a light rim, as [kind] says.
 */
@Composable
fun Modifier.skinPanel(
    shape: Shape,
    fill: Color = NuvioTheme.colors.BackgroundElevated,
    border: Color? = NuvioTheme.colors.Border,
    borderWidth: Dp = NuvioTheme.spacing.hairline,
    kind: SkinPanelKind = SkinPanelKind.FLOATING
): Modifier {
    val panel = NuvioTheme.skin.panel
    if (panel == null) {
        val filled = this.clip(shape).background(fill, shape)
        return if (border == null) filled else filled.border(borderWidth, border, shape)
    }
    // Pure Black Surfaces: black stays black, only the rim is the theme's.
    if (NuvioTheme.colors.blackSurfaces) return this.clip(shape).background(fill, shape).border(borderWidth, panel.rim, shape)
    if (kind != SkinPanelKind.FLOATING) {
        val still = when (kind) {
            SkinPanelKind.RESTING -> panel.fillResting
            SkinPanelKind.IN_PAGE -> panel.fillInPage
            else -> panel.fill
        }
        return this.clip(shape).background(still, shape).then(panel.sheen?.let { Modifier.background(it, shape) } ?: Modifier).border(borderWidth, panel.rim, shape)
    }

    val frost by rememberFrost(enabled = panel.frost && !PerformanceMode.active.value)
    val fade = remember { Animatable(0f) }
    LaunchedEffect(frost) { if (frost != null) fade.animateTo(1f, tween(FROST_FADE_MS)) else fade.snapTo(0f) }
    var position by remember { mutableStateOf(Offset.Zero) }
    return this
        .onGloballyPositioned { position = it.positionOnScreen() }
        .clip(shape)
        .drawBehind {
            val behind = frost
            val shown = if (behind == null) 0f else fade.value
            if (shown < 1f) drawRect(panel.fill)
            if (behind != null && shown > 0f) {
                // The part of the copy that is under the panel, so it lines up with the page around it.
                translate(behind.origin.x - position.x, behind.origin.y - position.y) {
                    drawImage(behind.image, dstOffset = IntOffset.Zero, dstSize = behind.size, alpha = shown)
                }
                drawRect(panel.fillOverFrost, alpha = shown)
            }
            panel.sheen?.let { drawRect(it) }
        }
        .border(borderWidth, panel.rim, shape)
}

/**
 * A card or tile in a page: clipped to [shape] and filled with [fill], with the theme's light edge. Use it for every
 * surface filled with a card colour (scripts/gen_theme_surfaces.py --check looks for ones that aren't).
 */
@Composable
fun Modifier.skinCard(shape: Shape, fill: Color): Modifier {
    val rim = NuvioTheme.skin.controlRim
    val filled = this.clip(shape).background(fill, shape)
    return if (rim == null) filled else filled.border(NuvioTheme.spacing.hairline, rim, shape)
}

/** The [skinPanel] of a list in its page (the guide's), drawn [out] around it: the list itself keeps its place and size. */
@Composable
fun Modifier.skinPanelAround(shape: Shape, out: PaddingValues): Modifier {
    val panel = NuvioTheme.skin.panel ?: return this
    if (NuvioTheme.colors.blackSurfaces) return this
    val edge = NuvioTheme.spacing.hairline
    return drawBehind {
        val left = out.calculateLeftPadding(layoutDirection).toPx()
        val top = out.calculateTopPadding().toPx()
        val area = Size(
            (size.width + left + out.calculateRightPadding(layoutDirection).toPx()).coerceAtLeast(0f),
            (size.height + top + out.calculateBottomPadding().toPx()).coerceAtLeast(0f)
        )
        val outline = shape.createOutline(area, layoutDirection, this)
        translate(-left, -top) {
            drawOutline(outline, panel.fillInPage)
            drawOutline(outline, panel.rim, style = Stroke(edge.toPx()))
        }
    }
}

/**
 * The glow round a highlighted card, as rings that fade outwards: nothing is blurred. [outline] draws the card [by] px
 * bigger. [breath], 0 to 1, is how far the glow has breathed in: fainter and closer at 0.
 */
fun DrawScope.drawFocusGlow(color: Color, breath: Float = 1f, outline: (by: Float) -> Outline) {
    // A slow box draws three wide rings in place of nine fine ones.
    val rings = if (PerformanceMode.active.value) 3 else GLOW_RINGS
    val step = GLOW_STEP.toPx() * (0.6f + 0.4f * breath) * GLOW_RINGS / rings
    val strength = GLOW_ALPHA * (0.18f + 0.82f * breath)
    for (i in 1..rings) {
        val fade = 1f - i / (rings + 1f)
        drawOutline(outline(step * i), color, alpha = strength * fade * fade, style = Stroke(step * 1.2f))
    }
}

private val GLOW_STEP = 1.75.dp
private const val GLOW_RINGS = 9
private const val GLOW_ALPHA = 0.62f

/** One breath of the highlight, in or out. */
internal const val BREATH_MS = 1_300

/**
 * How far the highlight has breathed in, 0 to 1. Stands still at 1 while it is not [on], and where Android's animations
 * are off. In Performance Mode only Monolith pulses, a few times a second and once the highlight has come to rest. Read it only while drawing: nothing is composed again as it moves.
 */
@Composable
fun rememberBreath(on: Boolean): State<Float> {
    if (!on) return remember { mutableFloatStateOf(1f) }
    if (PerformanceMode.active.value) return rememberSlowBreath(NuvioTheme.skin.monolith)
    return rememberInfiniteTransition(label = "breath").animateFloat( // theme-check: ok: an animation name, not shown
        initialValue = 1f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(BREATH_MS, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breath" // theme-check: ok: an animation name, not shown
    )
}

/** The pulse of a slow box: it waits until the highlight rests, then takes a small step [SLOW_BREATH_STEP_MS] apart. */
@Composable
private fun rememberSlowBreath(on: Boolean): State<Float> {
    val breath = remember { mutableFloatStateOf(1f) }
    LaunchedEffect(on) {
        if (!on || coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        kotlinx.coroutines.delay(SLOW_BREATH_REST_MS)
        var at = 0L
        while (true) {
            // While the remote is in use it holds still, lit, so nothing is drawn but what the user does.
            if (!com.nuvio.tv.core.performance.RemoteRest.restingNow) {
                at = 0L
                breath.floatValue = 1f
                kotlinx.coroutines.delay(SLOW_BREATH_REST_MS)
                continue
            }
            at += SLOW_BREATH_STEP_MS
            breath.floatValue = 0.5f + 0.5f * kotlin.math.cos(at / BREATH_MS.toFloat() * Math.PI.toFloat())
            kotlinx.coroutines.delay(SLOW_BREATH_STEP_MS)
        }
    }
    return breath
}

private const val SLOW_BREATH_REST_MS = 500L
private const val SLOW_BREATH_STEP_MS = 80L

/** The theme's breathing glow behind a highlighted control that grows by [lift] itself; nothing in a theme without a glow. */
@Composable
fun Modifier.skinBreathe(lit: Boolean, shape: Shape, lift: Float = 1f): Modifier {
    if (!lit || !NuvioTheme.skin.glow || rememberIsPhoneDevice()) return this
    val color = NuvioTheme.colors.FocusRing
    val breath = rememberBreath(true)
    return drawBehind {
        scale(lift) { drawFocusGlow(color, breath.value) { by -> outsideOutline(shape, size, layoutDirection, this, by) } }
    }
}

/** The light falling on a piece of glass, over its fill; nothing in a theme without it. */
@Composable
fun Modifier.skinSheen(shape: Shape = RectangleShape): Modifier =
    NuvioTheme.skin.panel?.sheen?.takeUnless { NuvioTheme.colors.blackSurfaces }?.let { background(it, shape) } ?: this

/** The edge of a small control (tab, tile, top bar button): the theme's light rim, or [classic]. */
@Composable
fun skinControlBorder(shape: Shape, classic: Border = Border.None): Border =
    NuvioTheme.skin.controlRim?.let { Border(BorderStroke(NuvioTheme.spacing.hairline, it), shape = shape) } ?: classic

/** Fill of a resting button or tile drawn in see-through white: the theme's raised surface, or [classic]. */
@Composable
fun skinRestFill(classic: Color): Color = NuvioTheme.skin.pages?.raised ?: classic

/** Fill of a highlighted button, row or tile whose own look only gains a ring: the theme's highlight, or [classic]. */
@Composable
fun skinFocusFill(classic: Color): Color =
    if (NuvioTheme.skin.controlFocusRing != null) NuvioTheme.colors.FocusBackground else classic

/**
 * Edge of a highlighted button, row or tile: the theme's bright ring, or the accent ring. On a control that is [filled]
 * with the accent the theme's ring is white, as an accent ring wouldn't show. Artwork keeps the accent ring.
 */
@Composable
fun skinControlRing(width: Dp, alpha: Float = 1f, filled: Boolean = false): BorderStroke {
    val ring = NuvioTheme.skin.controlFocusRing ?: return NuvioTheme.focusRing.border(width, alpha)
    // Never a hairline: it has to be seen from the sofa.
    return BorderStroke(width.coerceAtLeast(NuvioTheme.spacing.xxs), (if (filled) NuvioTheme.colors.TextPrimary else ring).copy(alpha = alpha))
}

/** The theme's corner [corner] as a shape; round ends where it is `radii.full`. */
internal fun skinShape(corner: Dp): Shape = if (corner >= NuvioTheme.radii.full) CircleShape else RoundedCornerShape(corner)

/** The shape of a button or a tab. */
@Composable
fun skinControlShape(): Shape = skinShape(NuvioTheme.skin.parts.controlCorner)

/** Fill of a side menu entry that is highlighted, or the page you are on: the theme's, or [classic]. */
@Composable
fun skinNavFill(focused: Boolean, classic: Color, selected: Boolean = false): Color =
    skinNavEntry(focused, selected)?.fill ?: classic

/** Text and icon of a side menu entry that is highlighted, or the page you are on: the theme's, or [classic]. */
@Composable
fun skinNavContent(focused: Boolean, classic: Color, selected: Boolean = false): Color =
    skinNavEntry(focused, selected)?.content ?: classic

@Composable
private fun skinNavEntry(focused: Boolean, selected: Boolean) = when {
    focused -> NuvioTheme.skin.navFocus
    selected -> NuvioTheme.skin.navSelected
    else -> null
}

private const val FROST_FADE_MS = 220

/** How far the side menu's pill floats over the start of this page: pages paint under it (docs/THEMES.md). */
val LocalPageUnderMenu = compositionLocalOf { 0.dp }

/** A page's artwork, widened to run under the side menu's floating pill. Changes nothing where the menu has its own bar. */
@Composable
fun Modifier.underSideMenu(): Modifier {
    val under = LocalPageUnderMenu.current
    if (under == 0.dp) return this
    return layout { measurable, constraints ->
        val extra = under.roundToPx()
        val placeable = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
        layout((placeable.width - extra).coerceAtLeast(0), placeable.height) { placeable.placeRelative(-extra, 0) }
    }
}

/** What a whole page is painted with, also under the side menu's floating pill and up behind a phone's status bar. */
@Composable
fun Modifier.pageBackground(brush: Brush = NuvioTheme.colors.Page): Modifier {
    val under = LocalPageUnderMenu.current
    if (under == 0.dp && brush !== com.nuvio.tv.ui.theme.SpaceBrush) return pageBackground(Modifier.background(brush))
    return pageBackground(
        Modifier.drawBehind {
            val extra = under.toPx()
            translate(left = if (layoutDirection == LayoutDirection.Ltr) -extra else 0f) {
                val area = Size(size.width + extra, size.height)
                if (brush !== com.nuvio.tv.ui.theme.SpaceBrush || !drawSpace(area)) drawRect(brush, size = area)
            }
        }
    )
}
