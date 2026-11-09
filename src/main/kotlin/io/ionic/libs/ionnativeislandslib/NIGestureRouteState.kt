package io.ionic.libs.ionnativeislandslib

/** One-owner gesture latch. Later pointers never repick a target; UP/CANCEL is delivered first. */
internal class NIGestureRouteState<T> {
    enum class Action { DOWN, POINTER_DOWN, MOVE, POINTER_UP, UP, CANCEL }

    data class Route<T>(val target: T?, val consume: Boolean)

    private sealed interface Owner<out T> {
        data object None : Owner<Nothing>

        data class Target<T>(val target: T) : Owner<T>

        /** The owner left mid-gesture; the rest of the gesture is swallowed. */
        data object Detached : Owner<Nothing>
    }

    private var owner: Owner<T> = Owner.None

    fun route(action: Action, downTarget: T? = null): Route<T> {
        if (action == Action.DOWN) owner = downTarget?.let { Owner.Target(it) } ?: Owner.None
        val current = owner
        val target = (current as? Owner.Target)?.target
        if (action == Action.UP || action == Action.CANCEL) owner = Owner.None
        return Route(target, consume = current != Owner.None)
    }

    fun handOff(target: T) {
        owner = Owner.Target(target)
    }

    fun detach(target: T): Boolean {
        if ((owner as? Owner.Target)?.target !== target) return false
        owner = Owner.Detached
        return true
    }

    fun clear() {
        owner = Owner.None
    }
}
