package com.nuvio.tv.livetv.sports

/** One row of the Live Now page. [league]: the league it is about; null: games of several. */
internal data class LiveNowRow(val kind: Kind, val league: String?, val events: List<SportsEvent>) {
    enum class Kind { LEAGUE, SOON, OTHERS }
}

/**
 * The Live Now page, the one Sports opens on: a row for each main league with a game on now, in their order (NFL,
 * college football, NBA, college basketball, WNBA), then what these leagues play next, then every other live game.
 */
internal object SportsLiveNow {
    private const val AHEAD_MS = 18 * 3_600_000L
    private const val LATE_MS = 30 * 60_000L
    private const val MOST_SOON = 40

    /**
     * [main]: the place of each main league, first is 0. [order]: the place of the others. [on]: a channel of yours has
     * the game; those come first, as they play at the press of OK. [airing]: what the feed calls live all week (golf,
     * a race weekend) is really on now.
     */
    fun rows(
        events: List<SportsEvent>, main: Map<String, Int>, order: Map<String, Int>, now: Long,
        mine: (SportsEvent) -> Boolean, on: (SportsEvent) -> Boolean, airing: (SportsEvent) -> Boolean
    ): List<LiveNowRow> {
        val games = events.distinctBy { it.id }
        val best = compareByDescending<SportsEvent> { on(it) }.thenByDescending { mine(it) }
        val live = games.filter { it.state == GameState.LIVE && (it.hasTime || airing(it)) }
        val byLeague = live.filter { it.leagueId in main }.groupBy { it.leagueId }
        val soon = games.filter { it.state == GameState.PRE && it.hasTime && it.leagueId in main && it.startMs in (now - LATE_MS)..(now + AHEAD_MS) }
            .sortedWith(compareBy<SportsEvent> { it.startMs }.then(best).thenBy { main[it.leagueId] }).take(MOST_SOON)
        val others = live.filter { it.leagueId !in main }.sortedWith(best.thenBy { order[it.leagueId] ?: Int.MAX_VALUE }.thenBy { it.startMs })
        return buildList {
            byLeague.keys.sortedBy { main[it] }.forEach { id -> add(LiveNowRow(LiveNowRow.Kind.LEAGUE, id, byLeague.getValue(id).sortedWith(best.thenBy { it.startMs }))) }
            if (soon.isNotEmpty()) add(LiveNowRow(LiveNowRow.Kind.SOON, null, soon))
            if (others.isNotEmpty()) add(LiveNowRow(LiveNowRow.Kind.OTHERS, null, others))
        }
    }
}
