package io.ionic.libs.ionnativeislandslib

import kotlin.math.abs

internal class NIRootScrollRouter {
    private var owners = emptyMap<String, NIScrollContainer>()
    private var offsets = emptyMap<String, Float>()
    private var activeOwner: String? = null
    private var documentOffset = 0f
    private var documentRange = 0f
    private var rootOffset: Float? = null
    private var rebaseNext = false

    fun replaceTopology(
        containers: List<NIScrollContainer>,
        currentRootOffset: Float,
        documentRange: Float = this.documentRange,
    ) {
        val routed = containers.filter(NIScrollContainer::viewportFixed)
        val nextOwners = routed.associateBy(NIScrollContainer::id)
        val preserveRootTravel = rootMoved(currentRootOffset)
        if (activeOwnerWasRemoved(nextOwners)) {
            rebaseNext = abs(currentRootOffset - documentOffset) >= 1f
        }
        advance(currentRootOffset)
        owners = nextOwners
        offsets = routed.associate { container ->
            container.id to topologyOffset(container, preserveRootTravel)
        }
        this.documentRange = documentRange.coerceAtLeast(0f)
        if (activeOwner !in owners) activeOwner = null
        syncDocumentOffset(currentRootOffset)
    }

    fun rebase(currentRootOffset: Float) {
        rootOffset = currentRootOffset
        rebaseNext = false
    }

    fun clear() {
        owners = emptyMap()
        offsets = emptyMap()
        activeOwner = null
        documentOffset = 0f
        documentRange = 0f
        rootOffset = null
        rebaseNext = false
    }

    fun select(owner: String?, currentRootOffset: Float) {
        if (owner != null && owner !in owners) return
        val carrierChanges = (activeOwner == null) != (owner == null)
        advance(currentRootOffset)
        activeOwner = owner
        if (carrierChanges) rebaseNext = true
    }

    fun advance(currentRootOffset: Float) {
        val previous = rootOffset
        rootOffset = currentRootOffset
        if (previous == null) return
        val delta = currentRootOffset - previous
        if (delta == 0f) return
        if (rebaseNext) {
            rebaseNext = false
            return
        }
        val owner = activeOwner
        if (owner == null) {
            documentOffset = (documentOffset + delta).coerceIn(0f, documentRange)
            return
        }
        val container = owners[owner] ?: return
        val range = (container.contentHeight - container.rect.height).coerceAtLeast(0f)
        val nextOffset = ((offsets[owner] ?: 0f) + delta).coerceIn(0f, range)
        offsets = offsets + (owner to nextOffset)
    }

    fun pageOffset(): Float = documentOffset

    /**
     * Whether any routed owners are registered. Owners appear before the gesture
     * that activates the carrier, so this is a topology question, not "is the
     * carrier running". With no owners the router's document range is never set,
     * so its clamped document offset must not be used as the document position.
     */
    fun hasRoutedOwners(): Boolean = owners.isNotEmpty()

    fun ownerAt(x: Float, y: Float): String? =
        owners.values
            .filter { container ->
                val rect = translate(container.rect, container.scrollPath)
                val top = rect.y - documentOffset
                x >= rect.x &&
                    x < rect.x + rect.width &&
                    y >= top &&
                    y < top + rect.height
            }
            .maxByOrNull { it.scrollPath.size }
            ?.id

    fun offset(owner: String): Float = offsets[owner] ?: 0f

    fun contains(path: List<String>): Boolean = path.any(owners::containsKey)

    fun isOwner(id: String): Boolean = id in owners

    private fun rootMoved(currentRootOffset: Float): Boolean {
        val previous = rootOffset ?: return false
        return previous != currentRootOffset
    }

    private fun activeOwnerWasRemoved(nextOwners: Map<String, NIScrollContainer>): Boolean {
        val owner = activeOwner ?: return false
        return owner !in nextOwners
    }

    private fun topologyOffset(
        container: NIScrollContainer,
        preserveRootTravel: Boolean,
    ): Float {
        val range = (container.contentHeight - container.rect.height).coerceAtLeast(0f)
        val offset =
            if (preserveRootTravel && container.id == activeOwner) {
                offsets[container.id] ?: container.offsetY
            } else {
                container.offsetY
            }
        return offset.coerceIn(0f, range)
    }

    private fun syncDocumentOffset(currentRootOffset: Float) {
        documentOffset =
            if (activeOwner == null && !rebaseNext) {
                currentRootOffset.coerceIn(0f, documentRange)
            } else {
                documentOffset.coerceIn(0f, documentRange)
            }
    }

    fun translate(rect: IslandRect, path: List<String>): IslandRect {
        var y = rect.y
        for (owner in path) {
            if (owner in owners) y -= offsets[owner] ?: 0f
        }
        return rect.copy(y = y)
    }
}
