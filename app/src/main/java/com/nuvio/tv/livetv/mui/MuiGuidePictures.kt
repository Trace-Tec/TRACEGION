package com.nuvio.tv.livetv.mui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nuvio.tv.R
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.ui.LiveTvViewModel
import com.nuvio.tv.livetv.ui.formatClock
import com.nuvio.tv.livetv.ui.titleMarks
import com.nuvio.tv.livetv.ui.guideArt
import com.nuvio.tv.ui.components.pageCardShape
import com.nuvio.tv.ui.components.skinCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

/*
 * The guide with pictures (Guide tools › Display › Pictures in the Guide): every show is a block filled with its own
 * picture, with the title and time in big letters over it, and the channel's logo large at the start of the row. It has no
 * info panel: the block itself says what is on, so there is room for tall rows. While a channel plays, its picture is in a
 * box at the top right with what is on it beside it; with nothing playing the rows have that room too.
 *
 * Light enough for a small TV stick: only the blocks on screen ask for a picture, one small copy each, and only the long
 * titles of the channel you are on move.
 */

internal val PICTURE_ROW_H = 108.dp
private val PICTURE_NAME_W = 156.dp

/** What the time axis shows across: two hours, so a half-hour show has room for its name. */
private const val PICTURE_MINUTES = 120f

/** The picture is this wide at most, at the start of the block: stretched over a three-hour film only a sliver of it would show. */
private val PICTURE_W = 600.dp

/** The size it is loaded at, whatever the block's: one copy a show, small enough for a stick with 1 GB. */
private const val PICTURE_PX_W = 640
private const val PICTURE_PX_H = 360

/** On a slow box: little more than half of it to read and to hand to the graphics chip. */
private const val SLOW_PX_W = 480
private const val SLOW_PX_H = 270

/** Moving quickly through the channels asks for nothing: a picture is looked for once its block has stayed this long. */
private const val PICTURE_WAIT_MS = 220L

/** The titles of the channel you are on start to slide once you have stayed on it this long. */
private const val TITLE_WAIT_MS = 500L

/** With pictures on, the parts the blocks take over are off in the guide. The saved settings stay as they are. */
internal fun LiveTvSettings.asPictureGuide(phone: Boolean): LiveTvSettings =
    if (!guidePictures) this
    else if (phone) copy(guidePictures = false)
    // OK plays a channel in the box, and OK on it again is full screen: always so here, as the box is part of this guide.
    else copy(showProgramDetails = false, showProgramTimes = true, openFullscreenOnSelect = false)

internal fun pictureNameWidth(guideW: Dp): Dp = if (guideW <= 0.dp) PICTURE_NAME_W else (guideW * 0.2f).coerceIn(112.dp, PICTURE_NAME_W)

internal fun pictureMinuteWidth(room: Dp): Dp = (room / PICTURE_MINUTES).coerceIn(4.dp, 9.dp)

/** The strip above the times; the playing channel's picture also uses the height of the bar above, as the plain guide's does. */
private val PLAYING_H = 96.dp

/** How wide the playing channel's picture is: 0 with nothing playing. */
@Composable
internal fun playingPictureWidth(playing: LiveChannel?): Dp =
    if (playing == null) 0.dp else (PLAYING_H + MuiTopBarRowHeight + 8.dp) * (16f / 9f)

/**
 * The strip over the times: the show the highlight is on ([about]; what is playing while the highlight is elsewhere), with
 * the playing channel's picture at the right (the screen draws it into the box), which stays on that channel.
 */
