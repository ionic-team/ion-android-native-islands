package io.ionic.libs.ionnativeislandslib

import kotlin.math.hypot

/** A scroll range below this, in CSS px, is rounding, not a scroller. */
internal const val MIN_SCROLL_RANGE = 0.5f

/** A scroller in no sticky box, or where how one moves it is not known. */
private val NOT_STUCK: (NIScrollContainer) -> Pair<Float, Float> = { 0f to 0f }

internal data class NIScrollContainer(
    val id: String,
    val rect: IslandRect,
    val contentWidth: Float,
    val contentHeight: Float,
    val offsetX: Float,
    val offsetY: Float,
    val scrollPath: List<String> = emptyList(),
    val coordinateSpace: NICoordinateSpace = NICoordinateSpace.DOCUMENT,
    val motionPath: List<String> = emptyList(),
    val motionOrigins: List<Pair<Float, Float>> = emptyList(),
    /** How the transforms at and above the scroller draw its content; `rect` is the box it covers. */
    val linear: NIPlaneMap = NIPlaneMap.IDENTITY,
    /** The sticky box the scroller sits in; `rect` is where it sits unstuck. */
    val sticky: NISticky? = null,
) {
    /** How far, in CSS px on the page, its offset moves its content. */
    val drawnOffsetX: Float get() = linear.mapX(offsetX, offsetY)
    val drawnOffsetY: Float get() = linear.mapY(offsetX, offsetY)

    /** How far it scrolls along each axis, in its content's own px. */
    val scrollRangeX: Float get() = contentWidth - rect.width / hypot(linear.a, linear.b)
    val scrollRangeY: Float get() = contentHeight - rect.height / hypot(linear.c, linear.d)
}

internal data class NIScrollOffset(
    val id: String,
    val x: Float,
    val y: Float,
)

internal sealed interface NIScrollOffsetResult {
    data object Applied : NIScrollOffsetResult

    data object Stale : NIScrollOffsetResult

    data object Future : NIScrollOffsetResult

    data class Invalid(val message: String) : NIScrollOffsetResult
}

internal class NIInnerScrollState {
    private var containers = emptyMap<String, NIScrollContainer>()
    private var lastSequence = -1L

    fun replaceTopology(
        values: List<NIScrollContainer>,
        baselineSequence: Long = -1L,
    ) {
        containers = values.associateBy(NIScrollContainer::id)
        if (baselineSequence >= 0L) lastSequence = baselineSequence
    }

    fun clear() {
        containers = emptyMap()
        lastSequence = -1L
    }

    fun container(id: String?): NIScrollContainer? =
        id?.let(containers::get)

    fun scrollableAt(contains: (NIScrollContainer) -> Boolean): NIScrollContainer? =
        containers.values
            .filter {
                (it.scrollRangeX > MIN_SCROLL_RANGE || it.scrollRangeY > MIN_SCROLL_RANGE) &&
                    contains(it)
            }
            .maxByOrNull { it.scrollPath.size }

    /** The scrollers on `path`, each where it shows its content: scrolled, and moved by `stuck`. */
    fun scrollports(path: List<String>, stuck: (NIScrollContainer) -> Pair<Float, Float> = NOT_STUCK): List<NIScrollContainer> =
        path.mapNotNull { scrollport(it, stuck) }

    private fun scrollport(id: String, stuck: (NIScrollContainer) -> Pair<Float, Float>): NIScrollContainer? {
        val container = containers[id] ?: return null
        val (dx, dy) = stuck(container)
        val rect = translate(container.rect, container.scrollPath, stuck)
        return container.copy(rect = rect.copy(x = rect.x + dx, y = rect.y + dy))
    }

    /**
     * Moves the scrollers to `offsets` of report `sequence`, as `follow` carries the offsets on once
     * the report is known to apply.
     */
    fun apply(
        sequence: Long,
        offsets: List<NIScrollOffset>,
        follow: (List<NIScrollOffset>) -> List<NIScrollOffset> = { it },
    ): NIScrollOffsetResult {
        if (sequence <= lastSequence) return NIScrollOffsetResult.Stale
        for (offset in offsets) {
            if (offset.id !in containers) {
                return NIScrollOffsetResult.Invalid(
                    "scroll offsets reference unknown scroll container '${offset.id}'",
                )
            }
            if (!offset.x.isFinite() || !offset.y.isFinite()) {
                return NIScrollOffsetResult.Invalid(
                    "scroll offsets for '${offset.id}' exceed the safe coordinate range",
                )
            }
        }

        val replacements = HashMap<String, NIScrollContainer>()
        for (offset in follow(offsets)) {
            val current = containers[offset.id] ?: continue
            replacements[offset.id] = current.copy(
                offsetX = offset.x,
                offsetY = offset.y,
            )
        }

        if (replacements.isNotEmpty()) {
            containers = containers + replacements
        }
        lastSequence = sequence
        return NIScrollOffsetResult.Applied
    }

