package com.nuvio.tv.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import androidx.annotation.DrawableRes
import com.nuvio.tv.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The loading screen's picture: a steel monolith standing on a far world. It never moves. Light runs along its outline,
 * the cracks in the ground pulse, and MONOLITH stands under it, by TraceTec. The pictures are laid over each other, so a
 * frame is a few plain images; they are drawn by tools/tracegion/monolith.
 *
 * Everything is placed on a 1920 x 1080 sheet that fills the screen.
 */
internal class MonolithScene(context: Context) {
    private val resources = context.applicationContext.resources
    private fun read(@DrawableRes id: Int): Bitmap =
        requireNotNull(BitmapFactory.decodeResource(resources, id, BitmapFactory.Options().apply { inScaled = false }))

    private val world = read(R.drawable.monolith_scene)
    private val cracks = read(R.drawable.monolith_cracks)
    private val glow = read(R.drawable.monolith_glow)
    private val name = read(R.drawable.monolith_name)
    private val maker = read(R.drawable.monolith_maker)

    private val plain = Paint(Paint.FILTER_BITMAP_FLAG)
    private val light = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    }

    /** Draws the moment [ms] after the start, over a [width] x [height] canvas. */
    fun draw(canvas: Canvas, ms: Float, width: Float = canvas.width.toFloat(), height: Float = canvas.height.toFloat()) {
        val pulse = if (ms < LIT_MS) 0f else 0.5f - 0.5f * cos(2 * PI * (ms - LIT_MS) / PULSE_MS).toFloat()
        val lit = ease(LIT_MS * 0.5f, LIT_MS, ms)
        val fit = max(width / SHEET_W, height / SHEET_H)
        canvas.save()
        canvas.translate((width - SHEET_W * fit) / 2f, (height - SHEET_H * fit) / 2f)
        canvas.scale(fit, fit)
        image(canvas, world, WORLD, plain, ease(0f, 500f, ms))
        image(canvas, cracks, CRACKS, light, lit * (0.30f + 0.70f * pulse))
        image(canvas, glow, GLOW, light, lit * (0.42f + 0.50f * pulse))
        outline(canvas, ms)
        image(canvas, name, NAME, plain, ease(900f, 1_700f, ms))
        image(canvas, maker, MAKER, plain, 0.9f * ease(1_500f, 2_200f, ms))
        canvas.restore()
    }

    private fun image(canvas: Canvas, picture: Bitmap, at: RectF, paint: Paint, alpha: Float) {
        if (alpha <= 0f) return
        paint.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        canvas.drawBitmap(picture, null, at, paint)
    }

    /** First the light draws the edges from the ground up, then a short piece of it keeps running along them. */
    private fun outline(canvas: Canvas, ms: Float) {
        val drawn = ease(300f, LIT_MS, ms)
        if (drawn <= 0f) return
        val head = if (ms < LIT_MS) drawn else ((ms - LIT_MS) / PULSE_MS % 1f) * 1.25f
        for (edge in EDGES) {
            if (ms < LIT_MS) stroke(canvas, edge, 0f, drawn, 0.40f)
            stroke(canvas, edge, max(0f, head - 0.16f), min(1f, head), 1f)
        }
    }

    private fun stroke(canvas: Canvas, edge: FloatArray, from: Float, to: Float, strength: Float) {
        if (to <= from) return
        var all = 0f
        for (i in 0 until edge.size - 2 step 2) all += hypot(edge[i + 2] - edge[i], edge[i + 3] - edge[i + 1])
        var done = 0f
        for (i in 0 until edge.size - 2 step 2) {
            val long = hypot(edge[i + 2] - edge[i], edge[i + 3] - edge[i + 1])
            val a = ((from * all - done) / long).coerceIn(0f, 1f)
            val b = ((to * all - done) / long).coerceIn(0f, 1f)
            done += long
            if (b <= a) continue
            for (k in WIDTHS.indices) {
                line.strokeWidth = WIDTHS[k]
                line.color = Color.argb((ALPHAS[k] * strength).toInt(), 150, 235, 255) // theme-check: ok: the light itself
                canvas.drawLine(
                    edge[i] + (edge[i + 2] - edge[i]) * a, edge[i + 1] + (edge[i + 3] - edge[i + 1]) * a,
                    edge[i] + (edge[i + 2] - edge[i]) * b, edge[i + 1] + (edge[i + 3] - edge[i + 1]) * b, line
                )
            }
        }
    }

    private fun ease(from: Float, to: Float, at: Float): Float = ((at - from) / (to - from)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    companion object {
        /** When everything has appeared: the app may open from here on. Until it does, the light keeps pulsing. */
        const val INTRO_MS = 2_300L

        /** When the outline is closed and starts to pulse. */
        private const val LIT_MS = 1_500f
        private const val PULSE_MS = 2_600f
        private const val SHEET_W = 1920f
        private const val SHEET_H = 1080f

        // Where tools/tracegion/monolith/assets.py cut each picture from.
        private val WORLD = RectF(0f, 0f, 1920f, 1080f)
        private val CRACKS = RectF(0f, 620f, 1920f, 1080f)
        private val GLOW = RectF(720f, 0f, 1200f, 880f)
        private val NAME = RectF(480f, 836f, 1440f, 942f)
        private val MAKER = RectF(780f, 964f, 1140f, 1024f)

        /** The monolith's edges as the camera sees them, from the ground up. */
        private val EDGES = arrayOf(
            floatArrayOf(872.2f, 723f, 894.5f, 107.4f, 939.5f, 75.5f),
            floatArrayOf(932.2f, 752.3f, 939.5f, 75.5f),
            floatArrayOf(1047.7f, 740.4f, 1025.1f, 111f, 939.5f, 75.5f)
        )
        private val WIDTHS = floatArrayOf(26f, 12f, 4f)
        private val ALPHAS = floatArrayOf(34f, 70f, 230f)
    }
}