@Composable
internal fun GuideNowPlaying(
    vm: LiveTvViewModel,
    playing: LiveChannel?,
    about: Pair<LiveChannel, EpgProgram?>?,
    now: Long,
    use24h: Boolean,
    s: LiveTvSettings,
    width: Dp,
    onRect: (Rect?) -> Unit,
) {
    val box = playing != null && s.showPreview && width > 0.dp
    if (!box) SideEffect { onRect(null) }
    if (about == null || !s.showPreview) {
        Spacer(Modifier.height(4.dp))
        return
    }
    val (ch, p) = about
    val title = p?.let { titleMarks(it.title).title } ?: ch.name
    Row(Modifier.fillMaxWidth().height(PLAYING_H), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (s.showChannelLogos && !ch.logo.isNullOrBlank()) MuiLogo(ch.logo, 60.dp, wide = 1.7f, name = ch.name)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val name = if (s.showChannelNumbers) "${ch.number} · ${ch.name}" else ch.name
            MuiText(if (ch.key == playing?.key) stringResource(R.string.guide_you_are_watching, ch.name) else name, size = 15, color = Mui.accent, weight = FontWeight.SemiBold)
            MuiText(title, size = 23, strong = true, weight = FontWeight.Bold)
            if (p != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val days = com.nuvio.tv.livetv.ui.rememberGuideDayLabels()
                MuiText("${days.dayClock(p.startMs, now, use24h)} – ${formatClock(p.stopMs, use24h)}", size = 15, color = Mui.Text)
                if (p.isLive(now)) {
                    MuiProgress(p.progress(now), Modifier.width(140.dp), height = 5.dp)
                    MuiText(stringResource(R.string.mpb_min_left, ((p.stopMs - now) / 60_000L).coerceAtLeast(0).toInt()), size = 15, color = Mui.Dim)
                }
            }
            val words = rememberMuiShowInfo(vm, ch, p).description
            if (!words.isNullOrBlank()) MuiText(words, size = 14, color = Mui.Dim)
        }
        if (box) Box(
            Modifier.width(width).fillMaxHeight().wrapContentHeight(Alignment.Bottom, unbounded = true)
                .aspectRatio(16f / 9f).clip(pageCardShape(14.dp)).background(Color.Black) // theme-check: ok: behind the video, as in every player
                .onGloballyPositioned { onRect(it.boundsInWindow()) }
        )
    }
    Spacer(Modifier.height(6.dp))
}

/** What a block needs besides its title and times. Equal while nothing about the show changed, so a block isn't drawn up again when the highlight only passes its row. */
@androidx.compose.runtime.Immutable
internal data class GuidePicture(val vm: LiveTvViewModel, val channel: LiveChannel, val program: EpgProgram, val now: Long, /** No words that slide. */ val still: Boolean = false)

@Composable
internal fun GuidePictureFace(
    of: GuidePicture,
    x: Dp,
    w: Dp,
    title: String,
    times: String?,
    live: Boolean,
    past: Boolean,
    progress: Float,
    replay: Boolean,
    liveTag: Boolean,
    newTag: Boolean,
    focused: Boolean,
    moving: () -> Boolean,
    scrollPx: () -> Int,
    /** How wide the part of the times on screen is; 0 while that isn't known. */
    viewPx: () -> Int = { 0 },
    /** The channel you are on: its long titles slide. */
    rowOn: () -> Boolean = { false },
) {
    val accent = Mui.accent
    val shape = pageCardShape(14.dp)
    // On now stands out from what comes later, and what is over steps back.
    val ground = (if (live) accent.copy(alpha = 0.16f) else Mui.Sheer).compositeOver(Mui.Bg)
    Box(
        Modifier.fillMaxSize().clip(shape).background(ground)
            .drawWithContent {
                drawContent()
                if (live && progress > 0f) {
                    val h = 5.dp.toPx()
                    drawRect(Mui.Text.copy(alpha = 0.22f), Offset(0f, size.height - h), Size(size.width, h))
                    drawRect(accent, Offset(0f, size.height - h), Size(size.width * progress.coerceIn(0f, 1f), h))
                }
                if (focused) {
                    val line = 4.dp.toPx()
                    drawOutlineOf(shape, accent, line)
                }
            },
    ) {
        // A show can start left of the screen or end right of it: its picture and words keep to the part you can see.
        Box(
            Modifier.layout { measurable, constraints ->
                val shift = offScreen(scrollPx(), x, constraints.maxWidth)
                val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = seen(scrollPx(), viewPx(), x, shift, constraints.maxWidth)))
                layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(shift, 0) }
            },
        ) {
            GuideShowPicture(of, ground, live, past, focused)
            // Too narrow for words (a few minutes): the picture alone.
            // The time now runs behind the words, never through them.
            if (live) Box(Modifier.fillMaxSize().drawBehind {
                val block = w.toPx() - BLOCK_EDGES.toPx()
                drawRect(accent, Offset(block * progress - offScreen(scrollPx(), x, block.toInt()) - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), size.height), alpha = 0.6f)
            })
            if (w >= 56.dp) GuidePictureWords(of, w, title, times, live, past, replay, liveTag, newTag, focused, moving, rowOn)
        }
    }
}

/** The empty edge a cell keeps on both sides (GuideCell). */
private val BLOCK_EDGES = 6.dp

/** How much of a block is past the left edge of the times; its last part always keeps some of the words. */
private fun Density.offScreen(scroll: Int, x: Dp, width: Int): Int =
    (scroll - x.roundToPx()).coerceIn(0, (width - 72.dp.roundToPx()).coerceAtLeast(0))

