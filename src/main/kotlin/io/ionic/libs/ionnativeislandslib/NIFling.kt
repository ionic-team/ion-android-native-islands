package io.ionic.libs.ionnativeislandslib

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln

/**
 * The speed Chromium gives a fling, from the finger positions the page's touch events carry:
 * `ui::VelocityTracker`'s default strategy, a second-degree least-squares fit over the last
 * 100 ms (at most 20 positions, history and resampled ones included), restarted after a 40 ms
 * pause and cleared when the finger lifts 80 ms or more after its last move.
 */
internal class NIFlingVelocity {
    private val times = LongArray(HISTORY)
    private val xs = FloatArray(HISTORY)
    private val ys = FloatArray(HISTORY)
    private var count = 0
    private var newest = -1
    private var lastNanos: Long? = null

    /** A position, screen px, the page saw the finger at, at `nanos`. */
    fun add(nanos: Long, x: Float, y: Float) {
        val last = lastNanos
        if (last != null && nanos - last >= MOVE_STOPPED_NANOS) count = 0
        lastNanos = nanos
        newest = (newest + 1) % HISTORY
        times[newest] = nanos
        xs[newest] = x
        ys[newest] = y
        count = minOf(count + 1, HISTORY)
    }

    /** The finger lifted at `nanos`. */
    fun lift(nanos: Long) {
        val last = lastNanos ?: return
        if (nanos - last >= UP_STOPPED_NANOS) count = 0
    }

    /** Screen px per second along x and y at the newest position; zero without two positions. */
    fun velocity(): Pair<Float, Float> {
        if (count == 0) return 0f to 0f
        val newestNanos = times[newest]
        val t = DoubleArray(count)
        val x = DoubleArray(count)
        val y = DoubleArray(count)
        var m = 0
        while (m < count) {
            val i = (newest - m + HISTORY) % HISTORY
            if (newestNanos - times[i] > HORIZON_NANOS) break
            t[m] = (times[i] - newestNanos) / 1e9
            x[m] = xs[i].toDouble()
            y[m] = ys[i].toDouble()
            m++
        }
        if (m < 2) return 0f to 0f
        val degree = minOf(2, m - 1)
        return slope(t, x, m, degree).toFloat() to slope(t, y, m, degree).toFloat()
    }

    private companion object {
        const val HISTORY = 20
        const val HORIZON_NANOS = 100_000_000L
        const val MOVE_STOPPED_NANOS = 40_000_000L
        const val UP_STOPPED_NANOS = 80_000_000L

        /** The first-order coefficient of a least-squares polynomial of `degree` through (t, v). */
        fun slope(t: DoubleArray, v: DoubleArray, m: Int, degree: Int): Double {
            val n = degree + 1
            val a = Array(n) { i -> DoubleArray(n) { j -> (0 until m).sumOf { k -> pow(t[k], i + j) } } }
            val b = DoubleArray(n) { i -> (0 until m).sumOf { k -> v[k] * pow(t[k], i) } }
            for (c in 0 until n) {
                val pivot = (c until n).maxBy { abs(a[it][c]) }
                a[c] = a[pivot].also { a[pivot] = a[c] }
                b[c] = b[pivot].also { b[pivot] = b[c] }
                if (a[c][c] == 0.0) return 0.0
                for (r in 0 until n) {
                    if (r == c) continue
                    val f = a[r][c] / a[c][c]
                    for (j in 0 until n) a[r][j] -= f * a[c][j]
                    b[r] -= f * b[c]
                }
            }
            return b[1] / a[1][1]
        }

        fun pow(value: Double, power: Int): Double {
            var result = 1.0
            repeat(power) { result *= value }
            return result
        }
    }
}

/**
 * Chromium's touchscreen fling curve on Android, `ui::MobileScroller` (a port of
 * `android.widget.Scroller`'s spline) with its default friction, in DIPs: where a fling started
 * at `vx`, `vy` DIPs per second has gone `seconds` after it started, and whether it still runs.
 */
internal class NIFlingCurve(private val vx: Float, private val vy: Float) {
    private val speed = hypot(vx, vy)
    private val durationSeconds: Double
    private val distance: Double

