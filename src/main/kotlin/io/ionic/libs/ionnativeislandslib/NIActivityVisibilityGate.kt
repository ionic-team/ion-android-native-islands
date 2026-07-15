package io.ionic.libs.ionnativeislandslib

/**
 * A live renderer runs only while its app and viewport gates are both open. Island
 * implementations with a per-frame loop combine the controller's `setViewportVisible`
 * and `onResume`/`onPause` callbacks through one of these so an offscreen or
 * backgrounded island never burns battery.
 */
class NIActivityVisibilityGate {
    var appActive: Boolean = true
        private set
    var viewportVisible: Boolean = true
        private set
    var destroyed: Boolean = false
        private set

    val shouldRun: Boolean
        get() = appActive && viewportVisible && !destroyed

    fun setAppActive(active: Boolean): Boolean {
        appActive = active
        return shouldRun
    }

    fun setViewportVisible(visible: Boolean): Boolean {
        viewportVisible = visible
        return shouldRun
    }

    fun destroy(): Boolean {
        destroyed = true
        return shouldRun
    }
}
