package io.ionic.libs.ionnativeislandslib

internal data class NIScrollContainer(
    val id: String,
    val rect: IslandRect,
    val contentWidth: Float,
    val contentHeight: Float,
    val offsetX: Float,
    val offsetY: Float,
    val scrollPath: List<String> = emptyList(),
    val viewportFixed: Boolean = false,
    val coordinateSpace: NICoordinateSpace = NICoordinateSpace.DOCUMENT,
    val motionPath: List<String> = emptyList(),
)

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
    val sequence: Long
        get() = lastSequence
    var isSettled = true
        private set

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
        isSettled = true
    }

    fun container(id: String?): NIScrollContainer? =
        id?.let(containers::get)

    fun scrollableAt(contains: (NIScrollContainer) -> Boolean): NIScrollContainer? =
        containers.values
            .filter {
                (it.contentWidth - it.rect.width > 0.5f || it.contentHeight - it.rect.height > 0.5f) &&
                    contains(it)
            }
            .maxByOrNull { it.scrollPath.size }

    fun scrollports(path: List<String>): List<NIScrollContainer> =
        path.mapNotNull(::scrollport)

    fun scrollport(id: String): NIScrollContainer? {
        val container = containers[id] ?: return null
        return container.copy(rect = translate(container.rect, container.scrollPath))
    }

    fun apply(
        sequence: Long,
        offsets: List<NIScrollOffset>,
        settled: Boolean = false,
    ): NIScrollOffsetResult {
        if (sequence <= lastSequence) return NIScrollOffsetResult.Stale

        val replacements = HashMap<String, NIScrollContainer>()
        for (offset in offsets) {
            val current = containers[offset.id]
                ?: return NIScrollOffsetResult.Invalid(
                    "scroll offsets reference unknown scroll container '${offset.id}'",
                )
            if (!offset.x.isFinite() || !offset.y.isFinite()) {
                return NIScrollOffsetResult.Invalid(
                    "scroll offsets for '${offset.id}' exceed the safe coordinate range",
                )
            }
            replacements[offset.id] = current.copy(
                offsetX = offset.x,
                offsetY = offset.y,
            )
        }

        if (replacements.isNotEmpty()) {
            containers = containers + replacements
        }
        lastSequence = sequence
        isSettled = settled
        return NIScrollOffsetResult.Applied
    }

    fun step(offsets: List<NIScrollOffset>): Set<String> {
        if (offsets.isEmpty()) return emptySet()
        val replacements = HashMap<String, NIScrollContainer>()
        val changed = HashSet<String>()
        for (offset in offsets) {
            val current = containers[offset.id] ?: continue
            if (!offset.x.isFinite() || !offset.y.isFinite()) continue
            val maxX = maxOf(current.offsetX, current.contentWidth - current.rect.width, 0f)
            val maxY = maxOf(current.offsetY, current.contentHeight - current.rect.height, 0f)
            val x = offset.x.coerceAtMost(maxX)
            val y = offset.y.coerceAtMost(maxY)
            if (x == current.offsetX && y == current.offsetY) continue
            replacements[offset.id] = current.copy(offsetX = x, offsetY = y)
            changed.add(offset.id)
        }
        if (replacements.isNotEmpty()) {
            containers = containers + replacements
        }
        return changed
    }

    fun translate(
        rect: IslandRect,
        path: List<String>,
    ): IslandRect {
        if (path.isEmpty()) return rect
        var offsetX = 0f
        var offsetY = 0f
        for (id in path) {
            val container = containers[id] ?: continue
            offsetX += container.offsetX
            offsetY += container.offsetY
        }
        // Layout rects are stable content coordinates on the normalized physical axis.
        return rect.copy(
            x = rect.x - offsetX,
            y = rect.y - offsetY,
        )
    }

    fun translate(
        rect: IslandRect,
        containerId: String?,
    ): IslandRect =
        translate(rect, containerId?.let(::listOf).orEmpty())
}
