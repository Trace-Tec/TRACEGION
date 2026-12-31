package com.nuvio.tv.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.ambient.MonolithScenes
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The loading screen: dark, then the monolith with its light and its name; then it pulses until the app is ready. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MonolithSceneTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun at(scene: MonolithScene, ms: Float) = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also {
        it.eraseColor(Color.BLACK)
        scene.draw(Canvas(it), ms)
        System.getenv("LOOK_SHOTS")?.takeIf(String::isNotBlank)?.let { folder ->
            File(folder).mkdirs()
            File(folder, "loading-${ms.toInt()}.png").outputStream().use { out -> it.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }
    }

    private fun Bitmap.light(left: Int, top: Int, right: Int, bottom: Int): Int {
        var sum = 0
        for (y in top until bottom step 6) for (x in left until right step 6) getPixel(x, y).let { sum += Color.red(it) + Color.green(it) + Color.blue(it) }
        return sum
    }

    @Test
    fun `the name appears, the monolith stays where it is and its light pulses`() {
        val scene = MonolithScene(context)
        val early = at(scene, 850f)
        val done = at(scene, 2_300f)
        assertEquals("no name yet", 0, early.light(480, 860, 800, 930) / 40_000)
        assertTrue("MONOLITH", done.light(480, 845, 1440, 936) > early.light(480, 845, 1440, 936) * 3)
        assertTrue("by TraceTec", done.light(800, 975, 1120, 1020) > early.light(800, 975, 1120, 1020) + 10_000)
        val bright = at(scene, 1_500f + 1_300f + 2_600f)
        val low = at(scene, 1_500f + 2_600f * 2)
        assertTrue("the cracks pulse", bright.light(0, 700, 1920, 830) > low.light(0, 700, 1920, 830))
    }

    @Test
    fun `every world of the screensaver is there`() {
        assertEquals(12, MonolithScenes.slides(context).map { it.backdropUrl }.distinct().size)
        MonolithScenes.pictures.forEach { requireNotNull(context.getDrawable(it)) }
        assertTrue(R.drawable.monolith_world_steel in MonolithScenes.pictures)
    }
}
