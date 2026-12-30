package com.nuvio.tv.updater

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** An install the user started that ended with the app still open: it was turned down, or it failed (Android's words). */
internal object UpdateInstallEnded {
    class End(val problem: String?)

    private val _ends = MutableSharedFlow<End>(extraBufferCapacity = 1)
    val ends: SharedFlow<End> = _ends.asSharedFlow()

    fun report(problem: String?) { _ends.tryEmit(End(problem)) }
}
