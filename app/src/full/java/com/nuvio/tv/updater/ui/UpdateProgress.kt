package com.nuvio.tv.updater.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * An update on its way: a large circle that fills from 0 to 100% as it downloads, then a turning one while it installs, with
 * what happens next in words. [fraction]: how far the download is; null while installing.
 */
@Composable
internal fun UpdateProgress(fraction: Float?, installing: Boolean) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = NuvioTheme.spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
    ) {
        Box(Modifier.size(168.dp), contentAlignment = Alignment.Center) {
            val ring = NuvioTheme.colors.Secondary
            val rest = NuvioTheme.colors.TextPrimary.copy(alpha = 0.14f)
            if (installing || fraction == null) {
                val turn by rememberInfiniteTransition(label = "updateInstalling")
                    .animateFloat(0f, 360f, infiniteRepeatable(tween(1_100, easing = LinearEasing)), label = "updateTurn")
                Canvas(Modifier.fillMaxSize()) { circle(rest, 0f, 360f); circle(ring, turn - 90f, 100f) }
                Icon(Icons.Default.CloudDownload, null, tint = ring, modifier = Modifier.size(56.dp))
            } else {
                val shown by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(240, easing = LinearEasing), label = "updateDownloaded")
                Canvas(Modifier.fillMaxSize()) { circle(rest, 0f, 360f); circle(ring, -90f, 360f * shown) }
                Text(
                    "${(shown * 100).toInt()}%",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = NuvioTheme.colors.TextPrimary
                )
            }
        }
        Text(
            stringResource(if (installing) R.string.update_installing else R.string.update_downloading),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = NuvioTheme.colors.TextPrimary
        )
        Text(
            stringResource(if (installing) R.string.update_installing_next else R.string.update_downloading_next),
            style = MaterialTheme.typography.bodyLarge,
            color = NuvioTheme.colors.TextSecondary,
            textAlign = TextAlign.Center
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.circle(color: Color, from: Float, sweep: Float) {
    val line = 14.dp.toPx()
    drawArc(color, from, sweep, false, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), style = Stroke(line, cap = StrokeCap.Round))
}
