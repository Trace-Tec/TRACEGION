package com.nuvio.tv.ui.screens.whatsnew

import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nuvio.tv.R
import com.nuvio.tv.core.whatsnew.NewTitle
import com.nuvio.tv.core.whatsnew.StreamingService
import com.nuvio.tv.core.whatsnew.WhatsNewRepository
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.MenuButton
import com.nuvio.tv.ui.components.NUVIO_TAB_LIFT_ROOM
import com.nuvio.tv.ui.components.NuvioChoice
import com.nuvio.tv.ui.components.NuvioChoiceMenu
import com.nuvio.tv.ui.components.NuvioMessage
import com.nuvio.tv.ui.components.NuvioPageTop
import com.nuvio.tv.ui.components.NuvioSectionHeading
import com.nuvio.tv.ui.components.NuvioTabSurface
import com.nuvio.tv.ui.components.NuvioTile
import com.nuvio.tv.ui.components.TabLine
import com.nuvio.tv.ui.components.menuReturn
import com.nuvio.tv.ui.components.selectedTabFocus
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.datePattern
import com.nuvio.tv.ui.util.tryRequestFocus
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.delay

/** Going along the services loads each one the highlight rests on, not every one it passes. */
private const val REST_MS = 350L

/** The services' pills: large, as a logo has to be known from across a room, and long, as the logos are. */
private val SERVICE_PILL_W = 208.dp
private val SERVICE_PILL_H = 100.dp
private val SERVICE_LOGO_W = 150.dp
private val SERVICE_LOGO_H = 54.dp
private val PICKED_RING = 3.dp
private val LOGO_INK = Color.White // theme-check: ok: on a service's own colour, the same in every theme

private val TILE_WIDTH = 244.dp
private val TILE_HEIGHT = 137.dp

/** The tile's picture is loaded at about its size on a 1080p TV. */
private const val PICTURE_PX_W = 512
private const val PICTURE_PX_H = 288

/** What's New: the streaming services along the top, and what came out on the one picked in the last 30 days, or in a month of the past year. */
@Composable
fun WhatsNewScreen(onOpenTitle: (id: String, type: String) -> Unit, viewModel: WhatsNewViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    WhatsNewPage(state, onPick = viewModel::pick, onMonth = viewModel::pickMonth, onRetry = viewModel::retry, onOpenTitle = onOpenTitle)
}

@Composable
internal fun WhatsNewPage(
    state: WhatsNewState,
    onPick: (StreamingService) -> Unit,
    onMonth: (YearMonth?) -> Unit,
    onRetry: () -> Unit,
    onOpenTitle: (id: String, type: String) -> Unit,
    today: LocalDate = LocalDate.now()
) {
    val selectedTab = remember { FocusRequester() }
    val lastTile = remember { FocusRequester() }
    // The title opened last, to come back to.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        repeat(10) {
            if ((if (opened != null) lastTile else selectedTab).tryRequestFocus()) return@LaunchedEffect
            delay(50)
        }
        selectedTab.tryRequestFocus()
    }
    val edge = PaddingValues(horizontal = NuvioTheme.spacing.xxl)
    Column(Modifier.fillMaxSize().menuReturn().padding(top = NuvioTheme.spacing.xl)) {
        NuvioPageTop(
            stringResource(R.string.whats_new_on, state.service.label), Modifier.padding(edge),
            subtitle = state.month?.let { stringResource(R.string.whats_new_subtitle_month, it.label()) } ?: stringResource(R.string.whats_new_subtitle),
            beside = { MonthButton(state.month, today, onMonth) }
        )
        TabLine(selectedTab = selectedTab) {
            ServiceTabs(state.service, state.logos, selectedTab, onPick)
        }
        val titles = state.titles
        when {
            state.failed -> NuvioMessage(
                stringResource(R.string.whats_new_failed), stringResource(R.string.whats_new_failed_why), Modifier.fillMaxSize(),
                action = stringResource(R.string.action_retry), onAction = onRetry
            )
            titles == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
            titles.isEmpty -> NuvioMessage(
                state.month?.let { stringResource(R.string.whats_new_nothing_month, state.service.label, it.label()) } ?: stringResource(R.string.whats_new_nothing, state.service.label),
                null, Modifier.fillMaxSize()
            )
            else -> key(state.service, state.month) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    @Composable
                    fun Titles(heading: Int, all: List<NewTitle>) {
                        if (all.isEmpty()) return
                        NuvioSectionHeading(stringResource(heading), Modifier.padding(edge), small = true)
                        LazyRow(
                            state = rememberLazyListState(),
                            contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.xxl, vertical = NuvioTheme.spacing.sm),
                            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
                        ) {
                            items(all, key = { it.key }) { title ->
                                NewTitleTile(title, today, state.month != null, if (opened == title.key) Modifier.focusRequester(lastTile) else Modifier) {
                                    opened = title.key
                                    onOpenTitle("tmdb:${title.tmdbId}", if (title.series) "series" else "movie")
                                }
                            }
                        }
                    }
                    Titles(R.string.whats_new_shows, titles.shows)
                    Titles(R.string.whats_new_movies, titles.movies)
                }
            }
        }
    }
}

