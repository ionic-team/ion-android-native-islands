package io.ionic.libs.ionnativeislandslib

/** Pure topmost-first input-routing decision, shared by the container and native tests. */
data class NIHitCandidate(
    val id: String,
    val overlay: Boolean,
    val interactive: Boolean,
    val excluded: Boolean,
)

data class NIHitDecision(
    val owner: String,
    val island: String? = null,
    val reason: String,
)

object NIHitRouting {
    fun decide(topmostFirst: List<NIHitCandidate>): NIHitDecision {
        val top = topmostFirst.firstOrNull()
            ?: return NIHitDecision("web", reason = "outside")
        if (top.overlay) return NIHitDecision("web", reason = "overlay_occlusion")
        if (!top.interactive) return NIHitDecision("web", reason = "non_interactive")
        if (top.excluded) return NIHitDecision("web", reason = "web_exclusion")
        return NIHitDecision("island", island = top.id, reason = "interactive_island")
    }
}

/**
 * Observation is deliberately stricter than "the point is in the native view". A web layer
 * recorded in an island's exclusion ledger visually owns that point, so a native observer (for
 * example Tejo's water) must not react through a sheet, modal, or other web overlay.
 */
internal object NIObserverRouting {
    fun shouldObserve(pointIsInHost: Boolean, excludedByWeb: Boolean): Boolean =
        pointIsInHost && !excludedByWeb
}