    fun step(offsets: List<NIScrollOffset>): Set<String> {
        if (offsets.isEmpty()) return emptySet()
        val replacements = HashMap<String, NIScrollContainer>()
        val changed = HashSet<String>()
        for (offset in offsets) {
            val current = containers[offset.id] ?: continue
            if (!offset.x.isFinite() || !offset.y.isFinite()) continue
            val maxX = maxOf(current.offsetX, current.scrollRangeX, 0f)
            val maxY = maxOf(current.offsetY, current.scrollRangeY, 0f)
            val x = offset.x.coerceIn(minOf(current.offsetX, 0f), maxX)
            val y = offset.y.coerceIn(minOf(current.offsetY, 0f), maxY)
            if (x == current.offsetX && y == current.offsetY) continue
            replacements[offset.id] = current.copy(offsetX = x, offsetY = y)
            changed.add(offset.id)
        }
        if (replacements.isNotEmpty()) {
            containers = containers + replacements
        }
        return changed
    }

    /**
     * `rect`, in the content of the scrollers on `path`, moved back by their offsets and on by how
     * `stuck` says the sticky box each sits in moves it.
     */
    fun translate(
        rect: IslandRect,
        path: List<String>,
        stuck: (NIScrollContainer) -> Pair<Float, Float> = NOT_STUCK,
    ): IslandRect {
        if (path.isEmpty()) return rect
        var offsetX = 0f
        var offsetY = 0f
        for (id in path) {
            val container = containers[id] ?: continue
            val (dx, dy) = stuck(container)
            offsetX += container.drawnOffsetX - dx
            offsetY += container.drawnOffsetY - dy
        }
        return rect.copy(
            x = rect.x - offsetX,
            y = rect.y - offsetY,
        )
    }
}

/**
 * The offsets a report sent against [layoutSeq] may apply to the installed layout; null holds it
 * for a newer layout. A report against an older layout still moves the scrollers both share.
 */
internal fun offsetsForLayout(
    reported: List<NIScrollOffset>,
    layoutSeq: Long,
    installedLayoutSeq: Long,
    known: (String) -> Boolean,
): List<NIScrollOffset>? = when {
    layoutSeq < 0L || layoutSeq == installedLayoutSeq -> reported
    layoutSeq > installedLayoutSeq -> null
    else -> reported.filter { known(it.id) }
}

/** The islands whose box, clips, cutouts or tints move when the scrollers `changedScrollIds` scroll. */
internal fun islandsAffectedByScrollOffsets(
    changedScrollIds: Set<String>,
    components: Map<String, IslandComponent>,
    cutouts: Map<String, List<NIRegion>>,
    tints: Map<String, List<NIRegion>>,
    parentScrollPath: (String) -> List<String>?,
): Set<String> {
    if (changedScrollIds.isEmpty()) return emptySet()
    fun pathDependsOnChangedScroll(path: List<String>): Boolean =
        path.any { id -> id in changedScrollIds || parentScrollPath(id).orEmpty().any(changedScrollIds::contains) }
    fun regionDependsOnChangedScroll(region: NIRegion): Boolean =
        pathDependsOnChangedScroll(region.scrollPath) ||
            region.sticky?.scroller?.let { id ->
                id in changedScrollIds || pathDependsOnChangedScroll(parentScrollPath(id).orEmpty())
            } == true

    return (components.keys + cutouts.keys + tints.keys).filterTo(HashSet()) { id ->
        pathDependsOnChangedScroll(components[id]?.scrollPath.orEmpty()) ||
            components[id]?.clips.orEmpty().any(::regionDependsOnChangedScroll) ||
            cutouts[id].orEmpty().any(::regionDependsOnChangedScroll) ||
            tints[id].orEmpty().any(::regionDependsOnChangedScroll)
    }
}
