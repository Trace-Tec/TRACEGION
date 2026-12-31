package com.nuvio.tv.core.launcher

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.activity.ComponentActivity
import java.lang.ref.WeakReference

/**
 * One copy of the launcher at a time. Android keeps what Home opens apart from what an app's icon opens (or an
 * installer's "Open", a link, a search): opened one way and then the other, the whole launcher was started a second time
 * beside the first, with its loading screen and twice the memory.
 */
internal object OneLauncher {
    private const val TAG = "OneLauncher"
    private var open: WeakReference<ComponentActivity>? = null

    enum class Step { STAY, TAKE_OVER, HAND_OVER, OPEN_AS_HOME }

    /**
     * What a launcher that is just being created does. [another]: one is already open. [byHome]: this one was opened as
     * the Home app, and then it stays: closing it again showed the TV's own home screen. So the launcher loads once more
     * the first time Home is pressed after it was made the Home app, and never after. [plain]: by its icon, with nothing
     * asked of it. [isHome]: this app is the TV's Home app.
     */
    internal fun step(another: Boolean, byHome: Boolean, plain: Boolean, isHome: Boolean, restored: Boolean): Step = when {
        another && byHome -> Step.TAKE_OVER
        another -> Step.HAND_OVER
        plain && isHome && !restored -> Step.OPEN_AS_HOME
        else -> Step.STAY
    }

    /** First thing in MainActivity.onCreate: true when [activity] isn't needed and has finished. [pass] gives an open one the new request. */
    fun settle(activity: ComponentActivity, restored: Boolean, pass: (ComponentActivity, Intent) -> Unit): Boolean {
        val intent = activity.intent
        val other = open?.get()?.takeIf { it !== activity && !it.isFinishing && !it.isDestroyed }
        val byHome = intent?.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)
        val plain = intent?.action == Intent.ACTION_MAIN && intent.data == null &&
            (intent.hasCategory(Intent.CATEGORY_LAUNCHER) || intent.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER))
        when (step(other != null, byHome, plain, LauncherSetup.isDefaultHome(activity), restored)) {
            Step.STAY -> Unit
            Step.TAKE_OVER -> other?.finishAndRemoveTask()
            Step.HAND_OVER -> if (other != null && toFront(activity, other)) {
                if (!plain && intent != null) pass(other, intent)
                if (activity.taskId == other.taskId) activity.finish() else activity.finishAndRemoveTask()
                return true
            } else other?.finishAndRemoveTask()
            Step.OPEN_AS_HOME -> if (openHome(activity)) {
                activity.finishAndRemoveTask()
                return true
            }
        }
        open = WeakReference(activity)
        return false
    }

    val noneOpen: Boolean get() = open?.get() == null

    fun closed(activity: ComponentActivity) {
        if (open?.get() === activity) open = null
    }

    /** Home as the remote's button opens it. Naming no app, so Android files it as Home and finds the one already open. */
    fun homeIntent(): Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun openHome(activity: ComponentActivity): Boolean =
        runCatching { activity.startActivity(homeIntent()) }.onFailure { Log.w(TAG, "Home didn't open", it) }.isSuccess

    private fun toFront(activity: ComponentActivity, other: ComponentActivity): Boolean = runCatching {
        (activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).moveTaskToFront(other.taskId, 0)
    }.onFailure { Log.w(TAG, "the open launcher didn't come to the front", it) }.isSuccess
}
