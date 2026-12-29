package com.nuvio.tv.domain.model

enum class HomeLayout(val displayName: String) {
    CLASSIC("Classic View"),
    GRID("Grid View"),
    MODERN("Modern View")
}

/** Home's layout until another is picked: plain rows, the installed apps first. */
val DEFAULT_HOME_LAYOUT = HomeLayout.CLASSIC
