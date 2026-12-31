package com.nuvio.tv.ui.theme

import android.content.Context
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * What the Monolith theme is painted with: polished steel, and space behind the pages (docs/THEMES.md, "Monolith"). All of
 * it is still: a gradient or a picture that is drawn once, which costs a slow box no more than a flat colour does.
 */
internal object MonolithPaint {
    private val whole = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)

    /** Polished steel, for a highlighted button: laid over its light fill by multiplying, so the dark text on it stays dark. */
    val plate: Brush = Brush.linearGradient(
        0f to Color(0xFFFFFFFF), 0.30f to Color(0xFFB9C6DE), 0.50f to Color(0xFFF8FBFF), 0.78f to Color(0xFF98A9C8), 1f to Color(0xFFE8F0FD), // theme-check: ok: the steel itself
        start = Offset.Zero, end = whole
    )

    /** The slab of the side menu, under its brushed steel picture and until that has loaded. */
    val slab: Brush = Brush.linearGradient(
        0f to Color(0xFF3B465F), 0.3f to Color(0xFF141927), 0.55f to Color(0xFF28314A), 0.75f to Color(0xFF090B13), 1f to Color(0xFF2A3350), // theme-check: ok: the steel itself
        start = Offset.Zero, end = whole
    )

    /** Its narrow side, which catches the light. */
    val side: Brush = Brush.verticalGradient(
        0f to Color(0xFFF4F9FF), 0.18f to Color(0xFF8FA3C4), 0.36f to Color(0xFF2A3350), 0.52f to Color(0xFFD9E6FB), 0.70f to Color(0xFF5E6C8D), 0.92f to Color(0xFF7D5CFF), 1f to Color(0xFF7D5CFF) // theme-check: ok: the steel itself
    )

    /** A page's name in polished steel. */
    val word: Brush = Brush.verticalGradient(
        0.12f to Color(0xFFFFFFFF), 0.50f to Color(0xFFBCC9E0), 0.56f to Color(0xFF8796B5), 0.90f to Color(0xFFF0F6FF) // theme-check: ok: the steel itself
    )

    /** Space, behind every page; null until it has loaded. */
    var space by mutableStateOf<ImageBitmap?>(null)
        private set

    /** Brushed steel, the face of the side menu; null until it has loaded. */
    var steel by mutableStateOf<ImageBitmap?>(null)
        private set

    private val asked = AtomicBoolean(false)

    /** Reads both pictures once, off the main thread. */
    fun load(context: Context) {
        if (!asked.compareAndSet(false, true)) return
        val app = context.applicationContext
        fun read(@DrawableRes id: Int) = runCatching { BitmapFactory.decodeResource(app.resources, id, BitmapFactory.Options().apply { inScaled = false })?.asImageBitmap() }.getOrNull()
        thread(name = "MonolithPaint") {
            read(R.drawable.monolith_space)?.let { space = it }
            read(R.drawable.monolith_steel)?.let { steel = it }
        }
    }
}

/** What a page in space is painted with. Shared parts draw the picture itself (`drawSpace`); as a plain brush it is the picture's own dark blue. */
internal object SpaceBrush : androidx.compose.ui.graphics.ShaderBrush() {
    override fun createShader(size: androidx.compose.ui.geometry.Size): androidx.compose.ui.graphics.Shader =
        androidx.compose.ui.graphics.LinearGradientShader(
            Offset.Zero, Offset(size.width, size.height),
            listOf(Color(0xFF0A1022), Color(0xFF04060D), Color(0xFF0B0A1C)) // theme-check: ok: space itself
        )
}

/** A corner typed into a page, [corner] in the older themes: Monolith cuts everything square, with only the edge taken off. */
fun softCorner(corner: Dp): Dp = if (NuvioRadii.square) minOf(corner, 6.dp) else corner

/** [RoundedCornerShape] with [softCorner]: use it for every corner typed into a page. */
fun softShape(corner: Dp): RoundedCornerShape = RoundedCornerShape(softCorner(corner))

/** A label or button with round ends; Monolith cuts those square too. Dots and pictures of people stay round. */
fun pillShape(): RoundedCornerShape = if (NuvioRadii.square) RoundedCornerShape(4.dp) else RoundedCornerShape(percent = 50)