    init {
        if (speed == 0f) {
            durationSeconds = 0.0
            distance = 0.0
        } else {
            val l = ln(INFLEXION * speed / (FRICTION * TUNING))
            durationSeconds = exp(l / (DECELERATION_RATE - 1.0))
            distance = FRICTION * TUNING * exp(DECELERATION_RATE / (DECELERATION_RATE - 1.0) * l)
        }
    }

    /** The displacement along x and y, DIPs, `seconds` into the fling; null once it has ended. */
    fun at(seconds: Double): Pair<Float, Float>? {
        if (seconds <= 0.0) return 0f to 0f
        if (seconds >= durationSeconds) return null
        val u = (seconds / durationSeconds).toFloat()
        val index = floor(SAMPLES * u).toInt()
        val coefficient = if (index < SAMPLES) {
            val low = index / SAMPLES.toFloat()
            val high = (index + 1) / SAMPLES.toFloat()
            val velocity = (SPLINE[index + 1] - SPLINE[index]) / (high - low)
            SPLINE[index] + (u - low) * velocity
        } else {
            1f
        }
        val along = (distance * coefficient).toFloat()
        val dx = along * vx / speed
        val dy = along * vy / speed
        val toEndX = distance.toFloat() * vx / speed - dx
        val toEndY = distance.toFloat() * vy / speed - dy
        // Within END_PX of where it stops on both axes, Chromium ends it there.
        if (abs(toEndX) < END_PX && abs(toEndY) < END_PX) return null
        return dx to dy
    }

    private companion object {
        const val FRICTION = 0.015
        const val INFLEXION = 0.35
        const val DECELERATION_RATE = 2.3582018 // ln(0.78) / ln(0.9)

        /** Earth's gravity in DIPs per second squared (160 DIPs per inch), times Chromium's 0.84. */
        const val TUNING = 9.80665 * 39.37 * 160.0 * 0.84
        const val END_PX = 0.1f
        const val SAMPLES = 100

        /** Android's fling spline: the distance covered at each hundredth of the duration. */
        val SPLINE: FloatArray = run {
            val startTension = 0.5f
            val p1 = startTension * INFLEXION.toFloat()
            val p2 = 1f - (1f - INFLEXION.toFloat())
            val position = FloatArray(SAMPLES + 1)
            var xMin = 0f
            for (i in 0 until SAMPLES) {
                val alpha = i / SAMPLES.toFloat()
                var xMax = 1f
                var x: Float
                var coef: Float
                while (true) {
                    x = xMin + (xMax - xMin) / 2f
                    coef = 3f * x * (1f - x)
                    val tx = coef * ((1f - x) * p1 + x * p2) + x * x * x
                    if (abs(tx - alpha) < 1e-5f) break
                    if (tx > alpha) xMax = x else xMin = x
                }
                position[i] = coef * ((1f - x) * startTension + x) + x * x * x
            }
            position[SAMPLES] = 1f
            position
        }
    }
}

/**
 * A fling of one inner scroller along one axis, replayed frame by frame as Chromium's
 * `FlingController` runs it: from the offset the finger left the scroller at, on the curve
 * ([NIFlingCurve]) timed from the last scroll the finger made, or from one frame before the first
 * frame when that comes two frames or more after it; a frame that moves 0.1 DIPs or less moves
 * nothing, and the last frame, as the curve ends, moves nothing either. The offset stays within
 * the scroll range. Page samples check it like a drag ([NIDrivenOffsets]).
 */
