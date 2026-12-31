package com.nuvio.tv.ui.screens.home

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.core.apps.InstalledApp
import com.nuvio.tv.domain.model.AppSkin
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.components.BREATH_MS
import com.nuvio.tv.ui.components.CatalogRowSection
import com.nuvio.tv.ui.components.InstalledAppCard
import com.nuvio.tv.ui.components.pageBackground
import com.nuvio.tv.ui.theme.NuvioTheme
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Home as a TV shows it, from the real top bar, app tiles and posters. The pictures go to the folder LOOK_SHOTS names, to
 * look at (the "Tracegion look" workflow); without it this only checks that long names are shown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = HomeTopBarTestApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeLookTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var view: View
    private val first = FocusRequester()

    private val apps = listOf("Camera Viewer" to 0xFF1E6F8E, "PIA" to 0xFF2F8F4E, "YouTube" to 0xFFB3282D, "Reolink" to 0xFF2B5FB8, "Plex" to 0xFFB98A1B)
        .map { (name, colour) -> InstalledApp(packageName = name, label = name, isTvApp = true) to colour.toInt() }

    private val titles = listOf(
        "Arrival", "The Hitchhiker's Guide to the Galaxy", "Dune", "Spider-Man: Across the Spider-Verse", "Heat",
        "The Good, the Bad and the Ugly", "Up"
    )

    private fun banner(name: String, colour: Int) = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888).also {
        val canvas = Canvas(it)
        canvas.drawColor(colour)
        canvas.drawText(name, 240f, 150f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AndroidColor.WHITE; textSize = 44f; textAlign = Paint.Align.CENTER })
    }

    private fun home(skin: AppSkin) {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val pia = ComponentName("com.privateinternetaccess.android", "com.kape.vpn.MainActivity")
        shadowOf(app.packageManager).run {
            addActivityIfNotPresent(pia)
            addIntentFilterForActivity(pia, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
        }
        val row = CatalogRow(
            addonId = "a", addonName = "Cinemeta", addonBaseUrl = "", catalogId = "top", catalogName = "Popular", type = ContentType.MOVIE,
            items = titles.mapIndexed { i, name ->
                MetaPreview(
                    id = "tt$i", type = ContentType.MOVIE, name = name, poster = null, posterShape = PosterShape.POSTER, background = null,
                    logo = null, description = null, releaseInfo = "${2010 + i}", imdbRating = null, genres = emptyList()
                )
            }
        )
        compose.mainClock.autoAdvance = false // The highlight never stops breathing
        compose.setContent {
            view = LocalView.current
            NuvioTheme(appTheme = AppTheme.TRACEGION, launcherSkin = skin) {
                Box(Modifier.fillMaxSize().pageBackground()) {
                    Column(Modifier.padding(top = UNDER_TOP_BAR), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xl)) {
                        Column {
                            Text("Apps", style = MaterialTheme.typography.headlineMedium, color = NuvioTheme.colors.TextPrimary, modifier = Modifier.padding(start = 48.dp, bottom = 12.dp))
                            Row(Modifier.padding(start = 48.dp).height(88.dp), horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)) {
                                apps.forEachIndexed { i, (entry, colour) ->
                                    InstalledAppCard(
                                        entry, { it, _ -> banner(it.label, colour) }, {}, {}, showLabel = false, width = 156.dp,
                                        modifier = if (i == 0) Modifier.focusRequester(first) else Modifier
                                    )
                                }
                            }
                        }
                        CatalogRowSection(row, { _, _, _ -> }, showAddonName = false)
                    }
                    HomeTopBarHeader({}, {}, {}, Modifier.align(Alignment.TopEnd))
                }
            }
        }
        compose.mainClock.advanceTimeBy(300)
        compose.runOnIdle { first.requestFocus() }
        repeat(10) { Thread.sleep(20); compose.mainClock.advanceTimeBy(32) }
    }

    private fun shot(name: String) {
        val folder = System.getenv("LOOK_SHOTS")?.takeIf { it.isNotBlank() } ?: return
        val picture = compose.runOnIdle { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `Liquid Glass`() {
        home(AppSkin.GLASS)
        assertTrue(compose.onAllNodes(hasContentDescription("The Good, the Bad and the Ugly"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        shot("home-glass-1")
        compose.mainClock.advanceTimeBy(BREATH_MS.toLong() - 320)
        shot("home-glass-2")
    }

    @Test fun `Monolith`() {
        home(AppSkin.MONOLITH)
        Thread.sleep(400) // Space is read on a thread of its own
        compose.mainClock.advanceTimeBy(BREATH_MS.toLong() * 2 - 320)
        shot("home-monolith")
    }

    @Test fun `Monolith on a slow box`() {
        com.nuvio.tv.core.performance.PerformanceMode.set(com.nuvio.tv.core.performance.PerformanceMode.Setting.ON)
        try {
            home(AppSkin.MONOLITH)
            Thread.sleep(400)
            compose.mainClock.advanceTimeBy(500)
            shot("home-monolith-slow")
        } finally { com.nuvio.tv.core.performance.PerformanceMode.set(com.nuvio.tv.core.performance.PerformanceMode.Setting.AUTOMATIC) }
    }

    @Test fun `Classic`() {
        home(AppSkin.CLASSIC)
        shot("home-classic")
    }
}
