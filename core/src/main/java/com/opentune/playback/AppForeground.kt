package com.opentune.playback

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Whether any of the app's screens is showing, from the activities' own start and stop. [onForeground] runs each
 * time the app comes back on screen (on the main thread).
 */
object AppForeground : Application.ActivityLifecycleCallbacks {
    private var started = 0
    private val _visibility = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** [visible], to watch. */
    val visibility: kotlinx.coroutines.flow.StateFlow<Boolean> = _visibility
    val visible get() = _visibility.value
    @Volatile var onForeground: (() -> Unit)? = null

    fun register(app: Application) { app.registerActivityLifecycleCallbacks(this) }

    override fun onActivityStarted(activity: Activity) {
        if (started++ == 0) { _visibility.value = true; runCatching { onForeground?.invoke() } }
    }

    override fun onActivityStopped(activity: Activity) {
        started = (started - 1).coerceAtLeast(0)
        if (started == 0) _visibility.value = false
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
