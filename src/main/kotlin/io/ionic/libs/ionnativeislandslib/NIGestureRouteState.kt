package io.ionic.libs.ionnativeislandslib

/** One-owner gesture latch. Later pointers never repick a target; UP/CANCEL is delivered first. */
internal class NIGestureRouteState<T> {
    enum class Action { DOWN, POINTER_DOWN, MOVE, POINTER_UP, UP, CANCEL }

    data class Route<T>(val target: T?, val consume: Boolean)

    var current: T? = null
        private set
    private var orphaned = false

    fun route(action: Action, downTarget: T? = null): Route<T> {
        if (action == Action.DOWN) {
            current = downTarget
            orphaned = false
        }
        val targetForEvent = current
        val consume = targetForEvent != null || orphaned
        if (action == Action.UP || action == Action.CANCEL) {
            current = null
            orphaned = false
        }
        return Route(targetForEvent, consume)
    }

    /** Gives the rest of the gesture to [target]; the caller cancels the previous owner. */
    fun handOff(target: T) {
        current = target
    }

    fun detach(target: T): Boolean {
        if (current !== target) return false
        current = null
        orphaned = true
        return true
    }

    fun clear() {
        current = null
        orphaned = false
    }
}
