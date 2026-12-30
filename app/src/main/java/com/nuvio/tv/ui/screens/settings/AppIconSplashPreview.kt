package com.nuvio.tv.ui.screens.settings

import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.viewinterop.AndroidView
import com.airbnb.lottie.LottieAnimationView
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.AppIconOption
import com.nuvio.tv.launcher.AppIconSplash

/** Plays an icon colour's start-up animation once, in the picker's banner spot. */
@Composable
internal fun AppIconSplashPreview(option: AppIconOption, colouredLauncher: Boolean, modifier: Modifier = Modifier) {
    val background = colorResource(R.color.splash_background)
    AndroidView(
        modifier = modifier.background(background),
        factory = { context ->
            LottieAnimationView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                repeatCount = 0
            }
        },
        update = { view ->
            val key = option to colouredLauncher
            if (view.tag != key) {
                view.tag = key
                view.cancelAnimation()
                view.setAnimation(R.raw.splash)
                AppIconSplash.apply(view.context, view, option, colouredLauncher)
                view.progress = 0f
                view.playAnimation()
            }
        },
        onRelease = { it.cancelAnimation() }
    )
}