/** Which stretch of time the page is about: the last 30 days, or one of the past twelve months from a list. */
@Composable
private fun MonthButton(month: YearMonth?, today: LocalDate, onMonth: (YearMonth?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val lately = stringResource(R.string.whats_new_last_30)
    MenuButton({ open = true }) { place, press ->
        NuvioTabSurface(selected = month != null, onClick = press, modifier = place) {
            Text(month?.label() ?: lately, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
            Icon(Icons.Default.ArrowDropDown, null, Modifier.size(NuvioTheme.spacing.xl))
        }
    }
    if (open) NuvioChoiceMenu(
        stringResource(R.string.whats_new_when),
        listOf(NuvioChoice<YearMonth?>(null, lately)) + WhatsNewRepository.months(today).map { NuvioChoice<YearMonth?>(it, it.label()) },
        selected = month, onPick = { open = false; onMonth(it) }, onDismiss = { open = false }
    )
}

/** "March 2026", as the region writes it. */
private fun YearMonth.label(): String = DateTimeFormatter.ofPattern(datePattern("MMMMyyyy"), Locale.getDefault()).format(atDay(1))

private val NewTitle.key: String get() = "$series:$tmdbId"

@Composable
private fun ServiceTabs(selected: StreamingService, logos: Map<StreamingService, String>, selectedTab: FocusRequester, onPick: (StreamingService) -> Unit) {
    var resting by remember { mutableStateOf<StreamingService?>(null) }
    LaunchedEffect(resting) {
        val on = resting ?: return@LaunchedEffect
        delay(REST_MS)
        onPick(on)
    }
    LazyRow(
        state = rememberLazyListState(initialFirstVisibleItemIndex = (selected.ordinal - 2).coerceAtLeast(0)),
        contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.xxl, vertical = NUVIO_TAB_LIFT_ROOM),
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
    ) {
        items(StreamingService.entries, key = { it.name }) { service ->
            ServicePill(
                service, logos[service], selected = service == selected, onClick = { onPick(service) },
                modifier = Modifier.onFocusChanged { if (it.isFocused) resting = service else if (resting == service) resting = null }
            )
        }
    }
}

/** A service: its long logo in white on its own colour, or its name while there is no logo to show. */
@Composable
private fun ServicePill(service: StreamingService, logo: String?, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    var broken by remember(logo) { mutableStateOf(false) }
    val name = service.label
    val shape = com.nuvio.tv.ui.theme.pillShape()
    // The picked one: a ring, and a little room between it and the colour.
    val picked = if (selected) Modifier.border(PICKED_RING, NuvioTheme.colors.FocusRing, shape).padding(NuvioTheme.spacing.xs + NuvioTheme.spacing.xxs) else Modifier
    NuvioTile(
        onClick,
        modifier.selectedTabFocus(selected).size(SERVICE_PILL_W, SERVICE_PILL_H).semantics {
            contentDescription = name
            this.selected = selected
        },
        shape = shape
    ) {
        Box(Modifier.fillMaxSize().then(picked).clip(shape).background(Color(service.colour)), contentAlignment = Alignment.Center) {
            if (logo == null || broken) Text(
                name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = LOGO_INK, maxLines = 1
            ) else AsyncImage(
                model = logo, contentDescription = null, contentScale = ContentScale.Fit, onError = { broken = true },
                colorFilter = ColorFilter.tint(LOGO_INK), modifier = Modifier.size(SERVICE_LOGO_W, SERVICE_LOGO_H)
            )
        }
    }
}

@Composable
private fun NewTitleTile(title: NewTitle, today: LocalDate, dated: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ground = NuvioTheme.colors.Background
    NuvioTile(onClick, modifier.width(TILE_WIDTH).height(TILE_HEIGHT), shape = RoundedCornerShape(NuvioTheme.radii.md)) {
        Box(Modifier.fillMaxSize()) {
            val context = LocalContext.current
            AsyncImage(
                model = remember(title.picture) { ImageRequest.Builder(context).data(title.picture).size(PICTURE_PX_W, PICTURE_PX_H).build() },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().drawWithCache {
                    val shade = Brush.verticalGradient(0.35f to Color.Transparent, 0.72f to ground.copy(alpha = 0.78f), 1f to ground.copy(alpha = 0.94f))
                    onDrawWithContent { drawContent(); drawRect(shade) }
                }
            )
            if (title.season > 0) Text(
                if (title.season == 1) stringResource(R.string.whats_new_series) else stringResource(R.string.whats_new_season, title.season),
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                color = if (title.season == 1) NuvioTheme.colors.OnSecondary else NuvioTheme.colors.TextPrimary,
                modifier = Modifier.padding(NuvioTheme.spacing.sm).clip(RoundedCornerShape(NuvioTheme.radii.sm))
                    .background(if (title.season == 1) NuvioTheme.colors.Secondary else ground.copy(alpha = 0.82f))
                    .padding(horizontal = NuvioTheme.spacing.sm, vertical = NuvioTheme.spacing.xxs)
            )
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = NuvioTheme.spacing.md, vertical = NuvioTheme.spacing.sm)) {
                Text(
                    title.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    color = NuvioTheme.colors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                daysAgo(title.date, today)?.let { days ->
                    Text(
                        // "Out Mar 14" in a month of its own: "290 days ago" says nothing.
                        if (dated) stringResource(R.string.whats_new_out_on, DateTimeFormatter.ofPattern(datePattern("MMMd"), Locale.getDefault()).format(LocalDate.parse(title.date)))
                        else when (days) {
                            0 -> stringResource(R.string.whats_new_today)
                            1 -> stringResource(R.string.whats_new_yesterday)
                            else -> pluralStringResource(R.plurals.whats_new_days_ago, days, days)
                        },
                        style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary, maxLines = 1
                    )
                }
            }
        }
    }
}

internal fun daysAgo(date: String?, today: LocalDate): Int? =
    runCatching { ChronoUnit.DAYS.between(LocalDate.parse(date), today).toInt() }.getOrNull()?.takeIf { it >= 0 }
