package io.ionic.libs.ionnativeislandslib

import android.view.Choreographer

/**
 * The time islands are placed for: while a frame loop runs, the vsync time of the frame it last
 * ran in; otherwise the system clock.
 */
internal class NIFrameClock {
    private var frameNanos = 0L
    private var looping = 0
    private var inFrame = false

    fun now(): Long = if (looping > 0 || inFrame) frameNanos else System.nanoTime()

    internal fun started() {
        // A loop posted outside a frame has no frame time of its own yet.
        if (looping == 0 && !inFrame) frameNanos = System.nanoTime()
        looping++
    }

    internal fun ran(frameTimeNanos: Long) {
        looping--
        frameNanos = frameTimeNanos
        inFrame = true
    }

    internal fun finished() {
        inFrame = false
    }

    internal fun stopped() {
        looping--
    }
}

/** Runs `frame` on each display frame from the next one, for as long as it returns true. */
internal class NIFrameLoop(
    private val clock: NIFrameClock,
    private val frame: (frameTimeNanos: Long) -> Boolean,
) {
    private var posted = false
    private val callback = Choreographer.FrameCallback { frameTimeNanos ->
        posted = false
        clock.ran(frameTimeNanos)
        if (frame(frameTimeNanos)) post()
        clock.finished()
    }

    fun post() {
        if (posted) return
        posted = true
        clock.started()
        Choreographer.getInstance().postFrameCallback(callback)
    }

    fun cancel() {
        if (!posted) return
        posted = false
        clock.stopped()
        Choreographer.getInstance().removeFrameCallback(callback)
    }
}