/** How much of a block, from [shift] on, is on screen before the right edge of the times. */
private fun Density.seen(scroll: Int, view: Int, x: Dp, shift: Int, width: Int): Int {
    val rest = width - shift
    if (view <= 0) return rest
    return (scroll + view - x.roundToPx() - shift).coerceIn(minOf(72.dp.roundToPx(), rest), rest)
}

/** "9:00 PM – 9:30 PM" as "9:00 – 9:30" where there is no room for more; the times above say which half of the day. */
internal fun shortRange(times: String): String = times.replace(HALF_OF_DAY, "")

private val HALF_OF_DAY = Regex("""[\s\u00A0\u202F]?[AaPp]\.?[Mm]\.?""")

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawOutlineOf(shape: androidx.compose.ui.graphics.Shape, color: Color, line: Float) {
    // Twice as wide, half of it cut off by the block's own edge: the line follows the corners exactly.
    when (val o = shape.createOutline(size, layoutDirection, this)) {
        is androidx.compose.ui.graphics.Outline.Rounded -> drawRoundRect(color, cornerRadius = o.roundRect.topLeftCornerRadius, style = Stroke(line * 2f))
        else -> drawRoundRect(color, cornerRadius = CornerRadius.Zero, style = Stroke(line * 2f))
    }
}

@Composable
private fun GuideShowPicture(of: GuidePicture, ground: Color, live: Boolean, past: Boolean, focused: Boolean) {
    val (channel, program) = of.channel to of.program
    // The guide's own picture didn't load: the show's from your addons is looked for instead.
    var broken by remember(channel.key, program.startMs) { mutableStateOf<String?>(null) }
    val art by produceState(GuideArtSeen.of(channel, program), channel.key, program.startMs, program.title, broken) {
        if (broken == null && value != null) return@produceState
        delay(PICTURE_WAIT_MS)
        // Not on the way somewhere: on a slow box each picture looked for and read holds up the next step.
        androidx.compose.runtime.snapshotFlow { com.nuvio.tv.core.performance.RemoteRest.resting }.first { it }
        value = of.vm.guideArt(channel, program, broken)?.takeIf { it != broken }
        GuideArtSeen.keep(channel, program, value)
    }
    val url = art ?: return
    val context = LocalContext.current
    val request = remember(url) { ImageRequest.Builder(context).data(url).run {
        if (com.nuvio.tv.core.performance.PerformanceMode.active.value) size(SLOW_PX_W, SLOW_PX_H) else size(PICTURE_PX_W, PICTURE_PX_H)
    }.build() }
    // Dark under the words, clear at the picture's middle, and gone into the block at its end.
    val dim = if (focused) 0f else if (live) 0.08f else if (past) 0.62f else 0.42f
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        alignment = PICTURE_FACES,
        onError = { if (broken == null) broken = url },
        modifier = Modifier.fillMaxHeight()
            .layout { measurable, constraints ->
                val wide = minOf(constraints.maxWidth, PICTURE_W.roundToPx())
                val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
            .drawWithCache {
                val ends = size.width >= PICTURE_W.toPx() - 1f
                val shade = Brush.horizontalGradient(
                    0f to ground.copy(alpha = 0.9f), 0.45f to ground.copy(alpha = 0.62f), 0.78f to ground.copy(alpha = 0.18f),
                    1f to ground.copy(alpha = if (ends) 1f else 0.1f),
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(shade)
                    if (dim > 0f) drawRect(ground, alpha = dim)
                }
            },
    )
}

/** Faces are in the upper part of a picture: a wide, low block shows that part. */
private val PICTURE_FACES = BiasAlignment(0f, -0.45f)

