package io.ionic.libs.ionnativeislandslib

/**
 * Carries each inner scroller on from the page's latest offset sample to the current frame, and
 * steps it on every frame while it moves; see [followScrollOffsets].
 */
internal class NIScrollFollow(
    private val pageClock: NIPageClock,
    frameClock: NIFrameClock,
    /** Moves the islands to the scrollers' offsets for this frame. */
    private val step: (List<NIScrollOffset>) -> Unit,
) {
    private val motions = HashMap<String, NIScrollMotion>()
    private var ends = emptyMap<String, Pair<Float, Float>>()
    private val frames = NIFrameLoop(frameClock) { frameTimeNanos ->
        val now = pageClock.pageTime(frameTimeNanos) ?: return@NIFrameLoop false
        val moving = motions.filterValues { projects(it, now) }.keys
        if (moving.isEmpty()) return@NIFrameLoop false
        step(projectScrollOffsets(now, motions, ends, moving))
        motions.values.any { it.moving }
    }

    /**
     * The layout's scrollers, each one still moving at the offset it was laid out at carried on to
     * now; the others restart their follow from the layout's offset unless `holding` a newer report.
     */
    fun layout(layout: NILayout, holding: Boolean): List<NIScrollContainer> {
        val sentAt = layout.sentAt
        ends = layout.scrollContainers.associate { sc ->
            sc.id to Pair(
                sc.scrollRangeX.coerceAtLeast(0f),
                sc.scrollRangeY.coerceAtLeast(0f),
            )
        }
        val now = pageClock.pageTime(System.nanoTime())
        val followed = layout.scrollContainers.map { sc ->
            val motion = motions[sc.id]
            if (now != null && motion != null && motion.moving && motion.last.x == sc.offsetX && motion.last.y == sc.offsetY) {
                val projected = projectScrollOffsets(now, motions, ends, listOf(sc.id)).single()
                sc.copy(offsetX = projected.x, offsetY = projected.y)
            } else {
                if (!holding) {
                    val seenAt = sentAt ?: motion?.last?.atMs ?: 0.0
                    motions[sc.id] = NIScrollMotion(listOf(NIScrollSeen(seenAt, sc.offsetX, sc.offsetY)))
                }
                sc
            }
        }
        if (!holding) motions.keys.retainAll(layout.scrollContainers.mapTo(HashSet()) { it.id })
        return followed
    }

    /** `report`'s offsets, as applied, carried on to `nowNanos`, stepped on from the next frame while they move. */
    fun offsets(
        report: NIOffsetReport,
        nowNanos: Long,
        finger: (scrollerId: String) -> Pair<Float, Float>?,
    ): List<NIScrollOffset> {
        val followed = followScrollOffsets(
            report.offsets,
            report.sentAt,
            report.settled,
            pageClock.pageTime(nowNanos),
            motions,
            ends,
            finger,
        )
        if (motions.values.any { it.moving }) frames.post()
        return followed
    }

    /** Where the samples put scroller `id` at `nowNanos`; null when none has arrived. */
    fun projected(id: String, nowNanos: Long): NIScrollOffset? {
        val now = pageClock.pageTime(nowNanos) ?: return null
        return projectScrollOffsets(now, motions, ends, listOf(id)).firstOrNull()
    }

    /** Whether the samples still carry scroller `id` on at `nowNanos`. */
    fun moving(id: String, nowNanos: Long): Boolean {
        val now = pageClock.pageTime(nowNanos) ?: return false
        return motions[id]?.let { projects(it, now) } == true
    }

    fun clear() {
        motions.clear()
        frames.cancel()
    }
}
