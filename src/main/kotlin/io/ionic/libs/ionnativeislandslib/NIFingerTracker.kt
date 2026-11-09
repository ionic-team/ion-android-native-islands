package io.ionic.libs.ionnativeislandslib

import android.os.SystemClock
import android.view.MotionEvent
import android.view.VelocityTracker

/** How long after a finger lifts its speed still drives a scroller that starts moving. */
private const val FINGER_RELEASE_MS = 100L

/** Measures a finger on the page over an inner scroller, for the speed it gives the scroller. */
internal class NIFingerTracker {
    /** A finger on the page that came down over the inner scroller `scrollerId`. */
    private class Finger(val scrollerId: String, val tracker: VelocityTracker) {
        var liftedAt: Long? = null
    }

    private var finger: Finger? = null

    /** Follows an event the page gets; `scrollerAt` names the inner scroller a finger comes down on. */
    fun trackFinger(event: MotionEvent, scrollerAt: (x: Float, y: Float) -> String?) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                finger?.tracker?.recycle()
                finger = scrollerAt(event.x, event.y)?.let { Finger(it, VelocityTracker.obtain()) }
            }
            MotionEvent.ACTION_POINTER_DOWN -> release()
        }
        val current = finger ?: return
        current.tracker.addMovement(event)
        if (event.actionMasked == MotionEvent.ACTION_UP) current.liftedAt = event.eventTime
    }

    /**
     * The speed, in CSS px per ms, a finger drives `scrollerId` at while on it or as it lifts; null
     * for a scroller no finger drives.
     */
    fun fingerScrollVelocity(scrollerId: String, cssScale: Float): Pair<Float, Float>? {
        val current = finger?.takeIf { it.scrollerId == scrollerId } ?: return null
        val liftedAt = current.liftedAt
        if (liftedAt != null && SystemClock.uptimeMillis() - liftedAt > FINGER_RELEASE_MS) return null
        val tracker = current.tracker
        tracker.computeCurrentVelocity(1)
        return -tracker.xVelocity / cssScale to -tracker.yVelocity / cssScale
    }

    fun release() {
        finger?.tracker?.recycle()
        finger = null
    }
}
