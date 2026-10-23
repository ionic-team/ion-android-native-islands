package io.ionic.libs.ionnativeislandslib

internal data class NICornerRadii(
    val topLeft: Float,
    val topRight: Float,
    val bottomRight: Float,
    val bottomLeft: Float,
) {
    constructor(radius: Float) : this(radius, radius, radius, radius)

    val isSquare: Boolean get() = topLeft <= 0f && topRight <= 0f && bottomRight <= 0f && bottomLeft <= 0f

    operator fun times(factor: Float): NICornerRadii =
        NICornerRadii(topLeft * factor, topRight * factor, bottomRight * factor, bottomLeft * factor)

    fun fitted(width: Float, height: Float): NICornerRadii {
        val positive = NICornerRadii(
            topLeft.coerceAtLeast(0f),
            topRight.coerceAtLeast(0f),
            bottomRight.coerceAtLeast(0f),
            bottomLeft.coerceAtLeast(0f),
        )
        fun fit(sum: Float, side: Float) = if (sum > 0f) side.coerceAtLeast(0f) / sum else 1f
        return positive * minOf(
            1f,
            fit(positive.topLeft + positive.topRight, width),
            fit(positive.bottomLeft + positive.bottomRight, width),
            fit(positive.topLeft + positive.bottomLeft, height),
            fit(positive.topRight + positive.bottomRight, height),
        )
    }

    fun sharedRadius(): Float? {
        val rounded = listOf(topLeft, topRight, bottomRight, bottomLeft).filter { it > 0f }
        val radius = rounded.firstOrNull() ?: return 0f
        return radius.takeIf { rounded.all { corner -> kotlin.math.abs(corner - radius) < 0.01f } }
    }

    fun pathRadii(): FloatArray =
        floatArrayOf(topLeft, topLeft, topRight, topRight, bottomRight, bottomRight, bottomLeft, bottomLeft)

    fun contains(x: Float, y: Float, left: Float, top: Float, right: Float, bottom: Float): Boolean {
        val radii = fitted(right - left, bottom - top)
        fun insideCorner(radius: Float, centerX: Float, centerY: Float, outX: Float, outY: Float): Boolean {
            val deltaX = x - centerX
            val deltaY = y - centerY
            return radius <= 0f || deltaX * outX <= 0f || deltaY * outY <= 0f ||
                deltaX * deltaX + deltaY * deltaY <= radius * radius
        }
        return insideCorner(radii.topLeft, left + radii.topLeft, top + radii.topLeft, -1f, -1f) &&
            insideCorner(radii.topRight, right - radii.topRight, top + radii.topRight, 1f, -1f) &&
            insideCorner(radii.bottomRight, right - radii.bottomRight, bottom - radii.bottomRight, 1f, 1f) &&
            insideCorner(radii.bottomLeft, left + radii.bottomLeft, bottom - radii.bottomLeft, -1f, 1f)
    }

    companion object {
        val SQUARE = NICornerRadii(0f)
    }
}
