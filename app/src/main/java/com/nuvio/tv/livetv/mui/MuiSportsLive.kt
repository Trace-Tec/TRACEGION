package com.nuvio.tv.livetv.mui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.SportsBaseball
import androidx.compose.material.icons.filled.SportsBasketball
import androidx.compose.material.icons.filled.SportsCricket
import androidx.compose.material.icons.filled.SportsFootball
import androidx.compose.material.icons.filled.SportsGolf
import androidx.compose.material.icons.filled.SportsHockey
import androidx.compose.material.icons.filled.SportsMma
import androidx.compose.material.icons.filled.SportsMotorsports
import androidx.compose.material.icons.filled.SportsRugby
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.SportsTennis
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.livetv.sports.LiveNowRow
import com.nuvio.tv.livetv.sports.Sport
import com.nuvio.tv.livetv.sports.SportsCatalog
import com.nuvio.tv.livetv.sports.SportsEvent

/** The Live Now page's rows with their names: each league's, then Coming Up, then the other live games. */
@Composable
internal fun liveNowGroups(rows: List<LiveNowRow>): List<Pair<String, List<SportsEvent>>> = rows.map { row ->
    val name = when (row.kind) {
        LiveNowRow.Kind.LEAGUE -> row.league?.let { SportsCatalog.league(it)?.name }.orEmpty()
        LiveNowRow.Kind.SOON -> stringResource(R.string.sports_live_soon)
        LiveNowRow.Kind.OTHERS -> stringResource(R.string.sports_live_others)
    }
    name to row.events
}

internal fun sportVector(sp: Sport): ImageVector = when (sp) {
    Sport.FOOTBALL -> Icons.Filled.SportsSoccer
    Sport.AMERICAN_FOOTBALL -> Icons.Filled.SportsFootball
    Sport.BASKETBALL -> Icons.Filled.SportsBasketball
    Sport.HOCKEY -> Icons.Filled.SportsHockey
    Sport.BASEBALL -> Icons.Filled.SportsBaseball
    Sport.RUGBY, Sport.AUSSIE_RULES -> Icons.Filled.SportsRugby
    Sport.FIGHTING, Sport.WRESTLING -> Icons.Filled.SportsMma
    Sport.RACING -> Icons.Filled.SportsMotorsports
    Sport.GOLF -> Icons.Filled.SportsGolf
    Sport.TENNIS -> Icons.Filled.SportsTennis
    Sport.CRICKET -> Icons.Filled.SportsCricket
    else -> Icons.Filled.EmojiEvents
}
