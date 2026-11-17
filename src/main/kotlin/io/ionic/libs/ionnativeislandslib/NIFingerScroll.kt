package io.ionic.libs.ionnativeislandslib

import android.content.Context
import android.os.Build
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.abs

/** `px` from a `ViewConfiguration` as Chromium keeps it (`gfx::ViewConfiguration`): whole DIPs. */
internal fun chromiumDips(px: Int, density: Float): Float = (px / density).toInt().toFloat()

/**
 * Places an inner scroller's islands from the finger while it drags the scroller ([NIDragModel]),
 * then from a replay of the fling Chromium starts as it lifts ([NIFlingModel]), instead of from the
 * page's offset samples, which trail by a frame or more. Every sample checks the drive; one that
 * disagrees, or the page settling, hands the islands back to the samples over [HANDOFF_NANOS].
 */
internal class NIFingerScroll(
    context: Context,
    private val clock: NIFrameClock,
    private val samples: NIScrollFollow,
    private val pageTime: (nanos: Long) -> Double?,
    /** Screen px per CSS px now; null without a page. */
    private val cssScale: () -> Float?,
    private val scroller: (id: String) -> NIScrollContainer?,
    /** Places the islands of `offset`'s scroller at [shown] of it. */
    private val place: (offset: NIScrollOffset) -> Unit,
) {
    private sealed interface Phase

    private object Idle : Phase

    private class Dragging(val drag: NIDragModel) : Phase {
        val velocity = NIFlingVelocity()

        /** When Chromium saw the finger's last scroll: the oldest time in the last event that moved it. */
        var lastScrollNanos = 0L
    }

    /** `held`: a finger came down on the fling and stopped it; the islands hold until it lifts. */
    private class Flinging(val fling: NIFlingModel, var busyNanos: Long, var held: Boolean = false) : Phase

    private class HandingOff(val scrollerId: String, val dx: Float, val dy: Float, val startNanos: Long) : Phase

    private var phase: Phase = Idle

    private val density = context.resources.displayMetrics.density

    // Chromium reads these from the application's configuration.
    private val chromium = ViewConfiguration.get(context.applicationContext)
    private val chromiumDensity = context.applicationContext.resources.displayMetrics.density
    private val slop = chromiumDips(chromium.scaledTouchSlop, chromiumDensity) * density
    private val minFlingDips = chromiumDips(chromium.scaledMinimumFlingVelocity, chromiumDensity)
    private val maxFlingDips = chromiumDips(chromium.scaledMaximumFlingVelocity, chromiumDensity)

    private val frames = NIFrameLoop(clock) { frameNanos ->
        when (val current = phase) {
            is Flinging -> stepFling(current, frameNanos)
            is HandingOff -> stepHandoff(current, frameNanos)
            else -> {}
        }
        phase is Flinging || phase is HandingOff
    }

    /** The scroller a finger drives, flings or hands back; null when none. */
    private val scrollerId: String?
        get() = when (val current = phase) {
            is Dragging -> current.drag.scrollerId
            is Flinging -> current.fling.scrollerId
            is HandingOff -> current.scrollerId
            Idle -> null
        }

    /** Follows an event the page gets; `scrollerAt` names the inner scroller under a point. */
    fun touch(event: MotionEvent, scrollerAt: (x: Float, y: Float) -> String?) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                when (val current = phase) {
                    // Chromium cancels its fling where it last stepped it; the islands hold there.
                    is Flinging -> {
                        current.fling.stop()
                        current.held = true
                    }
                    is Dragging -> handOff(current)
                    Idle -> phase = startDrag(event, scrollerAt(event.x, event.y)) ?: Idle
                    is HandingOff -> {}
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val current = phase as? Dragging ?: return
                for (h in 0 until event.historySize) {
                    current.velocity.add(historicalNanos(event, h), event.getHistoricalX(h), event.getHistoricalY(h))
                }
                current.velocity.add(eventNanos(event), event.x, event.y)
                val atMs = pageTime(eventNanos(event)) ?: return
                val driven = current.drag.move(event.x, event.y, atMs)
                if (current.drag.started) {
                    current.lastScrollNanos = if (event.historySize > 0) historicalNanos(event, 0) else eventNanos(event)
                }
                if (driven != null) placeStored(current.drag.scrollerId)
            }
            MotionEvent.ACTION_UP -> when (val current = phase) {
                is Dragging -> if (current.drag.driving) startFling(current, event) else handOff(current)
                is Flinging -> current.held = false
                else -> {}
            }
            MotionEvent.ACTION_CANCEL -> when (val current = phase) {
                is Dragging -> handOff(current)
                is Flinging -> current.held = false
                else -> {}
            }
            MotionEvent.ACTION_POINTER_DOWN -> (phase as? Dragging)?.let(::handOff)
        }
    }

    /** Checks the drive against `report`'s sample of its scroller; one that disagrees hands it back. */
    fun check(report: NIOffsetReport) {
        when (val current = phase) {
            is Dragging -> {
                val drag = current.drag
                val atMs = report.sentAt
                if (!drag.started || report.settled || atMs == null) return
                val seen = report.offsets.firstOrNull { it.id == drag.scrollerId } ?: return
                val wasDriving = drag.driving
                if (drag.check(along(seen, drag.vertical), atMs)) {
                    if (!wasDriving && drag.driving) NITrace.fingerDrag { "drive ${drag.scrollerId} to ${drag.offset}" }
                    return
                }
                NITrace.fingerDrag { "fallback ${drag.scrollerId} seen ${along(seen, drag.vertical)} driven ${drag.offset}" }
                handOff(current)
            }
            is Flinging -> {
                val fling = current.fling
                val seen = report.offsets.firstOrNull { it.id == fling.scrollerId } ?: return
                val atMs = report.sentAt
                if (!report.settled && (atMs == null || fling.check(along(seen, fling.vertical), atMs))) return
                NITrace.fingerDrag {
                    "fling ${if (report.settled) "settled" else "fallback"} ${fling.scrollerId} seen ${along(seen, fling.vertical)} replayed ${fling.offset}"
                }
                handOff(fling.scrollerId)
            }
            else -> {}
        }
    }

    /** `offset` as the islands show it: where the finger or the fling put it, or on its way back to it. */
    fun shown(offset: NIScrollOffset): NIScrollOffset =
        when (val current = phase) {
            is Dragging -> current.drag.takeIf { it.driving && it.scrollerId == offset.id }
                ?.let { withAlong(offset, it.vertical, it.offset) } ?: offset
            is Flinging -> current.fling.takeIf { it.scrollerId == offset.id }
                ?.let { withAlong(offset, it.vertical, it.offset) } ?: offset
            is HandingOff -> {
                val left = 1f - (clock.now() - current.startNanos).toFloat() / HANDOFF_NANOS
                if (current.scrollerId != offset.id || left <= 0f) {
                    offset
                } else {
                    offset.copy(x = offset.x + current.dx * left, y = offset.y + current.dy * left)
                }
            }
            Idle -> offset
        }

    /** After a new layout: the scroller's offset as shown, or null, letting go, when it left the layout. */
    fun laidOut(): NIScrollOffset? {
        val id = scrollerId ?: return null
        val laid = scroller(id)
        if (laid == null) {
            stop()
            return null
        }
        return shown(NIScrollOffset(laid.id, laid.offsetX, laid.offsetY))
    }

    /** Lets go of the scroller at once: it left the layout, or the page did. */
    fun stop() {
        phase = Idle
        frames.cancel()
    }

    private fun startDrag(event: MotionEvent, scrollerId: String?): Dragging? {
        val scroller = scrollerId?.let(scroller) ?: return null
        val scale = cssScale() ?: return null
        val atMs = pageTime(eventNanos(event)) ?: return null
        val vertical = scroller.scrollRangeY > MIN_SCROLL_RANGE
        if (vertical == scroller.scrollRangeX > MIN_SCROLL_RANGE || scroller.linear != NIPlaneMap.IDENTITY) return null
        if (samples.moving(scroller.id, clock.now())) return null
        return Dragging(
            NIDragModel(
                scrollerId = scroller.id,
                vertical = vertical,
                downX = event.x,
                downY = event.y,
                base = if (vertical) scroller.offsetY else scroller.offsetX,
                end = if (vertical) scroller.scrollRangeY else scroller.scrollRangeX,
                scale = scale,
                slop = slop,
                downAtMs = atMs,
            ),
        ).also { it.velocity.add(eventNanos(event), event.x, event.y) }
    }

    private fun startFling(current: Dragging, event: MotionEvent) {
        val drag = current.drag
        val scroller = scroller(drag.scrollerId)
        val scale = cssScale()
        val atMs = pageTime(eventNanos(event))
        if (scroller == null || scale == null || atMs == null) return handOff(current)
        current.velocity.lift(eventNanos(event))
        val (vx, vy) = current.velocity.velocity()
        var along = ((if (drag.vertical) vy else vx) / density).coerceIn(-maxFlingDips, maxFlingDips)
        var across = ((if (drag.vertical) vx else vy) / density).coerceIn(-maxFlingDips, maxFlingDips)
        if (abs(along) <= minFlingDips && abs(across) <= minFlingDips) {
            along = 0f
            across = 0f
        }
        val fling = NIFlingModel(
            scrollerId = drag.scrollerId,
            vertical = drag.vertical,
            lift = drag.offset,
            end = if (drag.vertical) scroller.scrollRangeY else scroller.scrollRangeX,
            cssPerDip = density / scale,
            along = along,
            across = across,
            lastScrollNanos = current.lastScrollNanos,
            liftAtMs = atMs,
        )
        NITrace.fingerDrag { "fling ${drag.scrollerId} from ${drag.offset} at $along, $across dip/s" }
        phase = Flinging(fling, clock.now())
        frames.post()
    }

    private fun stepFling(current: Flinging, frameNanos: Long) {
        val fling = current.fling
        fling.advance(frameNanos, pageTime(frameNanos))
        placeStored(fling.scrollerId)
        if (fling.running || current.held) {
            current.busyNanos = frameNanos
        } else if (frameNanos - current.busyNanos > HOLD_NANOS) {
            // The page never reported the scroller at rest where the fling stopped.
            NITrace.fingerDrag { "fling unsettled ${fling.scrollerId}" }
            handOff(fling.scrollerId)
        }
    }

    private fun stepHandoff(current: HandingOff, frameNanos: Long) {
        val projected = samples.projected(current.scrollerId, frameNanos)
        if (frameNanos - current.startNanos >= HANDOFF_NANOS || projected == null) phase = Idle
        projected?.let(place)
    }

    private fun handOff(current: Dragging) {
        val drove = current.drag.driving
        current.drag.stop()
        if (drove) handOff(current.drag.scrollerId) else phase = Idle
    }

    /** Closes the gap from where the islands show scroller `id` to the samples over [HANDOFF_NANOS]. */
    private fun handOff(id: String) {
        val now = clock.now()
        val shown = scroller(id)
        val projected = samples.projected(id, now)
        if (shown == null || projected == null) {
            stop()
            return
        }
        NITrace.fingerDrag { "handoff $id gap ${shown.offsetX - projected.x}, ${shown.offsetY - projected.y}" }
        phase = HandingOff(id, shown.offsetX - projected.x, shown.offsetY - projected.y, now)
        frames.post()
    }

    private fun placeStored(id: String) {
        scroller(id)?.let { place(NIScrollOffset(it.id, it.offsetX, it.offsetY)) }
    }

    private companion object {
        const val HANDOFF_NANOS = 100_000_000L

        /** How long the islands hold where a fling stopped for the page to report the scroller at rest. */
        const val HOLD_NANOS = 250_000_000L

        fun along(offset: NIScrollOffset, vertical: Boolean): Float = if (vertical) offset.y else offset.x

        fun withAlong(offset: NIScrollOffset, vertical: Boolean, value: Float): NIScrollOffset =
            if (vertical) offset.copy(y = value) else offset.copy(x = value)

        fun eventNanos(event: MotionEvent): Long =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) event.eventTimeNanos else event.eventTime * 1_000_000L

        fun historicalNanos(event: MotionEvent, position: Int): Long =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                event.getHistoricalEventTimeNanos(position)
            } else {
                event.getHistoricalEventTime(position) * 1_000_000L
            }
    }
}
