package io.ionic.libs.ionnativeislandslib

import android.graphics.Color
import androidx.core.graphics.toColorInt
import kotlin.math.roundToInt

internal data class IslandRect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val cornerRadii: NICornerRadii,
)

internal data class IslandComponent(
    val id: String,
    val type: String,
    val rect: IslandRect?,
    val interactive: Boolean,
    val active: Boolean,
    val scrollPath: List<String> = emptyList(),
    val plane: NIHostPlane = NIHostPlane.UNDERLAY,
    val coordinateSpace: NICoordinateSpace = NICoordinateSpace.DOCUMENT,
    val opacity: Float = 1f,
    val motionPath: List<String> = emptyList(),
    val portal: String? = null,
    val transitionTag: String? = null,
    val motionOrigins: List<Pair<Float, Float>> = emptyList(),
    /** How the page draws the island's own box onto `rect`; null when it draws it at `rect`. */
    val transform: NITransform? = null,
    /** How `rect`, where the island sits unstuck, sticks in its scroller. */
    val sticky: NISticky? = null,
    /** What the island shows only inside, beyond the scrollports on its `scrollPath`. */
    val clips: List<NIRegion> = emptyList(),
) {
    /** Where the island shows; null while it is stowed: inactive, or smaller than a CSS pixel. */
    val shownRect: IslandRect?
        get() = rect?.takeIf { active && it.width >= 1f && it.height >= 1f }
}

/**
 * The island's own box, `width` x `height` CSS px, and where `matrix` draws its points from the
 * top-left of the box it covers.
 */
internal data class NITransform(val width: Float, val height: Float, val matrix: NIPlaneMap)

internal enum class NIHostPlane {
    UNDERLAY,
    OVERLAY,
    ;

    companion object {
        fun of(name: String?) = if (name == "overlay") OVERLAY else UNDERLAY
    }
}

internal enum class NICoordinateSpace {
    DOCUMENT,
    VIEWPORT,
    ;

    companion object {
        fun of(name: String?) = if (name == "viewport") VIEWPORT else DOCUMENT
    }
}

internal data class NIRegion(
    val rect: IslandRect,
    val scrollPath: List<String>,
    val coordinateSpace: NICoordinateSpace,
    val sticky: NISticky? = null,
    val motionPath: List<String> = emptyList(),
    val motionOrigins: List<Pair<Float, Float>> = emptyList(),
    val color: NIColor? = null,
    val alphaStops: List<Pair<Float, Double>>? = null,
    /** How far a blur region blurs the island under it, CSS px. */
    val blurRadius: Float? = null,
)

internal data class NIColor(val red: Int, val green: Int, val blue: Int, val alpha: Double) {
    fun argb(opacity: Double): Int =
        Color.argb((alpha * opacity * 255).roundToInt().coerceIn(0, 255), red, green, blue)
}

/** An `applyLayout` as native applies it; generations are -1 when the session sends none. */
internal data class NILayout(
    val components: List<IslandComponent>,
    val order: List<String>,
    val exclusions: Map<String, List<NIRegion>> = emptyMap(),
    val cutouts: Map<String, List<NIRegion>> = emptyMap(),
    val tints: Map<String, List<NIRegion>> = emptyMap(),
    /** Where a backdrop filter above each island below the WebView blurs it. */
    val blurs: Map<String, List<NIRegion>> = emptyMap(),
    val scrollContainers: List<NIScrollContainer> = emptyList(),
    val motions: Map<String, NIMotion> = emptyMap(),
    /** `#rrggbb`, as the page and the launch cache send it. */
    val canvasColor: String? = null,
    val layoutSeq: Long = -1L,
    val offsetSeq: Long = -1L,
    val sentAt: Double? = null,
    /** How far the document scrolls; null when the page does not say. */
    val documentScrollRange: NIDocumentScrollRange? = null,
    /**
     * For a launch snapshot: where the WebView sat in its window when the islands were saved, CSS px.
     * They show where they were in the window, wherever the WebView sits now.
     */
    val webViewOrigin: Pair<Float, Float>? = null,
) {
    val canvasArgb: Int?
        get() = canvasColor?.let {
            try {
                it.toColorInt()
            } catch (_: Exception) {
                null
            }
        }

    companion object {
        val EMPTY = NILayout(emptyList(), emptyList())
    }
}
