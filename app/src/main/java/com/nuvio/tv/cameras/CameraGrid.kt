package com.nuvio.tv.cameras

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import android.os.SystemClock
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.performance.PerformanceMode
import com.nuvio.tv.livetv.data.MemoryPressure
import com.nuvio.tv.mobile.MobileTouchDialog
import com.nuvio.tv.ui.components.NuvioMenuRow
import com.nuvio.tv.ui.components.NuvioTile
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** The most cameras played at once: each is a stream to receive and to decode. More go on the next page. */
internal const val GRID_CAMERAS = 6

/** How many columns [count] cameras stand in, so that they're as big as the screen allows. */
internal fun gridColumns(count: Int): Int = when {
    count <= 1 -> 1
    count <= 4 -> 2
    else -> 3
}

/** How wide each picture (16:9) can be for the whole grid to fit in [width] by [height] with [gap] between them. */
internal fun gridTileWidth(width: Dp, height: Dp, gap: Dp, count: Int): Dp {
    val columns = gridColumns(count)
    val rows = (count + columns - 1) / columns
    return minOf((width - gap * (columns - 1)) / columns, (height - gap * (rows - 1)) / rows * (16f / 9f))
}

/** The last picture of each camera, kept only while the app runs: it shows at once while the camera connects. */
internal object CameraStills {
    private val stills = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Bitmap>) = size > 12
    }

    private val taken = HashMap<String, Long>()

    /** [get], only when it was taken in the last seconds: it can pass for what the camera sees now. */
    @Synchronized fun fresh(link: String): Bitmap? = stills[link]?.takeIf { SystemClock.elapsedRealtime() - (taken[link] ?: 0L) < FRESH_MS }

    private const val FRESH_MS = 8_000L

    @Synchronized operator fun get(link: String): Bitmap? = stills[link]
    @Synchronized operator fun set(link: String, picture: Bitmap) { stills[link] = picture; taken[link] = SystemClock.elapsedRealtime() }
}

/** What the grid has of each camera, for the full screen over it: the small videos that play, and pictures of this second. */
@androidx.compose.runtime.Stable
internal class GridPictures(private val stills: CameraPictures) {
    private val players = androidx.compose.runtime.mutableStateMapOf<String, CameraPlayer>()
    fun player(camera: Camera): CameraPlayer? = players[camera.link]
    fun still(camera: Camera): Bitmap? = stills[camera]
    fun has(link: String, player: CameraPlayer) { players[link] = player }
    fun lost(link: String, player: CameraPlayer) { if (players[link] === player) players.remove(link) }
}

/** The small video of [camera], drawn here or, while [camera] is being opened, full screen. */
@Composable
private fun BoxScope.TilePicture(camera: Camera, player: CameraPlayer, inTurns: Boolean = false, under: Bitmap? = null) {
    DisposableEffect(player) {
        val grid = CameraView.fromGrid
        grid?.has(camera.link, player)
        onDispose { grid?.lost(camera.link, player) }
    }
    if (CameraView.camera?.link != camera.link) CameraPicture(player, inTurns, under)
}

/** Every camera at once, silent and in its small picture. OK watches one full screen; Back from there comes back here. */
@Composable
internal fun CameraGrid() {
    val context = LocalContext.current
    val cameras by Cameras.saved.collectAsState()
    var page by remember { mutableIntStateOf(0) }
    var managing by remember { mutableStateOf(false) }
    val pages = cameras.chunked(GRID_CAMERAS)
    val shown = pages.getOrNull(page) ?: pages.firstOrNull().orEmpty()
    val first = remember { FocusRequester() }
    val turns = remember { Mutex() }
    val pictures = remember { CameraPictures() }
    // While one of them opens full screen only that one goes on, and once that plays none does.
    val opening = CameraView.camera
    val going = when {
        managing -> emptyList()
        opening == null -> shown
        CameraView.sharp == opening.link -> emptyList()
        else -> shown.filter { it.link == opening.link }
    }
    val handing = remember { GridPictures(pictures) }
    remember(handing) { CameraView.fromGrid = handing }
    DisposableEffect(handing) { onDispose { if (CameraView.fromGrid === handing) CameraView.fromGrid = null } }
    if (PerformanceMode.tightBox) KeepPicturing(pictures, if (going.isEmpty()) going else shown)
    LaunchedEffect(Unit) {
        // Up to six videos are about to start: a small box closed the whole launcher when it ran out of memory.
        if (PerformanceMode.smallBox) MemoryPressure.makeRoom(context)
        Cameras.load(context)
    }
    LaunchedEffect(page, shown.isEmpty(), managing, opening == null) { if (!managing && opening == null) first.requestFocusAfterFrames() }
    MobileTouchDialog(onDismissRequest = CameraView::closeAll, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Column(
            Modifier.fillMaxSize().background(NuvioTheme.colors.Background).padding(NuvioTheme.spacing.xl)
                .onPreviewKeyEvent { event ->
                    if (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_HOME && event.nativeKeyEvent.action == KeyEvent.ACTION_UP) CameraView.closeAll()
                    false
                },
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val gap = NuvioTheme.spacing.lg
                val wide = gridTileWidth(maxWidth, maxHeight, gap, shown.size)
                // The one watched last has the highlight again.
                val at = shown.indexOfFirst { it.link == CameraView.lastWatched }.coerceAtLeast(0)
                Column(verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = Alignment.CenterHorizontally) {
                    shown.chunked(gridColumns(shown.size)).forEachIndexed { row, line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            line.forEachIndexed { column, camera ->
                                val index = row * gridColumns(shown.size) + column
                                key(camera.link) { GridTile(camera, index, camera in going, turns, pictures, Modifier.width(wide).then(if (index == at) Modifier.focusRequester(first) else Modifier)) }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(0.6f), horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
                NuvioMenuRow(
                    stringResource(R.string.cameras_manage), onClick = { managing = true },
                    modifier = Modifier.weight(1f).then(if (shown.isEmpty()) Modifier.focusRequester(first) else Modifier)
                )
                if (pages.size > 1) NuvioMenuRow(stringResource(R.string.cameras_more), onClick = { page = (page + 1) % pages.size }, modifier = Modifier.weight(1f))
            }
        }
        Box(Modifier.fillMaxSize()) { CameraClock() }
        if (managing) com.nuvio.tv.mobile.MobileCamerasDialog { managing = false }
    }
}

@Composable
private fun GridTile(camera: Camera, index: Int, plays: Boolean, turns: Mutex, pictures: CameraPictures, modifier: Modifier) {
    var on by remember { mutableStateOf(false) }
    NuvioTile(onClick = { CameraView.fromGrid?.player(camera)?.keepStill(); CameraView.open(camera) }, modifier = modifier.onFocusChanged { on = it.hasFocus }) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            // Not behind the page that adds cameras: six videos leave a small box no time to follow what is typed.
            if (plays && PerformanceMode.tightBox) {
                if (camera.reolink != null && pictures.expected(camera)) GridStill(camera, on || CameraView.camera?.link == camera.link, pictures) else GridTurn(camera, on, turns)
            }
            else if (plays) GridPicture(camera, if (CameraView.camera == null) index else 0)
            else CameraStills[camera.link]?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), alpha = 0.5f) }
            Text(
                camera.name,
                style = MaterialTheme.typography.titleSmall,
                color = NuvioTheme.colors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, NuvioTheme.colors.VideoControlsScrim)))
                    .padding(horizontal = NuvioTheme.spacing.md, vertical = NuvioTheme.spacing.sm)
            )
        }
    }
}

