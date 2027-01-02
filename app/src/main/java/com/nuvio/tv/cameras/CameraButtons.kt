package com.nuvio.tv.cameras

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.launcher.tour.tourSpot
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.ui.OnScreenClock
import com.nuvio.tv.mobile.mobileRowScroll
import com.nuvio.tv.ui.components.SkinPanelKind
import com.nuvio.tv.ui.components.skinPanel
import com.nuvio.tv.ui.theme.NuvioButtonColors
import com.nuvio.tv.ui.theme.NuvioTheme

/** The time in the top right corner, the same clock as over Live TV. */
@Composable
internal fun BoxScope.CameraClock() {
    val context = LocalContext.current
    val settings = remember { LiveTvSettings(use24HourClock = android.text.format.DateFormat.is24HourFormat(context)) }
    OnScreenClock(settings, visible = true, Modifier.tourSpot("camera:clock"))
}

/** What is under a full-screen camera: its name with [dot] in front, a line about it, and the [buttons] in one glass bar. */
@Composable
internal fun CameraBar(name: String, dot: Color?, line: String?, buttons: @Composable RowScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, NuvioTheme.colors.VideoControlsScrim)))
            .padding(top = NuvioTheme.spacing.xxxl, bottom = NuvioTheme.spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            if (dot != null) Box(Modifier.size(DOT).clip(CircleShape).background(dot))
            Text(name, style = MaterialTheme.typography.titleLarge, color = NuvioTheme.colors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (line != null) Text(line, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary, textAlign = TextAlign.Center)
        Row(
            Modifier
                .tourSpot("camera:buttons")
                .skinPanel(RoundedCornerShape(BAR_CORNER), kind = SkinPanelKind.OVER_VIDEO)
                .mobileRowScroll()
                .padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.md),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            content = buttons
        )
    }
}

/** One round button with its name under it. Highlighted it fills and grows; an [urgent] one fills red. */
@Composable
internal fun CameraButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, urgent: Boolean = false) {
    var on by remember { mutableStateOf(false) }
    val fill by animateColorAsState(
        when { on && urgent -> NuvioTheme.colors.Error; on -> NuvioButtonColors.focusedContainer; else -> NuvioTheme.colors.TextPrimary.copy(alpha = 0.10f) }
    )
    val tint by animateColorAsState(
        when { on && urgent -> NuvioTheme.colors.TextPrimary; on -> NuvioButtonColors.focusedContent; urgent -> NuvioTheme.colors.ErrorSoft; else -> NuvioTheme.colors.TextPrimary }
    )
    val grown by animateFloatAsState(if (on) 1.12f else 1f)
    Column(
        modifier
            .width(BUTTON_WIDTH)
            .onFocusChanged { on = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
    ) {
        Box(Modifier.graphicsLayer { scaleX = grown; scaleY = grown }) {
            Box(
                Modifier.size(BUTTON).clip(CircleShape).background(fill)
                    .border(NuvioTheme.spacing.hairline, NuvioTheme.colors.TextPrimary.copy(alpha = if (on) 0f else 0.14f), CircleShape),
                contentAlignment = Alignment.Center
            ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(ICON)) }
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (on) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private val BUTTON = 48.dp
private val ICON = 24.dp
private val BUTTON_WIDTH = 124.dp
private val BAR_CORNER = 28.dp
private val DOT = 8.dp
