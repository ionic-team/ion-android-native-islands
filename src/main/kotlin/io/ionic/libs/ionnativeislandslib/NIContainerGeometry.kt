package io.ionic.libs.ionnativeislandslib

internal data class NIViewRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val cornerRadii: NICornerRadii = NICornerRadii.SQUARE,
) {
    fun contains(x: Float, y: Float): Boolean {
        if (x < left || x >= right || y < top || y >= bottom) return false
        return cornerRadii.contains(x, y, left, top, right, bottom)
    }
}

/**
 * How a plane is drawn onto another: (x, y) lands at ((a x + c y + e) / w, (b x + d y + f) / w),
 * w = g x + h y + 1. Affine while `g` and `h` are 0; a turn seen in perspective sets them.
 */
internal data class NIPlaneMap(
    val a: Float,
    val b: Float,
    val c: Float,
    val d: Float,
    val e: Float = 0f,
    val f: Float = 0f,
    val g: Float = 0f,
    val h: Float = 0f,
) {
    val isAffine: Boolean get() = g == 0f && h == 0f

    private fun w(x: Float, y: Float): Float = g * x + h * y + 1f

    fun mapX(x: Float, y: Float): Float = (a * x + c * y + e) / w(x, y)

    fun mapY(x: Float, y: Float): Float = (b * x + d * y + f) / w(x, y)

    /** This map applied after `inner`. */
    operator fun times(inner: NIPlaneMap): NIPlaneMap =
        normalized(
            a * inner.a + c * inner.b + e * inner.g,
            b * inner.a + d * inner.b + f * inner.g,
            a * inner.c + c * inner.d + e * inner.h,
            b * inner.c + d * inner.d + f * inner.h,
            a * inner.e + c * inner.f + e,
            b * inner.e + d * inner.f + f,
            g * inner.a + h * inner.b + inner.g,
            g * inner.c + h * inner.d + inner.h,
            g * inner.e + h * inner.f + 1f,
        )

    /** The map that undoes this one; null when this one flattens the plane. */
    fun inverted(): NIPlaneMap? {
        // The adjugate of [[a, c, e], [b, d, f], [g, h, 1]], over its determinant.
        val determinant = a * (d - f * h) - c * (b - f * g) + e * (b * h - d * g)
        if (determinant == 0f || !determinant.isFinite() || a * d - b * c == 0f) return null
        return normalized(
            d - f * h,
            f * g - b,
            e * h - c,
            a - e * g,
            c * f - d * e,
            b * e - a * f,
            b * h - d * g,
            c * g - a * h,
            a * d - b * c,
        )
    }

    companion object {
        val IDENTITY = NIPlaneMap(1f, 0f, 0f, 1f)

        fun scale(x: Float, y: Float) = NIPlaneMap(x, 0f, 0f, y)

        /** [[a, c, e], [b, d, f], [g, h, i]], scaled so its last entry is 1. */
        private fun normalized(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float, g: Float, h: Float, i: Float) =
            NIPlaneMap(a / i, b / i, c / i, d / i, e / i, f / i, g / i, h / i)
    }
}

internal object NIContainerGeometry {
    fun fittedRadii(rect: IslandRect): NICornerRadii = rect.cornerRadii.fitted(rect.width, rect.height)

    fun scrollportRect(
        container: NIScrollContainer,
        cssScale: Float,
        rootScrollX: Float,
        documentY: Float,
    ): NIViewRect {
        val fixedToViewport = container.coordinateSpace == NICoordinateSpace.VIEWPORT
        return screenRect(
            container.rect,
            cssScale,
            if (fixedToViewport) 0f else rootScrollX,
            if (fixedToViewport) 0f else documentY,
        )
    }

    fun screenRect(
        rect: IslandRect,
        cssScale: Float,
        scrollX: Float,
        scrollY: Float,
    ): NIViewRect {
        return NIViewRect(
            rect.x * cssScale - scrollX,
            rect.y * cssScale - scrollY,
            (rect.x + rect.width) * cssScale - scrollX,
            (rect.y + rect.height) * cssScale - scrollY,
            fittedRadii(rect) * cssScale,
        )
    }

    fun intersects(
        left: NIViewRect,
        right: NIViewRect,
    ): Boolean =
        left.left < right.right &&
            right.left < left.right &&
            left.top < right.bottom &&
            right.top < left.bottom

    fun intersection(
        left: NIViewRect,
        right: NIViewRect,
    ): NIViewRect? {
        if (!intersects(left, right)) return null
        return NIViewRect(
            left = maxOf(left.left, right.left),
            top = maxOf(left.top, right.top),
            right = minOf(left.right, right.right),
            bottom = minOf(left.bottom, right.bottom),
        )
    }

    fun prewarmMargin(viewportHeight: Float, density: Float): Float =
        maxOf(48f * density, 0.15f * viewportHeight)

    fun intersectsViewport(
        box: NIViewRect,
        scrollports: List<NIViewRect>,
        viewport: NIViewRect,
        margin: Float,
    ): Boolean {
        var visible = box
        for (scrollport in scrollports) {
            visible = intersection(visible, scrollport) ?: return false
        }
        return visible.right > viewport.left - margin &&
            visible.left < viewport.right + margin &&
            visible.bottom > viewport.top - margin &&
            visible.top < viewport.bottom + margin
    }
}

internal data class NIOutlineShape(
    val radius: Float,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    companion object {
        val SQUARE = NIOutlineShape(0f, 0, 0, 0, 0)

        fun of(radii: NICornerRadii): NIOutlineShape? {
            val radius = radii.sharedRadius() ?: return null
            if (radius == 0f) return SQUARE
            val reach = kotlin.math.ceil(radius).toInt()
            fun push(first: Float, second: Float) = if (first <= 0f && second <= 0f) reach else 0
            val shape = NIOutlineShape(
                radius,
                left = push(radii.topLeft, radii.bottomLeft),
                top = push(radii.topLeft, radii.topRight),
                right = push(radii.topRight, radii.bottomRight),
                bottom = push(radii.bottomLeft, radii.bottomRight),
            )
            val hidden = { corner: Float, horizontal: Int, vertical: Int -> corner > 0f || horizontal > 0 || vertical > 0 }
            val reachable = hidden(radii.topLeft, shape.left, shape.top) &&
                hidden(radii.topRight, shape.right, shape.top) &&
                hidden(radii.bottomRight, shape.right, shape.bottom) &&
                hidden(radii.bottomLeft, shape.left, shape.bottom)
            return shape.takeIf { reachable }
        }
    }
}
