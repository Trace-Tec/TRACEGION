package com.nuvio.tv.launcher

import android.content.Context
import android.graphics.Color
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.airbnb.lottie.LottieProperty
import com.airbnb.lottie.model.KeyPath
import com.airbnb.lottie.value.LottieValueCallback
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.AppIconOption
import com.nuvio.tv.ui.components.LaunchAnimationState
import org.json.JSONArray
import org.json.JSONObject

/**
 * The start-up animation in each app icon colour. There is one animation (raw/splash), drawn in the
 * Original colours; the other icon colours only change its logo gradients, listed in
 * raw/splash_palettes.json and swapped in while it plays. (Nuvio Launcher also has the word
 * LAUNCHER in it, white or in those colours; Monolith's animation is its name alone, so colouredLauncher does nothing.)
 */
object AppIconSplash {
    const val PREFS = "livetv_app_icon"
    const val KEY_LAUNCHER_FOLLOWS_COLOUR = "launcher_follows_icon_color"

    fun launcherFollowsColour(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LAUNCHER_FOLLOWS_COLOUR, true)

    /** The colour picked in Appearance > App icon (saved when it is picked). */
    fun selectedOption(context: Context): AppIconOption =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("color", null)
            ?.let { name -> AppIconOption.entries.firstOrNull { it.name == name } }
            ?: AppIconOption.ORIGINAL

    /** The start-up animation for the chosen icon colour and LAUNCHER setting. */
    internal fun launchAnimation(context: Context, quick: Boolean = false) = LaunchAnimationState(
        R.raw.splash,
        R.drawable.ic_splash_logo,
        option = selectedOption(context),
        colouredLauncher = launcherFollowsColour(context),
        quick = quick
    )

    /** Recolours the loaded splash for [option], with LAUNCHER white or in the icon's colours. */
    fun apply(context: Context, lottie: LottieDrawable, option: AppIconOption, colouredLauncher: Boolean) =
        recolour(context, option,
            { k, v -> lottie.addValueCallback(k, LottieProperty.GRADIENT_COLOR, LottieValueCallback(v)) })

    /** As above, for a preview view. */
    fun apply(context: Context, view: LottieAnimationView, option: AppIconOption, colouredLauncher: Boolean) =
        recolour(context, option,
            { k, v -> view.addValueCallback(k, LottieProperty.GRADIENT_COLOR, LottieValueCallback(v)) })

    private inline fun recolour(
        context: Context,
        option: AppIconOption,
        gradient: (KeyPath, Array<Int>) -> Unit
    ) {
        if (option == AppIconOption.ORIGINAL) return // The animation is already in these colours.
        val palette = palettes(context).optJSONObject(option.name) ?: return
        val logo = palette.getJSONObject("logo")
        logo.keys().forEach { layer -> gradient(KeyPath(layer, "**"), colours(logo.getJSONArray(layer))) }
    }

    private fun colours(array: JSONArray): Array<Int> = Array(array.length()) { Color.parseColor(array.getString(it)) }

    @Volatile private var cached: JSONObject? = null

    private fun palettes(context: Context): JSONObject = cached ?: context.resources
        .openRawResource(R.raw.splash_palettes).bufferedReader().use { JSONObject(it.readText()) }
        .also { cached = it }
}
