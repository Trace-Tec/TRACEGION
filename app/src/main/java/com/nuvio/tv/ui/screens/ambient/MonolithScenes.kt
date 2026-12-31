package com.nuvio.tv.ui.screens.ambient

import android.content.Context
import androidx.annotation.DrawableRes
import com.nuvio.tv.R

/**
 * The screensaver's own pictures: six monoliths, each on a world of its own and each with a few words cut into it.
 * Drawn for the app (tools/tracegion/monolith).
 */
internal object MonolithScenes {
    @get:DrawableRes
    val pictures = listOf(
        R.drawable.monolith_world_steel, R.drawable.monolith_world_obsidian, R.drawable.monolith_world_twin,
        R.drawable.monolith_world_spire, R.drawable.monolith_world_broken, R.drawable.monolith_world_gate
    )

    fun slides(context: Context): List<AmbientSlide> = pictures.map { picture ->
        AmbientSlide(
            id = "monolith:$picture", title = "", backdropUrl = "android.resource://${context.packageName}/$picture",
            logoUrl = null, genres = emptyList(), isPhoto = true
        )
    }.shuffled()
}
