package com.nuvio.tv.cameras

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Pets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioMenuDialog
import com.nuvio.tv.ui.components.NuvioMenuHeading
import com.nuvio.tv.ui.components.NuvioMenuRow
import com.nuvio.tv.ui.components.pageCardShape
import com.nuvio.tv.ui.components.skinPanel
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay

/** The bubble of [CameraAlerts], at the right side over every page. It takes neither the highlight nor a key press. */
@Composable
fun CameraAlertHost() {
    val alert by CameraAlerts.showing.collectAsState()
    val asking by CameraAlerts.asking.collectAsState()
    asking?.let { AskDialog(it) }
    // Kept while it slides away.
    var drawn by remember { mutableStateOf<CameraAlert?>(null) }
    LaunchedEffect(alert) {
        val now = alert ?: return@LaunchedEffect
        drawn = now
        delay(CameraAlerts.SHOWN_MS)
        CameraAlerts.done(now)
    }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = alert != null,
            enter = slideInHorizontally(tween(260)) { it } + fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(220)) { it } + fadeOut(tween(200)),
            // Below the clock of full-screen Live TV.
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 84.dp, end = 28.dp)
        ) {
            drawn?.let { Bubble(it) }
        }
    }
}

@Composable
private fun CameraAlert.words(): String = stringResource(
    when (what) {
        CameraAlert.Seen.PERSON -> R.string.camera_alert_person
        CameraAlert.Seen.VISITOR -> R.string.camera_alert_visitor
        CameraAlert.Seen.VEHICLE -> R.string.camera_alert_vehicle
        CameraAlert.Seen.ANIMAL -> R.string.camera_alert_animal
        CameraAlert.Seen.MOTION -> R.string.camera_alert_motion
    }, camera.name
)

/** How long to mute for: the words and the time. */
internal val MUTE_TIMES = listOf(
    R.string.camera_mute_1h to 3_600_000L,
    R.string.camera_mute_3h to 3 * 3_600_000L,
    R.string.camera_mute_8h to 8 * 3_600_000L,
    R.string.camera_mute_on to CameraAlerts.FOR_GOOD
)

/** Back was held on a bubble: OK watches that camera; below it, the ways to mute them all. */
@Composable
private fun AskDialog(alert: CameraAlert) {
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    LaunchedEffect(alert) { first.requestFocusAfterFrames() }
    NuvioMenuDialog(title = alert.words(), onDismiss = { CameraAlerts.answered() }) {
        NuvioMenuRow(stringResource(R.string.camera_watch), onClick = { CameraAlerts.answered(); CameraView.open(alert.camera) }, modifier = Modifier.focusRequester(first))
        NuvioMenuHeading(stringResource(R.string.camera_alerts_mute))
        MUTE_TIMES.forEach { (words, ms) ->
            NuvioMenuRow(stringResource(words), onClick = { CameraAlerts.mute(context, ms); CameraAlerts.answered() })
        }
    }
}

@Composable
private fun Bubble(alert: CameraAlert) {
    Row(
        Modifier.widthIn(max = 420.dp).skinPanel(pageCardShape(18.dp)).padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Which camera it is, from the last time it was watched.
        val still = remember(alert) { CameraStills[alert.camera.link] }
        if (still != null) Image(
            still.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(112.dp, 63.dp).clip(pageCardShape(10.dp))
        ) else Icon(
            when (alert.what) {
                CameraAlert.Seen.PERSON, CameraAlert.Seen.VISITOR -> Icons.Default.Person
                CameraAlert.Seen.VEHICLE -> Icons.Default.DirectionsCar
                CameraAlert.Seen.ANIMAL -> Icons.Default.Pets
                CameraAlert.Seen.MOTION -> Icons.AutoMirrored.Filled.DirectionsRun
            },
            contentDescription = null, tint = NuvioTheme.colors.Secondary, modifier = Modifier.size(34.dp)
        )
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                alert.words(),
                style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.TextPrimary, maxLines = 2
            )
            if (com.nuvio.tv.mobile.keyHintsShown) Text(
                stringResource(R.string.camera_alert_hold),
                style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary
            )
        }
    }
}
