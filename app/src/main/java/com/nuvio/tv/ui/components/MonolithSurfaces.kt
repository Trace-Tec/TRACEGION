package com.nuvio.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.tv.mobile.rememberIsPhoneDevice
import com.nuvio.tv.ui.theme.MonolithPaint
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlin.math.roundToInt

/*
 * What only the Monolith theme draws (docs/THEMES.md): the polished plate a highlighted button becomes, the steel slab of
 * the side menu, and space behind the pages. In every other theme each of these changes nothing.
 */

/** The narrow side of the slab, which stands out of the menu's own width. */
internal val SLAB_SIDE = 7.dp

/**
 * A highlighted control as a plate of polished steel: its light fill gets the steel's reflections, a bright edge, and a
 * glow that pulses. The control must keep its size while highlighted (`SkinParts.buttonLift` 1), so the plate fits it.
 */
@Composable
fun Modifier.skinPlate(lit: Boolean, shape: Shape, glow: Boolean = true): Modifier {
    if (!lit || !NuvioTheme.skin.monolith || rememberIsPhoneDevice()) return this
    val edge = NuvioTheme.colors.FocusRing
    val breath = rememberBreath(glow)
    return drawWithContent {
        if (glow) drawFocusGlow(edge, breath.value) { by -> outsideOutline(shape, size, layoutDirection, this, by) }
        drawContent()
        val outline = shape.createOutline(size, layoutDirection, this)
        // Multiplied: the light fill turns to steel, and the dark text on it stays dark.
        drawOutline(outline, MonolithPaint.plate, blendMode = BlendMode.Modulate)
        drawOutline(outline, edge, style = Stroke(PLATE_EDGE.toPx()))
    }
}

/** [skinPlate] for a control that keeps its highlight to itself: goes on the control's own modifier. */
@Composable
fun Modifier.skinPlateOnFocus(shape: Shape): Modifier {
    if (!NuvioTheme.skin.monolith) return this
    var lit by remember { mutableStateOf(false) }
    return onFocusChanged { lit = it.isFocused }.skinPlate(lit, shape)
}

/** The page you are on in the closed side menu: the same plate, standing still. */
internal fun DrawScope.drawPlate(edge: Color) {
    drawRect(PLATE_LIGHT)
    drawRect(MonolithPaint.plate, blendMode = BlendMode.Modulate)
    drawRect(edge, style = Stroke(PLATE_EDGE.toPx() * 2))
}

/** The side menu as a slab of brushed steel standing on the page: its lit edge, and its narrow side to the right. */
@Composable
internal fun Modifier.monolithSlab(shape: Shape, open: Boolean): Modifier {
    val edge = NuvioTheme.colors.FocusRing
    val far = NuvioTheme.palette.secondaryVariant
    val rim = remember(edge, far) { Brush.verticalGradient(listOf(edge, edge.copy(alpha = 0.55f), far)) }
    return drawBehind {
        if (size.width <= 0f) return@drawBehind
        val outline = shape.createOutline(size, layoutDirection, this)
        // Its glow on the page: a few still lines.
        for (i in 1..SLAB_GLOW) {
            val by = 2.dp.toPx() * i
            drawOutline(outsideOutline(shape, size, layoutDirection, this, by), rim, alpha = 0.20f * (1f - i / (SLAB_GLOW + 1f)), style = Stroke(2.dp.toPx()))
        }
        // The narrow side, seen at an angle: a little lower at its far edge.
        val side = SLAB_SIDE.toPx()
        val drop = 3.dp.toPx()
        val ltr = layoutDirection == LayoutDirection.Ltr
        val near = if (ltr) size.width - 1f else 1f
        val out = if (ltr) near + side else near - side
        drawPath(Path().apply { moveTo(near, 1f); lineTo(out, drop); lineTo(out, size.height + drop); lineTo(near, size.height - 1f); close() }, MonolithPaint.side)
        drawOutline(outline, MonolithPaint.slab)
        MonolithPaint.steel?.let { steel ->
            drawImage(steel, dstOffset = IntOffset(1, 1), dstSize = IntSize((size.width - 2).roundToInt().coerceAtLeast(1), (size.height - 2).roundToInt().coerceAtLeast(1)))
        }
        // Darker while its names show, so they read on the bright streaks.
        drawOutline(outline, SLAB_SHADE, alpha = if (open) 0.58f else 0.22f)
        drawOutline(outline, rim, style = Stroke(1.5.dp.toPx()))
    }
}

/** Space across [area], filling it whatever its shape. False while the picture is still being read. */
internal fun DrawScope.drawSpace(area: Size): Boolean {
    val space = MonolithPaint.space ?: return false
    val fit = maxOf(area.width / space.width, area.height / space.height)
    val w = (area.width / fit).roundToInt().coerceIn(1, space.width)
    val h = (area.height / fit).roundToInt().coerceIn(1, space.height)
    drawImage(
        space, srcOffset = IntOffset((space.width - w) / 2, (space.height - h) / 2), srcSize = IntSize(w, h),
        dstSize = IntSize(area.width.roundToInt().coerceAtLeast(1), area.height.roundToInt().coerceAtLeast(1))
    )
    return true
}

/** A page's name, in polished steel where the theme is Monolith. */
@Composable
fun TextStyle.skinWord(): TextStyle = if (NuvioTheme.skin.monolith) copy(brush = MonolithPaint.word) else this

private val PLATE_EDGE = 1.5.dp
private val PLATE_LIGHT = Color(0xFFF2F7FF) // theme-check: ok: the steel itself
private val SLAB_SHADE = Color(0xFF05070E) // theme-check: ok: the steel itself
private const val SLAB_GLOW = 4
