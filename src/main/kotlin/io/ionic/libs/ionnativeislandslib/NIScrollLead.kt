package io.ionic.libs.ionnativeislandslib

internal class NIScrollSample(
    val ms: Double,
    val x: Float,
    val y: Float,
    val ledX: Float = x,
    val ledY: Float = y,
    val settled: Boolean = false,
    val prevMs: Double = ms,
    val prevX: Float = x,
    val prevY: Float = y,
    val vx: Float = 0f,
    val vy: Float = 0f,
)

internal class NIScrollVelocity(
    val sampleX: Float,
    val sampleY: Float,
    val ledX: Float,
    val ledY: Float,
    val vx: Float,
    val vy: Float,
    val maxExtraMs: Double,
    var firstFrameTimeNanos: Long = 0L,
)

internal fun leadScrollOffsets(
    offsets: List<NIScrollOffset>,
    sentAt: Double?,
    settled: Boolean,
    periodMs: Double,
    previous: MutableMap<String, NIScrollSample>,
    velocities: MutableMap<String, NIScrollVelocity>? = null,
): List<NIScrollOffset> = offsets.map { sample ->
    val before = previous[sample.id]
    if (
        !settled &&
        before != null &&
        sentAt != null &&
        sentAt >= before.ms &&
        (sentAt == before.ms || (periodMs > 0.0 && sentAt - before.ms < periodMs * 0.5)) &&
        sample.x == before.x &&
        sample.y == before.y
    ) {
        return@map sample.copy(x = before.ledX, y = before.ledY)
    }
    val rawDt = if (before != null && sentAt != null) sentAt - before.ms else 0.0
    val rawDx = if (before != null) sample.x - before.x else 0f
    val rawDy = if (before != null) sample.y - before.y else 0f
    val startingFromRest =
        !settled &&
            before != null &&
            ((before.settled && rawDt > MAX_LEAD_GAP_MS) || rawDt > MAX_STALL_CONTINUATION_MS) &&
            periodMs > 0.0 &&
            (rawDx != 0f || rawDy != 0f) &&
            kotlin.math.abs(rawDx) <= MAX_INITIAL_STEP_PX &&
            kotlin.math.abs(rawDy) <= MAX_INITIAL_STEP_PX
    val continuingAfterStall =
        !settled &&
            before != null &&
            rawDt > MAX_LEAD_GAP_MS &&
            rawDt <= MAX_STALL_CONTINUATION_MS &&
            (before.vx != 0f || before.vy != 0f) &&
            kotlin.math.abs(rawDx) <= MAX_STALL_STEP_PX &&
            kotlin.math.abs(rawDy) <= MAX_STALL_STEP_PX
    if (
        settled ||
        before == null ||
        rawDt <= 0.0 ||
        (rawDt > MAX_LEAD_GAP_MS && !startingFromRest && !continuingAfterStall)
    ) {
        if (sentAt != null) {
            previous[sample.id] = NIScrollSample(
                ms = sentAt,
                x = sample.x,
                y = sample.y,
                settled = settled,
                prevMs = before?.ms ?: sentAt,
                prevX = before?.x ?: sample.x,
                prevY = before?.y ?: sample.y,
            )
        }
        velocities?.remove(sample.id)
        sample
    } else {
        val useTwoSampleWindow =
            !startingFromRest &&
                sentAt != null &&
                rawDt < periodMs * 1.2 &&
                before.prevMs < before.ms &&
                sentAt - before.prevMs <= MAX_STALL_CONTINUATION_MS
        val windowDt = when {
            startingFromRest -> periodMs * INITIAL_STEP_PERIODS
            useTwoSampleWindow && sentAt != null -> sentAt - before.prevMs
            else -> rawDt
        }
        val windowDx = if (useTwoSampleWindow) sample.x - before.prevX else rawDx
        val windowDy = if (useTwoSampleWindow) sample.y - before.prevY else rawDy
        val effectiveDt = maxOf(windowDt, periodMs / MAX_LEAD_PERIODS)
        var vx = (windowDx / effectiveDt).toFloat()
        var vy = (windowDy / effectiveDt).toFloat()
        if (!startingFromRest && rawDt < periodMs * 0.9) {
            if (before.vx * vx > 0f) vx = 0.5f * before.vx + 0.5f * vx
            if (before.vy * vy > 0f) vy = 0.5f * before.vy + 0.5f * vy
        }
        val leadMs = periodMs.toFloat()
        val ledX = (sample.x + vx * leadMs).coerceAtLeast(minOf(sample.x, 0f))
        val ledY = (sample.y + vy * leadMs).coerceAtLeast(minOf(sample.y, 0f))
        if (sentAt != null) {
            previous[sample.id] = NIScrollSample(
                ms = sentAt,
                x = sample.x,
                y = sample.y,
                ledX = ledX,
                ledY = ledY,
                settled = false,
                prevMs = before.ms,
                prevX = before.x,
                prevY = before.y,
                vx = vx,
                vy = vy,
            )
        }
        if (velocities != null) {
            if ((rawDx == 0f && rawDy == 0f) || periodMs <= 0.0) {
                velocities.remove(sample.id)
            } else {
                velocities[sample.id] = NIScrollVelocity(
                    sampleX = sample.x,
                    sampleY = sample.y,
                    ledX = ledX,
                    ledY = ledY,
                    vx = vx,
                    vy = vy,
                    maxExtraMs = maxOf(windowDt, periodMs * MIN_EXTRA_LEAD_PERIODS).coerceAtMost(MAX_EXTRA_LEAD_MS),
                )
            }
        }
        sample.copy(x = ledX, y = ledY)
    }
}

internal fun stepScrollOffsets(
    frameTimeNanos: Long,
    velocities: MutableMap<String, NIScrollVelocity>,
): List<NIScrollOffset> {
    if (velocities.isEmpty()) return emptyList()
    val stepped = ArrayList<NIScrollOffset>(velocities.size)
    val iterator = velocities.entries.iterator()
    while (iterator.hasNext()) {
        val (id, v) = iterator.next()
        if (v.firstFrameTimeNanos == 0L) {
            v.firstFrameTimeNanos = frameTimeNanos
            continue
        }
        val elapsedMs = (frameTimeNanos - v.firstFrameTimeNanos) / 1_000_000.0
        if (elapsedMs <= 0.0) continue
        val extraMs = elapsedMs.coerceAtMost(v.maxExtraMs).toFloat()
        val nextX = (v.ledX + v.vx * extraMs).coerceAtLeast(minOf(v.sampleX, 0f))
        val nextY = (v.ledY + v.vy * extraMs).coerceAtLeast(minOf(v.sampleY, 0f))
        stepped.add(NIScrollOffset(id = id, x = nextX, y = nextY))
        if (elapsedMs >= v.maxExtraMs) {
            iterator.remove()
        }
    }
    return stepped
}

private const val MAX_LEAD_GAP_MS = 50.0
private const val MAX_STALL_CONTINUATION_MS = 90.0
private const val MAX_LEAD_PERIODS = 1.0
private const val INITIAL_STEP_PERIODS = 1.9
private const val MAX_INITIAL_STEP_PX = 240f
private const val MAX_STALL_STEP_PX = 280f
private const val MIN_EXTRA_LEAD_PERIODS = 2.0
private const val MAX_EXTRA_LEAD_MS = 22.0
