package io.ionic.libs.ionnativeislandslib

/** Pure topmost-first input-routing decision, shared by the container and native tests. */
internal data class NIHitCandidate(
    val id: String,
    val interactive: Boolean,
    val excluded: Boolean,
)

internal data class NIHitDecision(
    val owner: String,
    val island: String? = null,
    val reason: String,
)

internal object NIHitRouting {
    fun decide(topmostFirst: List<NIHitCandidate>): NIHitDecision {
        val top = topmostFirst.firstOrNull()
            ?: return NIHitDecision("web", reason = "outside")
        if (!top.interactive) return NIHitDecision("web", reason = "non_interactive")
        if (top.excluded) return NIHitDecision("web", reason = "web_exclusion")
        return NIHitDecision("island", island = top.id, reason = "interactive_island")
    }
}
