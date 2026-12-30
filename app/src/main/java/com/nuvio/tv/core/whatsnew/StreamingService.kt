package com.nuvio.tv.core.whatsnew

import com.nuvio.tv.BuildConfig

/** The What's New page, in the side menu: there with a TMDB key in the build, as every title on it comes from TMDB. */
object WhatsNewFeature {
    val available: Boolean get() = BuildConfig.TMDB_API_KEY.isNotBlank()
}

/**
 * The streaming services on What's New, in their order. [ids]: their numbers in TMDB's United States list, plans with ads
 * included. [network]: its number among TMDB's TV networks, which have the long logos. [colour]: its own, behind the logo.
 * A service gets a new number when it is renamed or joined with another, so [names] finds those in the list itself.
 */
enum class StreamingService(val label: String, internal val ids: Set<Int>, internal val network: Int, val colour: Long, internal vararg val names: String) {
    NETFLIX("Netflix", setOf(8, 1796), 213, 0xFFE50914, "netflix"),
    PRIME_VIDEO("Prime Video", setOf(9, 2100), 1024, 0xFF0578FF, "amazon prime video", "prime video"),
    HBO_MAX("HBO Max", setOf(1899), 3186, 0xFF5A1FD1, "hbo max"),
    // By number only: Apple's shop, which rents and sells, has nearly the same name.
    APPLE_TV("Apple TV", setOf(350), 2552, 0xFF3A3A40),
    DISNEY_PLUS("Disney+", setOf(337), 2739, 0xFF0B2A8A, "disney plus", "disney+"),
    HULU("Hulu", setOf(15), 453, 0xFF0F9F57, "hulu"),
    PARAMOUNT_PLUS("Paramount+", setOf(531, 1770, 2303, 2616), 4330, 0xFF0064FF, "paramount plus", "paramount+"),
    PEACOCK("Peacock", setOf(386, 387), 3353, 0xFF2A2A2E, "peacock"),
    DISCOVERY_PLUS("Discovery+", setOf(520), 4353, 0xFF1B3FC4, "discovery plus", "discovery+"),
    MGM_PLUS("MGM+", setOf(34), 6219, 0xFF8A6A1F, "mgm plus", "mgm+"),
    AMC_PLUS("AMC+", setOf(526), 4661, 0xFF34343A, "amc plus", "amc+"),
    STARZ("Starz", setOf(43), 318, 0xFF0E4A55, "starz"),
    CRUNCHYROLL("Crunchyroll", setOf(283), 1112, 0xFFF47521, "crunchyroll");

    /** This service's numbers in [listed] (TMDB's own list, number to name); the ones known here if it couldn't be read. */
    internal fun idsIn(listed: Map<Int, String>): Set<Int> {
        if (listed.isEmpty()) return ids
        val named = listed.filterValues { name ->
            val n = name.trim().lowercase()
            // "HBO Max Amazon Channel" is the same service sold through another; its own entry says it all.
            "channel" !in n && names.any { n == it || n.startsWith("$it ") }
        }.keys
        return ((ids intersect listed.keys) + named).ifEmpty { ids }
    }
}

/** One new film, new series or new season. [date]: when it came out (yyyy-MM-dd), or null when TMDB gives no day for it. */
data class NewTitle(
    val tmdbId: Int,
    val series: Boolean,
    val name: String,
    val picture: String?,
    val date: String?,
    /** For a show: 1 is a new series, more a new season of one. */
    val season: Int = 0
)

data class NewOnService(val shows: List<NewTitle>, val movies: List<NewTitle>) {
    val isEmpty: Boolean get() = shows.isEmpty() && movies.isEmpty()
}
