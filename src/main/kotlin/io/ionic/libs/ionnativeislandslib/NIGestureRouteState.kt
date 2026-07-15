package io.ionic.libs.ionnativeislandslib

/** One-owner gesture latch. Later pointers never repick a target; UP/CANCEL is delivered first. */
internal class NIGestureRouteState<T> {
    enum class Action { DOWN, POINTER_DOWN, MOVE, POINTER_UP, UP, CANCEL }

    var current: T? = null
        private set

    fun route(action: Action, downTarget: T? = null): T? {
        if (action == Action.DOWN) current = downTarget
        val targetForEvent = current
        if (action == Action.UP || action == Action.CANCEL) current = null
        return targetForEvent
    }

    fun clear() {
        current = null
    }
}
