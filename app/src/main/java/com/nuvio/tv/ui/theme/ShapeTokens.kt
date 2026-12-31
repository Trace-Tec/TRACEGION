package com.nuvio.tv.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class NuvioRadiusTokens(
    val none: Dp,
    val xxs: Dp,
    val xs: Dp,
    val sm: Dp,
    val md: Dp,
    val lg: Dp,
    val xl: Dp,
    val xxl: Dp,
    val panel: Dp,
    val full: Dp
)

@Immutable
data class NuvioShapeTokens(
    val posterCard: Shape,
    val backdropCard: Shape,
    val collectionCard: Shape,
    val button: Shape,
    val iconButton: Shape,
    val chip: Shape,
    val badge: Shape,
    val dialog: Shape,
    val sidePanel: Shape,
    val sidebar: Shape,
    val navItem: Shape,
    val progress: Shape,
    val slider: Shape,
    val field: Shape,
    val menu: Shape,
    val circle: Shape
)

object NuvioRadii {
    /** Monolith is on: square cut, with only the edge taken off. Set by [NuvioTheme]. */
    var square by androidx.compose.runtime.mutableStateOf(true)
        internal set

    val soft = NuvioRadiusTokens(
        none = 0.dp,
        xxs = 2.dp,
        xs = 4.dp,
        sm = 8.dp,
        md = 12.dp,
        lg = 14.dp,
        xl = 16.dp,
        xxl = 20.dp,
        panel = 28.dp,
        full = 999.dp
    )

    internal val cut = NuvioRadiusTokens(
        none = 0.dp,
        xxs = 1.dp,
        xs = 2.dp,
        sm = 3.dp,
        md = 5.dp,
        lg = 5.dp,
        xl = 6.dp,
        xxl = 6.dp,
        panel = 6.dp,
        full = 999.dp // What is really round stays round
    )

    val tokens: NuvioRadiusTokens get() = if (square) cut else soft
}

object NuvioShapes {
    private fun of(r: NuvioRadiusTokens, pill: androidx.compose.ui.unit.Dp, sidebar: androidx.compose.ui.unit.Dp) = NuvioShapeTokens(
        posterCard = RoundedCornerShape(r.md),
        backdropCard = RoundedCornerShape(r.xl),
        collectionCard = RoundedCornerShape(r.xl),
        button = RoundedCornerShape(r.md),
        iconButton = RoundedCornerShape(r.md),
        chip = RoundedCornerShape(pill),
        badge = RoundedCornerShape(r.xs),
        dialog = RoundedCornerShape(r.xl),
        sidePanel = RoundedCornerShape(r.xxl),
        sidebar = RoundedCornerShape(sidebar),
        navItem = RoundedCornerShape(pill),
        progress = RoundedCornerShape(r.xxs),
        slider = RoundedCornerShape(pill),
        field = RoundedCornerShape(r.md),
        menu = RoundedCornerShape(r.lg),
        circle = CircleShape
    )

    private val soft = of(NuvioRadii.soft, NuvioRadii.soft.full, 30.dp)
    private val cut = of(NuvioRadii.cut, 4.dp, 6.dp)

    val tokens: NuvioShapeTokens get() = if (NuvioRadii.square) cut else soft
}
