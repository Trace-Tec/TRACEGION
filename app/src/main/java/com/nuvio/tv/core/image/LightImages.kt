package com.nuvio.tv.core.image

import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.crossfade
import com.nuvio.tv.core.performance.PerformanceMode

/** In Performance Mode a picture just appears: a row of posters fading in is redrawn in every frame while you move along it. */
internal class LightImages : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        if (!PerformanceMode.active.value) return chain.proceed()
        return chain.withRequest(chain.request.newBuilder().crossfade(false).build()).proceed()
    }
}
