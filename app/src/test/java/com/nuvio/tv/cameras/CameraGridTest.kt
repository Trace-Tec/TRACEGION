package com.nuvio.tv.cameras

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraGridTest {
    @Test
    fun standsSixCamerasInTwoRowsOfThree() {
        assertEquals(listOf(1, 2, 2, 2, 3, 3), (1..6).map(::gridColumns))
    }

    @Test
    fun fitsEveryPictureOnTheScreen() {
        val gap = 16.dp
        for (count in 1..GRID_CAMERAS) {
            val wide = gridTileWidth(896.dp, 420.dp, gap, count)
            val columns = gridColumns(count)
            val rows = (count + columns - 1) / columns
            assertTrue("$count across", wide * columns + gap * (columns - 1) <= 896.5.dp)
            assertTrue("$count down", wide * (9f / 16f) * rows + gap * (rows - 1) <= 420.5.dp)
        }
    }

    @Test
    fun goesBackToTheGridOnlyFromACameraOpenedThere() {
        val camera = Camera("Porch", "reolink://admin:x@10.0.0.2")
        CameraView.openGrid()
        CameraView.open(camera)
        CameraView.close()
        assertTrue(CameraView.grid && CameraView.camera == null)
        CameraView.open(camera)
        CameraView.toWindow()
        CameraView.close()
        assertTrue(!CameraView.grid && CameraView.camera == null)
    }

    @Test
    fun readsPicturesNoBiggerThanTheScreenShowsThem() {
        assertEquals(1, pictureSample(640))
        assertEquals(1, pictureSample(896))
        assertEquals(2, pictureSample(1280))
        assertEquals(4, pictureSample(2560))
        assertEquals(1, pictureSample(-1))
    }
}
