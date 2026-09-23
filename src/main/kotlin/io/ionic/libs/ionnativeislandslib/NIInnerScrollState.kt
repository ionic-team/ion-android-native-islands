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
    /**
     * Where this scrollport's rect starts. A pane pinned to the viewport does
     * not move with the document, so the document offset must not be taken off
     * its aperture. Absent from an older web runtime, which only ever meant
     * document.
     */
    val coordinateSpace: NICoordinateSpace = NICoordinateSpace.DOCUMENT,
)

internal data class NIScrollOffset(
    val id: String,
    val x: Float,
    val y: Float,
)

internal sealed interface NIScrollOffsetResult {
    data object Applied : NIScrollOffsetResult

    /** Superseded. The installed scene already reflects a later capture. */
    data object Stale : NIScrollOffsetResult

    /**
     * Captured against a layout that has not arrived yet. Distinct from [Stale]
     * because the sample may be the newest position that scroller will ever
     * report, so dropping it can leave the scene wrong at rest forever.
     */
    data object Future : NIScrollOffsetResult

    data class Invalid(val message: String) : NIScrollOffsetResult
}

internal class NIInnerScrollState {
    companion object {
        const val MAX_SEQUENCE = 9_007_199_254_740_991L
        private const val MAX_OFFSET =
            NIBridgeContract.MAX_COORDINATE_MAGNITUDE_CSS_PX.toFloat()
    }

    private var containers = emptyMap<String, NIScrollContainer>()
    private var lastSequence = -1L
    var isSettled = true
        private set

    /**
     * Installs a topology with the offset sequence its inline offsets were
     * captured at. A sample at or below that baseline is already folded in, so
     * accepting one would move containers backwards.
     */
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
            if (
                !offset.x.isFinite() ||
                offset.x < -MAX_OFFSET ||
                offset.x > MAX_OFFSET ||
                !offset.y.isFinite() ||
                offset.y < -MAX_OFFSET ||
                offset.y > MAX_OFFSET
            ) {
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
