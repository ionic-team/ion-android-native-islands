package io.ionic.libs.ionnativeislandslib

import android.graphics.Matrix
import android.view.MotionEvent
import android.view.View

/** A touch that went down on an island, and when it passes to the page instead. */
internal class NIIslandTouch(
    val host: View,
    /** Whether the page scrolls along each axis under the island. */
    val scrollsX: Boolean,
    val scrollsY: Boolean,
    /** The swipe axes of the system gesture band the touch began in; null outside every band. */
    val edge: Pair<Boolean, Boolean>?,
)

/**
 * Sends each gesture to the island it went down on, or to the page, and hands a drag the island
 * did not claim to the page once it moves the way the page scrolls.
 */
internal class NITouchRouter(
    private val touchSlop: Float,
    /** Sees each event the page gets, in the container's points. */
    private val onPageEvent: (MotionEvent) -> Unit,
) {
    private class Gesture(val island: NIIslandTouch, val down: MotionEvent) {
        /** The island asked its parents not to intercept. */
        var claimed = false
    }

    private val route = NIGestureRouteState<View>()
    private var gesture: Gesture? = null
    private var lastRouted: MotionEvent? = null

    /**
     * Delivers `event` to its gesture's owner; false when nothing owns it. `islandsAt` names the
     * islands a gesture can go down on, topmost first: the first that takes it owns the gesture, and
     * the page takes it when none does.
     */
    fun dispatch(event: MotionEvent, page: View?, islandsAt: () -> Sequence<NIIslandTouch>): Boolean {
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> NIGestureRouteState.Action.DOWN
            MotionEvent.ACTION_POINTER_DOWN -> NIGestureRouteState.Action.POINTER_DOWN
            MotionEvent.ACTION_POINTER_UP -> NIGestureRouteState.Action.POINTER_UP
            MotionEvent.ACTION_UP -> NIGestureRouteState.Action.UP
            MotionEvent.ACTION_CANCEL -> NIGestureRouteState.Action.CANCEL
            else -> NIGestureRouteState.Action.MOVE
        }
        if (action == NIGestureRouteState.Action.DOWN) {
            gesture?.down?.recycle()
            gesture = null
            // One that declines the touch (beside its own controls, say) passes it on.
            val island = islandsAt().firstOrNull { forward(it.host, page, event) }
            route.route(action, island?.host ?: page)
            if (island != null) {
                gesture = Gesture(island, MotionEvent.obtain(event))
                return true
            }
            if (page == null) return false
            forward(page, page, event)
            return true
        }
        val routed = route.route(action)
        val target = routed.target ?: return routed.consume
        if (event.actionMasked == MotionEvent.ACTION_MOVE && page != null && handOff(target, page, event)) return true
        forward(target, page, event)
        if (action == NIGestureRouteState.Action.UP || action == NIGestureRouteState.Action.CANCEL) {
            forgetLastRouted()
            forgetGesture()
        }
        return true
    }

    /** The island under the gesture keeps it, whatever way it moves. */
    fun claim() {
        gesture?.claimed = true
    }

    /** Cancels the gesture `target` owns, as `target` leaves the screen. */
    fun detach(target: View) {
        if (!route.detach(target)) return
        sendCancel(target)
        forgetLastRouted()
    }

    fun clear() {
        route.clear()
        forgetLastRouted()
        forgetGesture()
    }

    private fun forgetLastRouted() {
        lastRouted?.recycle()
        lastRouted = null
    }

    private fun forgetGesture() {
        gesture?.down?.recycle()
        gesture = null
    }

    private fun handOff(target: View, page: View, event: MotionEvent): Boolean {
        val gesture = gesture ?: return false
        if (event.pointerCount != 1) return false
        val dx = event.x - gesture.down.x
        val dy = event.y - gesture.down.y
        val island = gesture.island
        // Begun in a system gesture band and now its swipe (back, from a side): the page and the
        // system have it, whatever the island claimed.
        val edge = island.edge
        val leavesEdge = edge != null && NITouchHandoff.leavesEdge(dx, dy, touchSlop, edge.first, edge.second)
        if (!leavesEdge) {
            if (gesture.claimed) return false
            if (!NITouchHandoff.shouldHandOff(dx, dy, touchSlop, island.scrollsX, island.scrollsY)) return false
        }
        route.handOff(page)
        sendCancel(target)
        this.gesture = null
        forward(page, page, gesture.down)
        gesture.down.recycle()
        forward(page, page, event)
        return true
    }

    /** Whether `target` took the event. */
    private fun forward(target: View, page: View?, event: MotionEvent): Boolean {
        val copy = MotionEvent.obtain(event)
        if (target === page) {
            // The planes lie on the WebView, so their points are already the page's.
            onPageEvent(event)
        } else {
            // Into the island's own points: its place on the plane, then its move, scale and turn undone.
            copy.offsetLocation(-target.left.toFloat(), -target.top.toFloat())
            if (!target.matrix.isIdentity) {
                val inverse = Matrix()
                if (target.matrix.invert(inverse)) copy.transform(inverse)
            }
        }
        lastRouted?.recycle()
        lastRouted = MotionEvent.obtain(copy)
        val taken = target.dispatchTouchEvent(copy)
        copy.recycle()
        return taken
    }

    private fun sendCancel(target: View) {
        val previous = lastRouted ?: return
        val cancel = MotionEvent.obtain(previous)
        cancel.action = MotionEvent.ACTION_CANCEL
        target.dispatchTouchEvent(cancel)
        cancel.recycle()
    }
}