@Composable
private fun BoxScope.GridPicture(camera: Camera, index: Int) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val player = remember(camera.link) { CameraPlayer(context, camera, light = true, scope, small = true) }
    LifecycleStartEffect(player) {
        // One after the other: six at the same moment is a lot to ask of a small box.
        player.start(after = index * GRID_STEP_MS)
        onStopOrDispose { player.stopPlaying() }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    TilePicture(camera, player)
}

/**
 * On a TV with very little memory: every camera shows a picture of this second, all of them over one small program
 * ([CameraPictures]), and the one the highlight is on plays. They are all there within a moment, without six videos.
 */
@Composable
private fun BoxScope.GridStill(camera: Camera, highlighted: Boolean, pictures: CameraPictures) {
    var playing by remember(camera.link) { mutableStateOf(false) }
    LaunchedEffect(highlighted) {
        if (highlighted) delay(TURN_REST_MS) // Not while the highlight only passes
        playing = highlighted
    }
    val now = pictures[camera]
    if (playing) {
        val context = LocalContext.current.applicationContext
        val scope = rememberCoroutineScope()
        val player = remember(camera.link) { CameraPlayer(context, camera, light = true, scope, small = true) }
        LifecycleStartEffect(player) {
            player.start()
            onStopOrDispose { player.stopPlaying() }
        }
        DisposableEffect(player) { onDispose { player.release() } }
        TilePicture(camera, player, inTurns = now != null, under = now)
        return
    }
    val before = now ?: CameraStills[camera.link]
    Box(Modifier.matchParentSize().background(Color.Black)) // theme-check: ok: black around the video
    before?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.matchParentSize(), alpha = if (now != null) 1f else 0.5f) }
    if (now == null) Text(
        stringResource(R.string.camera_connecting),
        style = MaterialTheme.typography.bodyMedium,
        color = NuvioTheme.colors.TextPrimary,
        modifier = Modifier.align(Alignment.Center)
    )
}

/**
 * On a TV with very little memory, for a camera that gives no single pictures: the one the highlight is on plays, and the others take turns ([turns]), a few
 * seconds each, their last picture staying up in between. So two play at once, never six.
 */
@Composable
private fun BoxScope.GridTurn(camera: Camera, highlighted: Boolean, turns: Mutex) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val player = remember(camera.link) { CameraPlayer(context, camera, light = true, scope, small = true) }
    var onScreen by remember(player) { mutableStateOf(false) }
    LifecycleStartEffect(player) {
        onScreen = true
        onStopOrDispose { onScreen = false; player.stopPlaying() }
    }
    LaunchedEffect(player, onScreen, highlighted) {
        if (!onScreen) return@LaunchedEffect
        try {
            if (highlighted) {
                delay(TURN_REST_MS) // Not while the highlight only passes
                player.start()
                awaitCancellation()
            }
            while (true) {
                turns.withLock {
                    player.start()
                    withTimeoutOrNull(TURN_WAIT_MS) { player.state.first { it == CameraPlayer.State.LIVE } }?.let { delay(TURN_MS) }
                    player.stopPlaying()
                }
                delay(TURN_REST_MS)
            }
        } finally {
            player.stopPlaying()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    TilePicture(camera, player, inTurns = true)
}

private const val GRID_STEP_MS = 120L

/** How long a camera waits for its first picture when it has its turn, and how long it then plays. */
private const val TURN_WAIT_MS = 10_000L
private const val TURN_MS = 2_500L
private const val TURN_REST_MS = 400L