@Composable
private fun GuidePictureWords(
    of: GuidePicture,
    w: Dp,
    title: String,
    times: String?,
    live: Boolean,
    past: Boolean,
    replay: Boolean,
    liveTag: Boolean,
    newTag: Boolean,
    focused: Boolean,
    moving: () -> Boolean,
    rowOn: () -> Boolean,
) {
    val narrow = w < 170.dp
    val twoLines = w < 330.dp
    val quiet = if (past && !focused) Mui.Dim else Mui.Text
    val slide = focused && !of.still && !moving()
    // Once you stay on a channel, not on every one you pass.
    // Watched from the side: reading it here drew up every block of the row again with each step up or down.
    val isOn by androidx.compose.runtime.rememberUpdatedState(rowOn)
    val titles by produceState(false) {
        androidx.compose.runtime.snapshotFlow { isOn() }.collectLatest { on ->
            value = false
            if (on) { delay(TITLE_WAIT_MS); value = true }
        }
    }
    // Two lines are enough for most titles of a short show; one that is still cut goes on one line to slide.
    var cut by remember(title, w) { mutableStateOf(false) }
    val slideTitle = titles && !of.still && !moving() && (!twoLines || cut)
    Column(
        Modifier.fillMaxSize().padding(start = if (narrow) 10.dp else 16.dp, end = 10.dp, bottom = 3.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (replay) Icon(Icons.Filled.Replay, null, tint = if (focused) Mui.accent else Mui.Dim, modifier = Modifier.padding(end = 6.dp).size(18.dp))
            MuiText(
                title, size = if (w < 130.dp) 15 else if (narrow) 18 else 25, strong = true, weight = FontWeight.Bold, color = quiet,
                maxLines = if (twoLines && !slideTitle) 2 else 1, marquee = slideTitle, marqueeForever = true,
                onCut = if (twoLines) { c -> if (c && !slideTitle) cut = true } else null, modifier = Modifier.weight(1f, fill = false),
            )
            if (!twoLines) Tags(liveTag, newTag)
        }
        if (times != null) MuiText(if (twoLines) shortRange(times) else times, size = if (narrow) 14 else 18, weight = FontWeight.SemiBold, color = quiet.copy(alpha = 0.88f))
        // Under the highlight the show says what it is about; the others say what is left of them, or what kind they are.
        if (!twoLines) {
            val line = if (focused) about(of) else null
            val left = if (live) stringResource(R.string.mpb_min_left, ((of.program.stopMs - of.now) / 60_000L).coerceAtLeast(0).toInt()) else null
            val kind = of.program.category?.takeIf { it.isNotBlank() }
            val under = line ?: listOfNotNull(left, kind).joinToString(" · ")
            if (under.isNotBlank()) MuiText(under, size = 16, color = if (left != null && line == null) Mui.accent else quiet.copy(alpha = 0.78f), marquee = slide)
        }
    }
}

@Composable
private fun Tags(live: Boolean, new: Boolean) {
    if (live) GuideTitleTag(stringResource(R.string.home_hero_live), Mui.Live)
    if (new) GuideTitleTag(stringResource(R.string.iptv_panel_new), Mui.accent)
}

@Composable
private fun about(of: GuidePicture): String? =
    rememberMuiShowInfo(of.vm, of.channel, of.program, pauseMs = 350L).description?.replace('\n', ' ')?.trim()?.takeIf { it.isNotEmpty() }

/** The channel at the start of its row: the logo as large as the row allows, or its name in big letters when it has none. */
@Composable
internal fun GuidePictureChannel(ch: LiveChannel, s: LiveTvSettings, rowSel: Boolean, nameW: Dp, focused: Boolean, favorite: Boolean, playing: Boolean) {
    val accent = Mui.accent
    Column(
        Modifier.width(nameW).fillMaxHeight().padding(top = 4.dp, bottom = 4.dp, end = 8.dp)
            .skinCard(pageCardShape(14.dp), if (focused) Mui.Focus else if (rowSel) Mui.Raised else Mui.Card)
            .drawBehind {
                if (focused || rowSel) drawRect(accent, Offset.Zero, Size(5.dp.toPx(), size.height))
                if (playing && s.markPlayingChannel && !focused) drawRoundRect(
                    accent, style = Stroke(4.dp.toPx()), cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                )
            }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val logo = s.showChannelLogos && !ch.logo.isNullOrBlank()
        if (logo) {
            val h = 64.dp
            MuiLogo(ch.logo, h, wide = ((nameW - 26.dp) / h).coerceAtLeast(1.01f), name = ch.name)
        } else MuiText(ch.name, size = 18, strong = true, maxLines = if (s.showChannelNumbers) 2 else 3, align = TextAlign.Center)
        if (s.showChannelNumbers || favorite) Row(verticalAlignment = Alignment.CenterVertically) {
            if (s.showChannelNumbers) MuiText("${ch.number}", size = 15, color = Mui.Dim)
            if (favorite) Icon(Icons.Filled.Star, null, tint = Mui.Star, modifier = Modifier.padding(start = 5.dp).size(14.dp))
        }
    }
}

/** The pictures found this session, so a block that comes back on screen has its picture in its first frame. */
private object GuideArtSeen {
    private const val MOST = 400
    private val seen = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > MOST
    }

    private fun key(ch: LiveChannel, p: EpgProgram) = ch.key + "|" + p.startMs + "|" + p.title

    fun of(ch: LiveChannel, p: EpgProgram): String? = seen[key(ch, p)]

    fun keep(ch: LiveChannel, p: EpgProgram, url: String?) {
        if (url != null) seen[key(ch, p)] = url else seen.remove(key(ch, p))
    }
}
