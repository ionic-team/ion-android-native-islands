package io.ionic.libs.ionnativeislandslib

internal class NIMotionPresentationState {
    private val hiddenContainers = LinkedHashSet<String>()

    fun hide(containerIds: Collection<String>): Set<String> {
        if (containerIds.isEmpty()) return emptySet()
        val added = LinkedHashSet<String>()
        for (id in containerIds) {
            if (hiddenContainers.add(id)) added.add(id)
        }
        return added
    }

    fun isHiddenAny(containerIds: Collection<String>): Boolean =
        containerIds.any(hiddenContainers::contains)

    fun clear(): Set<String> {
        val restored = hiddenContainers.toSet()
        hiddenContainers.clear()
        return restored
    }
}
