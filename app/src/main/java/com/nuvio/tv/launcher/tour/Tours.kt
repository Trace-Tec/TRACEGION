package com.nuvio.tv.launcher.tour

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Celebration
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.nuvio.tv.R
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.screens.setup.LauncherSetupWizardPrefs

/** What is up under a card of a tour. */
internal enum class TourPlace { PAGE, CAMERAS, CAMERA }

/**
 * One card of a tour. [route]: the page it goes to first, or null to stay. [spot]: what it points at ([tourSpot]); one of
 * the side menu's pages ("menu:library") is left out when that page isn't in the menu. [cameras]: only with (or without)
 * a camera saved. [high]: the card stands at the top, off what it points at.
 */
internal data class TourStep(
    val icon: ImageVector,
    @param:StringRes val title: Int,
    @param:StringRes val text: Int,
    val route: String? = null,
    val spot: String? = null,
    val place: TourPlace = TourPlace.PAGE,
    val cameras: Boolean? = null,
    val high: Boolean = false
)

/**
 * The guided tours: cards over the launcher itself, which goes from page to page under them (TourHost.kt).
 *
 * With every update that adds something to show: put it in [news], take the old cards out, and raise [NEWS]. That tour
 * then comes up once on every TV after the update. An update without new features leaves both alone.
 */
internal object Tours {
    enum class Kind { WELCOME, NEWS }

    /** Which set of new features [news] is about. */
    const val NEWS = 1

    private const val PREFS = "tours"
    private const val KEY_WELCOME = "welcome_due"
    private const val KEY_NEWS = "news_seen"

    var running by mutableStateOf<Kind?>(null)
        private set

    /** An update is asking something, or waits to be finished: its tour comes after that. */
    var held by mutableStateOf(false)

    /** Where the things a card can point at are, while a tour runs. */
    val spots = mutableStateMapOf<String, Rect>()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** At every start, before the setup: someone who still has to do that is new here. */
    fun noteStart(context: Context) {
        val kept = prefs(context)
        if (!kept.contains(KEY_WELCOME)) kept.edit().putBoolean(KEY_WELCOME, !LauncherSetupWizardPrefs.isDone(context)).apply()
    }

    /** The tour to show by itself, if any. */
    fun due(context: Context): Kind? = prefs(context).let { due(it.getBoolean(KEY_WELCOME, false), it.getInt(KEY_NEWS, 0)) }

    internal fun due(welcome: Boolean, seen: Int): Kind? = when {
        welcome -> Kind.WELCOME
        seen < NEWS -> Kind.NEWS
        else -> null
    }

    /** Shown once: also when it is skipped. To someone new everything is, so the welcome stands for both. */
    fun start(context: Context, kind: Kind) {
        prefs(context).edit().putBoolean(KEY_WELCOME, false).putInt(KEY_NEWS, NEWS).apply()
        running = kind
    }

    fun end() {
        running = null
        spots.clear()
    }

    fun steps(kind: Kind, menu: Set<String>, cameras: Boolean): List<TourStep> = (if (kind == Kind.WELCOME) welcome else news).filter { step ->
        (step.cameras == null || step.cameras == cameras) &&
            step.spot.orEmpty().let { !it.startsWith(MENU) || it.removePrefix(MENU) in menu }
    }

    const val MENU = "menu:"
    private fun page(icon: ImageVector, title: Int, text: Int, screen: Screen, opens: Boolean = true) =
        TourStep(icon, title, text, screen.route.takeIf { opens }, MENU + screen.route)

    private val welcome = listOf(
        TourStep(Icons.Default.AutoAwesome, R.string.tour_welcome, R.string.tour_welcome_text, Screen.Home.route),
        TourStep(Icons.Default.Home, R.string.tour_home, R.string.tour_home_text, Screen.Home.route),
        TourStep(Icons.Default.Menu, R.string.tour_menu, R.string.tour_menu_text, Screen.Home.route, "menu"),
        page(Icons.Default.NewReleases, R.string.tour_whats_new, R.string.tour_whats_new_text, Screen.WhatsNew),
        page(Icons.Default.Search, R.string.tour_search, R.string.tour_search_text, Screen.Search, opens = false),
        page(Icons.Default.VideoLibrary, R.string.tour_library, R.string.tour_library_text, Screen.Library),
        page(Icons.Default.Apps, R.string.tour_apps, R.string.tour_apps_text, Screen.Apps),
        page(Icons.Default.LiveTv, R.string.tour_live, R.string.tour_live_text, Screen.LiveTv),
        page(Icons.Default.EmojiEvents, R.string.tour_sports, R.string.tour_sports_text, Screen.Sports),
        page(Icons.Default.MusicNote, R.string.tour_music, R.string.tour_music_text, Screen.Music, opens = false),
        TourStep(Icons.Default.Videocam, R.string.tour_cameras, R.string.tour_cameras_text, Screen.Home.route, "home:CAMERAS"),
        page(Icons.Default.Settings, R.string.tour_settings, R.string.tour_settings_text, Screen.Settings),
        TourStep(Icons.Default.Celebration, R.string.tour_done, R.string.tour_done_text, Screen.Home.route)
    )

    private val news = listOf(
        TourStep(Icons.Default.AutoAwesome, R.string.tour_news, R.string.tour_news_text, Screen.Home.route),
        TourStep(Icons.Default.Menu, R.string.tour_news_menu, R.string.tour_news_menu_text, Screen.Library.route, "menu"),
        page(Icons.Default.EmojiEvents, R.string.tour_news_sports, R.string.tour_news_sports_text, Screen.Sports),
        TourStep(Icons.Default.Schedule, R.string.tour_news_clock, R.string.tour_news_clock_text, Screen.Home.route, "camera:clock", TourPlace.CAMERAS, cameras = true),
        TourStep(Icons.Default.Videocam, R.string.tour_news_buttons, R.string.tour_news_buttons_text, Screen.Home.route, "camera:buttons", TourPlace.CAMERA, cameras = true, high = true),
        TourStep(Icons.Default.NotificationsActive, R.string.tour_news_alerts, R.string.tour_news_alerts_text, Screen.Home.route, "camera:alerts", TourPlace.CAMERA, cameras = true, high = true),
        TourStep(Icons.Default.Videocam, R.string.tour_cameras, R.string.tour_news_cameras_text, Screen.Home.route, "home:CAMERAS", cameras = false),
        TourStep(Icons.Default.Speed, R.string.tour_news_vpn, R.string.tour_news_vpn_text, Screen.Home.route, "home:VPN"),
        TourStep(Icons.Default.NewReleases, R.string.tour_news_faster, R.string.tour_news_faster_text, Screen.Home.route),
        page(Icons.Default.Settings, R.string.tour_news_tours, R.string.tour_news_tours_text, Screen.Settings),
        TourStep(Icons.Default.Celebration, R.string.tour_done, R.string.tour_news_done_text, Screen.Home.route)
    )
}

/** Something a tour can point at. Costs nothing while none runs. */
internal fun Modifier.tourSpot(name: String): Modifier =
    if (Tours.running == null) this else onGloballyPositioned { Tours.spots[name] = it.boundsInWindow() }