internal class NIFlingModel(
    val scrollerId: String,
    val vertical: Boolean,
    /** The scroller's offset as the finger lifted, CSS px. */
    lift: Float,
    /** How far it scrolls, CSS px. */
    private val end: Float,
    /** CSS px per DIP. */
    private val cssPerDip: Float,
    /** The finger's speed as it lifted, DIPs per second along the scroller's axis and across it. */
    along: Float,
    across: Float,
    /** When Chromium saw the finger's last scroll. */
    lastScrollNanos: Long,
    liftAtMs: Double,
) {
    private val curve = NIFlingCurve(along, across)
    private var startNanos = lastScrollNanos
    private var lastProgressNanos: Long? = null
    private var curveAlong = 0f
    private var curveAcross = 0f
    private var active = along != 0f || across != 0f
    private val driven = NIDrivenOffsets(liftAtMs, lift)

    /** The offset the fling has moved the scroller to, CSS px. */
    var offset = lift
        private set

    /** Whether the fling still moves the scroller. */
    val running: Boolean get() = active

    /** Steps the fling to the frame at `frameNanos` (page time `atMs`); returns the scroller's offset. */
    fun advance(frameNanos: Long, atMs: Double?): Float {
        if (!active) return offset
        val last = lastProgressNanos
        if (last == null && frameNanos >= startNanos + FIRST_PROGRESS_NANOS) startNanos = frameNanos - FRAME_NANOS
        if ((last != null && frameNanos < last) || frameNanos <= startNanos) return offset
        val at = curve.at((frameNanos - startNanos) / 1e9)
        if (at == null) {
            active = false
            return offset
        }
        val delta = at.first - curveAlong
        val deltaAcross = at.second - curveAcross
        curveAlong = at.first
        curveAcross = at.second
        if (abs(delta) > MIN_DELTA_DIP || abs(deltaAcross) > MIN_DELTA_DIP) {
            // A finger moving up or left scrolls forward.
            offset = (offset - delta * cssPerDip).coerceIn(0f, end)
            lastProgressNanos = frameNanos
            if (atMs != null) driven.add(atMs, offset)
        }
        if ((offset <= 0f && delta > 0f) || (offset >= end && delta < 0f)) active = false
        return offset
    }

    /** Whether the page seeing the scroller at `seen` in its frame at `atMs` fits the replay. */
    fun check(seen: Float, atMs: Double): Boolean = driven.fits(seen, atMs)

    /** Stops the fling where it is: another finger came down. */
    fun stop() {
        active = false
    }

    private companion object {
        /** Chromium's `kFrameDelta`, one 60 Hz frame whatever the display's rate. */
        const val FRAME_NANOS = 1_000_000_000L / 60
        const val FIRST_PROGRESS_NANOS = 2 * 1_000_000_000L / 60
        const val MIN_DELTA_DIP = 0.1f
    }
}

/**
 * The offsets something placed a scroller at, by page time, and whether a page sample fits them:
 * within [TOLERANCE_CSS] of an offset held from [SAMPLE_BEHIND_MS] before the sample's frame to
 * [SAMPLE_AHEAD_MS] after it. Offsets older than [HISTORY_MS] are dropped.
 */
internal class NIDrivenOffsets(atMs: Double, offset: Float) {
    private val driven = ArrayList<Pair<Double, Float>>().apply { add(atMs to offset) }

    val last: Float get() = driven.last().second

    fun add(atMs: Double, offset: Float) {
        while (driven.size > 1 && atMs - driven[1].first > HISTORY_MS) driven.removeAt(0)
        driven.add(atMs to offset)
    }

    fun fits(seen: Float, atMs: Double): Boolean {
        val from = atMs - SAMPLE_BEHIND_MS
        val to = atMs + SAMPLE_AHEAD_MS
        var low = Float.POSITIVE_INFINITY
        var high = Float.NEGATIVE_INFINITY
        for (i in driven.indices) {
            val (at, value) = driven[i]
            val next = driven.getOrNull(i + 1)
            // The offset held from this point to the next one.
            if (at > to || (next != null && next.first < from)) continue
            low = minOf(low, value)
            high = maxOf(high, value)
        }
        return low > high || seen in (low - TOLERANCE_CSS)..(high + TOLERANCE_CSS)
    }

    private companion object {
        const val TOLERANCE_CSS = 2f

        /** The page's frame shows input up to about a frame before it, and two when it runs late. */
        const val SAMPLE_BEHIND_MS = 34.0

        /** Chromium resamples and may predict touch input a few ms past the event. */
        const val SAMPLE_AHEAD_MS = 8.0
        const val HISTORY_MS = 250.0
    }
}
