package io.ionic.libs.ionnativeislandslib

/** A scroller offset the page saw at page time `atMs`. */
internal class NIScrollSeen(val atMs: Double, val x: Float, val y: Float)

/** A scroller's recent offsets, newest last, and its speed over them, in px per ms. */
internal class NIScrollMotion(
    val seen: List<NIScrollSeen>,
    val vx: Float = 0f,
    val vy: Float = 0f,
) {
    val last: NIScrollSeen get() = seen.last()
    val moving: Boolean get() = vx != 0f || vy != 0f
}

/**
 * Records offsets the page saw at `atMs` and returns each carried on to `nowMs` at its scroller's
 * speed over its recent samples. A settled sample, or one after a long gap, stands still. A
 * scroller that starts to move takes the speed `finger` drives it at, where it moved that way.
 */
internal fun followScrollOffsets(
    offsets: List<NIScrollOffset>,
    atMs: Double?,
    settled: Boolean,
    nowMs: Double?,
    motions: MutableMap<String, NIScrollMotion>,
    ends: Map<String, Pair<Float, Float>>,
    finger: (String) -> Pair<Float, Float>? = { null },
): List<NIScrollOffset> {
    if (atMs == null) {
        offsets.forEach { motions.remove(it.id) }
        return offsets
    }
    for (offset in offsets) {
        val now = NIScrollSeen(atMs, offset.x, offset.y)
        val before = motions[offset.id]
        val gap = before?.let { atMs - it.last.atMs }
        val starting = before != null && !before.moving && (offset.x != before.last.x || offset.y != before.last.y)
        val driven = if (starting && !settled) finger(offset.id) else null
        motions[offset.id] = if (settled || gap == null || gap < 0.0) {
            NIScrollMotion(listOf(now))
        } else if (driven != null) {
            val from = before.last
            NIScrollMotion(
                listOf(now),
                driven.first.takeIf { (offset.x - from.x) * it > 0f } ?: 0f,
                driven.second.takeIf { (offset.y - from.y) * it > 0f } ?: 0f,
            )
        } else if (gap > MAX_SAMPLE_GAP_MS) {
            NIScrollMotion(listOf(now))
        } else {
            val seen = before.seen.filter { atMs - it.atMs <= VELOCITY_WINDOW_MS && it.atMs < atMs } + now
            val first = seen.first()
            val span = atMs - first.atMs
            if (span <= 0.0) {
                NIScrollMotion(seen, before.vx, before.vy)
            } else {
                NIScrollMotion(seen, ((now.x - first.x) / span).toFloat(), ((now.y - first.y) / span).toFloat())
            }
        }
    }
    return if (nowMs == null) offsets else projectScrollOffsets(nowMs, motions, ends, offsets.map { it.id })
}

/** Where the scrollers `ids` are at page time `nowMs`, kept within their scroll range. */
internal fun projectScrollOffsets(
    nowMs: Double,
    motions: Map<String, NIScrollMotion>,
    ends: Map<String, Pair<Float, Float>>,
    ids: Collection<String>,
): List<NIScrollOffset> = ids.mapNotNull { id ->
    val motion = motions[id] ?: return@mapNotNull null
    val last = motion.last
    val age = (nowMs - last.atMs).coerceIn(0.0, MAX_PROJECTION_MS).toFloat()
    val end = ends[id]
    NIScrollOffset(
        id,
        project(last.x, motion.vx, age, end?.first),
        project(last.y, motion.vy, age, end?.second),
    )
}

/** Whether `motion` still moves at page time `nowMs`. */
internal fun projects(motion: NIScrollMotion, nowMs: Double): Boolean =
    motion.moving && nowMs - motion.last.atMs <= MAX_PROJECTION_MS

private fun project(offset: Float, velocity: Float, age: Float, end: Float?): Float =
    (offset + velocity * age).coerceIn(minOf(offset, 0f), maxOf(offset, end ?: Float.MAX_VALUE))

/** A sample this long after the one before starts a new movement rather than continuing its speed. */
private const val MAX_SAMPLE_GAP_MS = 100.0
private const val VELOCITY_WINDOW_MS = 50.0

/** About four 60 Hz frames: a scroller is not carried further past a sample the page has not followed. */
private const val MAX_PROJECTION_MS = 66.0
