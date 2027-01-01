package com.nuvio.tv.cameras

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A picture of each camera, a new one about every second: what a TV with very little memory shows of the cameras the
 * highlight isn't on. One program gets them all, and a picture needs no video decoder.
 */
@Stable
internal class CameraPictures {
    private val now = mutableStateMapOf<String, Bitmap>()
    private val without = mutableStateMapOf<String, Boolean>()

    /** The picture of this second, or null: never an old one, which would pass for what the camera sees now. */
    operator fun get(camera: Camera): Bitmap? = now[camera.link]

    /** False once [camera] has given none: it plays in its turn then, which also says what is wrong with it. */
    fun expected(camera: Camera): Boolean = camera.link !in without

    fun got(camera: Camera, picture: Bitmap?) {
        if (picture == null) {
            now.remove(camera.link)
            without[camera.link] = true
            return
        }
        now[camera.link] = picture
        without.remove(camera.link)
        CameraStills[camera.link] = picture
    }

    fun clear() = now.clear()

    /** Keeps them coming until it is cancelled. */
    suspend fun keep(context: Context, cameras: List<Camera>) = coroutineScope {
        launch {
            delay(WAIT_MS)
            cameras.forEach { if (it.link !in now) got(it, null) }
        }
        try {
            while (isActive) {
                listen(context, cameras)
                clear()
                delay(TRY_AGAIN_MS)
            }
        } finally {
            clear()
        }
    }

    private suspend fun listen(context: Context, cameras: List<Camera>) = coroutineScope {
        val helper = try {
            withContext(Dispatchers.IO) { ReolinkHelper.picturing(context, cameras.mapNotNull { it.reolink }) }
        } catch (_: IOException) { return@coroutineScope }
        // Reading waits for the cameras and can't be cancelled: closing the helper ends it.
        val closing = launch { try { awaitCancellation() } finally { helper.close() } }
        val facts = LongArray(7)
        try {
            while (isActive) {
                val (camera, picture) = withContext(Dispatchers.IO) {
                    val jpeg = helper.next(facts)
                    if (facts[0].toInt() != ReolinkHelper.PICTURE) null
                    else cameras.getOrNull(facts[1].toInt())?.let { it to jpeg?.let(::decode) }
                } ?: continue
                got(camera, picture)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            // The helper is gone.
        } finally {
            closing.cancel()
        }
    }

    private fun decode(jpeg: ByteArray): Bitmap? = runCatching {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, size)
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply {
            inSampleSize = pictureSample(size.outWidth)
            inPreferredConfig = Bitmap.Config.RGB_565 // Half the memory: six of them, every second
        })
    }.getOrNull()

    private companion object {
        const val TRY_AGAIN_MS = 3_000L
        /** No picture by then: the camera plays in its turn until one comes. */
        const val WAIT_MS = 6_000L
    }
}

/** How much smaller a picture [width] across is read: 640 is enough for a third of the screen. */
internal fun pictureSample(width: Int): Int {
    var by = 1
    while (width / (by * 2) >= 480) by *= 2
    return by
}

/** [pictures] of [cameras] while this is on screen. */
@Composable
internal fun KeepPicturing(pictures: CameraPictures, cameras: List<Camera>) {
    val context = LocalContext.current.applicationContext
    val asked = remember(cameras) { cameras.filter { it.reolink != null } }
    var onScreen by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) {
        onScreen = true
        onStopOrDispose { onScreen = false }
    }
    LaunchedEffect(asked, onScreen) { if (onScreen && asked.isNotEmpty()) pictures.keep(context, asked) }
}
