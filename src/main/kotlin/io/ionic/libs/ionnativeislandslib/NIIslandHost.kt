package io.ionic.libs.ionnativeislandslib

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.core.graphics.withClip
import androidx.core.graphics.withSave
import androidx.core.view.isGone
import java.util.WeakHashMap
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Past any screen, so a culled host's SurfaceView surface is off screen too, whatever clips it. */
private const val CULLED_TRANSLATION_PX = -100_000f

internal data class NITint(
    val region: NIVisualCutout,
    val color: Int,
    val alphaStops: List<Pair<Float, Double>>? = null,
)

/** Where the island is drawn blurred, by `radius` px of standard deviation. */
internal data class NIBlur(val region: NIVisualCutout, val radius: Float)

internal data class NIVisualCutout(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val cornerRadii: NICornerRadii,
    val clips: List<NIVisualCutout> = emptyList(),
) {
    /** Whether the region, cut to its clips' boxes, meets a `width` x `height` box at the origin. */
    fun reaches(width: Float, height: Float): Boolean {
        var l = maxOf(left, 0f)
        var t = maxOf(top, 0f)
        var r = minOf(right, width)
        var b = minOf(bottom, height)
        for (clip in clips) {
            l = maxOf(l, clip.left)
            t = maxOf(t, clip.top)
            r = minOf(r, clip.right)
            b = minOf(b, clip.bottom)
        }
        return l < r && t < b
    }

    fun containsBox(width: Float, height: Float): Boolean {
        if (left > 0f || top > 0f || right < width || bottom < height) return false
        val r = cornerRadii
        return (r.topLeft <= 0f || left + r.topLeft <= 0f || top + r.topLeft <= 0f) &&
            (r.topRight <= 0f || right - r.topRight >= width || top + r.topRight <= 0f) &&
            (r.bottomRight <= 0f || right - r.bottomRight >= width || bottom - r.bottomRight >= height) &&
            (r.bottomLeft <= 0f || left + r.bottomLeft <= 0f || bottom - r.bottomLeft >= height)
    }
}

internal data class NIProjectedRegion(
    val rect: NIViewRect,
    val clips: List<NIViewRect>,
) {
    fun covers(
        x: Float,
        y: Float,
    ): Boolean = rect.contains(x, y) && clips.all { it.contains(x, y) }

    /** This region in the pixels of a host whose top-left is at screen (`left`, `top`). */
    fun asCutout(left: Float, top: Float): NIVisualCutout =
        NIVisualCutoutGeometry.localizeOne(left, top, rect).copy(clips = NIVisualCutoutGeometry.localize(left, top, clips))
}

internal object NIVisualCutoutGeometry {
    /** A screen rect in the pixels of a host whose top-left is at screen (`left`, `top`). */
    fun localizeOne(left: Float, top: Float, cutout: NIViewRect): NIVisualCutout =
        NIVisualCutout(cutout.left - left, cutout.top - top, cutout.right - left, cutout.bottom - top, cutout.cornerRadii)

    fun localize(left: Float, top: Float, cutouts: List<NIViewRect>): List<NIVisualCutout> =
        cutouts.map { cutout -> localizeOne(left, top, cutout) }
}

internal object NIProtectedClipGeometry {
    private fun intersect(a: NIViewRect, b: NIVisualCutout): NIViewRect? {
        val left = maxOf(a.left, b.left)
        val top = maxOf(a.top, b.top)
        val right = minOf(a.right, b.right)
        val bottom = minOf(a.bottom, b.bottom)
        return if (left < right && top < bottom) NIViewRect(left, top, right, bottom) else null
    }

    fun visibleRect(
        width: Int,
        height: Int,
        viewport: NIVisualCutout,
        scrollports: List<NIVisualCutout>,
        cutouts: List<NIVisualCutout>,
    ): NIViewRect? {
        if (!viewport.cornerRadii.isSquare) return null
        var visible = intersect(NIViewRect(0f, 0f, width.toFloat(), height.toFloat()), viewport)
            ?: return NIViewRect(0f, 0f, 0f, 0f)
        for (clip in scrollports) {
            if (!clip.cornerRadii.isSquare) return null
            visible = intersect(visible, clip) ?: return NIViewRect(0f, 0f, 0f, 0f)
        }
        for (cutout in cutouts) {
            var covered: NIViewRect? = NIViewRect(cutout.left, cutout.top, cutout.right, cutout.bottom)
            for (clip in cutout.clips) covered = covered?.let { intersect(it, clip) }
            val region = covered ?: continue
            val overlap = intersect(visible, NIVisualCutout(region.left, region.top, region.right, region.bottom, NICornerRadii.SQUARE)) ?: continue
            visible = when {
                overlap.left <= visible.left && overlap.right >= visible.right && overlap.top <= visible.top ->
                    visible.copy(top = overlap.bottom)
                overlap.left <= visible.left && overlap.right >= visible.right && overlap.bottom >= visible.bottom ->
                    visible.copy(bottom = overlap.top)
                overlap.top <= visible.top && overlap.bottom >= visible.bottom && overlap.left <= visible.left ->
                    visible.copy(left = overlap.right)
                overlap.top <= visible.top && overlap.bottom >= visible.bottom && overlap.right >= visible.right ->
                    visible.copy(right = overlap.left)
                else -> return null
            }
        }
        return visible
    }
}

internal interface NIPlacementHost {
    val isStowed: Boolean
    val isCulled: Boolean
    var hostTransitionName: String?
    var islandAlpha: Float

    fun stow()

    fun cull()

    fun layOutBody(width: Int, height: Int, radii: NICornerRadii)

    fun place(left: Float, top: Float, width: Int, height: Int, matrix: NIPlaneMap)

    fun clip(
        cutouts: List<NIVisualCutout>,
        tints: List<NITint>,
        scrollports: List<NIVisualCutout>,
        viewport: NIVisualCutout,
        blurs: List<NIBlur> = emptyList(),
    )
}

/**
 * Layout params at the parent's top-left in either layout direction: islands are placed at the page's
 * physical offsets, while the island's own view keeps the app's direction.
 */
internal fun topLeft(width: Int, height: Int) = FrameLayout.LayoutParams(width, height, Gravity.TOP or Gravity.LEFT)

/**
 * Holds one island where the container places it: an axis-aligned frame on the island's screen
 * box, which cuts, tints and clips it there, around a body that draws the island's own box turned,
 * skewed or scaled as the page draws it, rounded in its own space.
 */
internal class NativeIslandHost(
    context: Context,
    view: View,
    accessibility: NativeIslandAccessibility,
    private var protectedSurface: Boolean,
) : FrameLayout(context), NIPlacementHost {
    /** A tint's gradient, drawn across a unit height and stretched over the tint each frame. */
    private class TintShader(val color: Int, val stops: List<Pair<Float, Double>>, val shader: Shader)

    /** A SurfaceView's own order and outline, given back when it is raised. */
    private class RaisedSurface(val compositionOrder: Int, val outlineProvider: ViewOutlineProvider?, val clipToOutline: Boolean)

    private val body = NIIslandBody(context)
    private val bodyAnimationMatrix = Matrix()
    private val matrixValues = FloatArray(9)
    /** Where the body's px land in the host's, as drawn: below API 29 without skew. */
    private var bodyMatrix = NIPlaneMap.IDENTITY
    private var givenBodyMatrix: NIPlaneMap? = null
    private var cutouts: List<NIVisualCutout> = emptyList()
    private var tints: List<NITint> = emptyList()
    private var tintShaders: List<TintShader?> = emptyList()
    private val tintMatrix = Matrix()
    private val tintPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) }
    private var blurs: List<NIBlur> = emptyList()
    /** One recording of the island per blur, each drawn through its own blur. */
    private val blurNodes = ArrayList<RenderNode>()
    private var scrollports: List<NIVisualCutout> = emptyList()
    private var givenScrollports: List<NIVisualCutout> = emptyList()
    private var viewport: NIVisualCutout? = null
    private val shapePath = Path()
    private val clipPath = Path()
    private val visibleRect = Rect()
    /** The visible rect the protected surface was last given; null before it is given one. */
    private var sentVisibleRect: Rect? = null
    /**
     * Whether the protected surface is below the window while the page covers it, where the page's
     * cuts and tints reach it and the system refuses its touches.
     */
    private var lowered = false
    private val raisedSurfaces = WeakHashMap<SurfaceView, RaisedSurface>()
    /** Whether a lowered surface is cut to the island view's outline, `islandShape`, not its box. */
    private var shaped = false
    private val islandOutline = Outline()
    private val islandShape = Rect()
    private val bodyRadii = FloatArray(8)
    private val loweredTintPaint = Paint()

    override var isStowed: Boolean = true
        private set

    override var isCulled: Boolean = false
        private set

    override var hostTransitionName: String?
        get() = transitionName
        set(value) {
            transitionName = value
        }

    // The page's opacity goes on the body: the host's own alpha is left to whoever animates it by transitionName.
    override var islandAlpha: Float
        get() = body.alpha
        set(value) {
            body.alpha = value
        }

    init {
        visibility = GONE
        importantForAccessibility =
            if (accessibility == NativeIslandAccessibility.NATIVE) {
                IMPORTANT_FOR_ACCESSIBILITY_AUTO
            } else {
                IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            importantForContentCapture = IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
        body.addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(body, topLeft(1, 1))
        sendVisibleRect(Rect())
    }

    /** Shows `view` in place of the island's current view, keeping where and how the host is placed. */
    fun replace(view: View, protectedSurface: Boolean) {
        body.removeAllViews()
        body.addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        this.protectedSurface = protectedSurface
        sentVisibleRect = null
        sendVisibleRect(Rect())
        viewport?.let(::setProtectedClip)
    }

    /**
     * Hides the host but keeps it laid out: coming back from GONE lays out its whole subtree again
     * in the frame a page slides back over it.
     */
    override fun stow() {
        isStowed = true
        transitionName = null
        if (!isGone) visibility = INVISIBLE
        body.alpha = 1f
        setCutouts(emptyList())
        setScrollports(emptyList())
    }

    /** Shows the island, laid out at its own size, `width` x `height` px, its corners rounded to `radii`. */
    override fun layOutBody(width: Int, height: Int, radii: NICornerRadii) {
        isStowed = false
        visibility = VISIBLE
        val layoutParams = body.layoutParams
        if (layoutParams.width != width || layoutParams.height != height) {
            layoutParams.width = width
            layoutParams.height = height
            body.layoutParams = layoutParams
        }
        body.setRadii(radii)
        radii.fitted(width.toFloat(), height.toFloat()).pathRadii().copyInto(bodyRadii)
    }

    /**
     * Covers `width` x `height` screen px from (`left`, `top`), and draws the island's px there by
     * `matrix`, from the host's top-left.
     */
    override fun place(left: Float, top: Float, width: Int, height: Int, matrix: NIPlaneMap) {
        isCulled = false
        translationX = left
        translationY = top
        cover(width, height)
        if (givenBodyMatrix == matrix) return
        givenBodyMatrix = matrix
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            bodyAnimationMatrix.setValues(matrix.values())
            body.animationMatrix = bodyAnimationMatrix
            bodyMatrix = matrix
            return
        }
        // Below API 29 a view only turns and scales: draw the nearest of those, without skew.
        val scaleX = hypot(matrix.a, matrix.b)
        val scaleY = if (scaleX == 0f) 0f else (matrix.a * matrix.d - matrix.b * matrix.c) / scaleX
        val angle = atan2(matrix.b, matrix.a)
        body.pivotX = 0f
        body.pivotY = 0f
        body.scaleX = scaleX
        body.scaleY = scaleY
        body.rotation = Math.toDegrees(angle.toDouble()).toFloat()
        body.translationX = matrix.e
        body.translationY = matrix.f
        bodyMatrix = NIPlaneMap(cos(angle) * scaleX, sin(angle) * scaleX, -sin(angle) * scaleY, cos(angle) * scaleY, matrix.e, matrix.f)
    }

    /** Moves the host far off screen until placed again, still VISIBLE so a SurfaceView in it keeps its surface. */
    override fun cull() {
        if (isCulled) return
        isCulled = true
        translationX = CULLED_TRANSLATION_PX
        translationY = CULLED_TRANSLATION_PX
    }

    /**
     * Sizes the frame to `width` x `height` px. Its body keeps its own size, so once laid out the
     * frame only moves its edges: a box that scales every frame does not lay the page out again.
     */
    private fun cover(width: Int, height: Int) {
        val layoutParams = layoutParams
        if (layoutParams.width == width && layoutParams.height == height) return
        layoutParams.width = width
        layoutParams.height = height
        if (isLaidOut && !isLayoutRequested) {
            right = left + width
            bottom = top + height
        } else {
            this.layoutParams = layoutParams
        }
    }

    private fun NIPlaneMap.values(): FloatArray =
        matrixValues.also {
            it[0] = a; it[1] = c; it[2] = e
            it[3] = b; it[4] = d; it[5] = f
            it[6] = g; it[7] = h; it[8] = 1f
        }

    /**
     * Cuts `cutouts` out of the island, paints `tints` on it, clips it to `scrollports`, and tells a
     * protected surface what of it shows inside `viewport`; all in the host's own pixels.
     */
    override fun clip(
        cutouts: List<NIVisualCutout>,
        tints: List<NITint>,
        scrollports: List<NIVisualCutout>,
        viewport: NIVisualCutout,
        blurs: List<NIBlur>,
    ) {
        setCutouts(cutouts)
        setTints(tints)
        setBlurs(blurs)
        setScrollports(scrollports)
        val covered = tints.isNotEmpty() || cutouts.any { it.reaches(width.toFloat(), height.toFloat()) }
        setLowered(protectedSurface && Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && covered)
        setProtectedClip(viewport)
    }

    /** A touch in the host's pixels goes to the island in its own, through the body's drawn matrix. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val drawn = Matrix().apply { setValues(bodyMatrix.values()) }
        val inverse = Matrix()
        if (!drawn.invert(inverse)) return false
        val local = MotionEvent.obtain(event)
        local.transform(inverse)
        val handled = body.dispatchTouchEvent(local)
        local.recycle()
        return handled
    }

    private fun setProtectedClip(viewport: NIVisualCutout) {
        this.viewport = viewport
        if (!protectedSurface) return
        val visible = NIProtectedClipGeometry.visibleRect(width, height, viewport, scrollports, if (lowered) emptyList() else cutouts)
        if (visible == null) visibleRect.setEmpty() else inBody(visible, visibleRect)
        sendVisibleRect(visibleRect)
    }

    /** Clips a protected island to `rect`, when that changed. */
    private fun sendVisibleRect(rect: Rect) {
        if (!protectedSurface || rect == sentVisibleRect) return
        sentVisibleRect = Rect(rect)
        clipProtectedSurface()
    }

    /**
     * Clips the island's view, and every SurfaceView in it, to the visible rect. A SurfaceView draws
     * in its own surface, which its parents' clips do not reach, and it can be added after the
     * first layout, so this runs again on every layout.
     */
    private fun clipProtectedSurface() {
        val rect = sentVisibleRect ?: return
        val view = body.getChildAt(0) ?: return
        if (view.clipBounds != rect) view.clipBounds = rect
        clipSurfaceViews(view, rect, 0, 0)
    }

    private fun setLowered(value: Boolean) {
        if (lowered == value) return
        lowered = value
        orderSurfaceViews()
        invalidate()
    }

    /**
     * Puts each SurfaceView in the island below the window while lowered, else back as it was. A
     * lowered surface is a hole in the window where what it leaves transparent shows black, such as
     * a system button's clickable margin, so it is cut to the island view's outline when it has one.
     */
    private fun orderSurfaceViews() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return
        val view = body.getChildAt(0) ?: return
        shaped = lowered && readIslandShape(view)
        orderSurfaceViews(view, 0, 0)
    }

    /** Reads `view`'s outline into `islandShape` and `islandOutline`, if it is a rounded rect. */
    private fun readIslandShape(view: View): Boolean {
        val provider = view.outlineProvider ?: return false
        islandOutline.setEmpty()
        provider.getOutline(view, islandOutline)
        return !islandOutline.isEmpty && islandOutline.getRect(islandShape) && !islandShape.isEmpty
    }

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun orderSurfaceViews(view: View, left: Int, top: Int) {
        if (view is SurfaceView) {
            if (lowered) lower(view, left, top) else raise(view)
        }
        if (view !is ViewGroup) return
        for (index in 0 until view.childCount) {
            val child = view.getChildAt(index)
            orderSurfaceViews(child, left + child.left - view.scrollX, top + child.top - view.scrollY)
        }
    }

    /** Lowers `view`, which sits at (`left`, `top`) in the island view. */
    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun lower(view: SurfaceView, left: Int, top: Int) {
        val raised = raisedSurfaces.getOrPut(view) { RaisedSurface(view.compositionOrder, view.outlineProvider, view.clipToOutline) }
        if (view.compositionOrder != -1) view.compositionOrder = -1
        if (shaped) {
            val shape = Rect(islandShape).apply { offset(-left, -top) }
            val radius = islandOutline.radius
            view.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(shape, radius)
            }
            view.clipToOutline = true
        } else {
            view.outlineProvider = raised.outlineProvider
            view.clipToOutline = raised.clipToOutline
        }
    }

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun raise(view: SurfaceView) {
        val raised = raisedSurfaces.remove(view) ?: return
        if (view.compositionOrder != raised.compositionOrder) view.compositionOrder = raised.compositionOrder
        view.outlineProvider = raised.outlineProvider
        view.clipToOutline = raised.clipToOutline
    }

    private fun clipSurfaceViews(view: View, rect: Rect, left: Int, top: Int) {
        if (view is SurfaceView) {
            val clip = Rect(rect).apply { offset(-left, -top) }
            if (view.clipBounds != clip) view.clipBounds = clip
        }
        if (view !is ViewGroup) return
        for (index in 0 until view.childCount) {
            val child = view.getChildAt(index)
            clipSurfaceViews(child, rect, left + child.left - view.scrollX, top + child.top - view.scrollY)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (protectedSurface) {
            clipProtectedSurface()
            orderSurfaceViews()
        }
    }

    /**
     * Sets `into` to `visible`, a rect of the host's pixels, in the island's; empty when a turn or
     * skew keeps a clipped part of it from being one.
     */
    private fun inBody(visible: NIViewRect, into: Rect) {
        val inverse = bodyMatrix.inverted()
        if (inverse == null) {
            into.setEmpty()
            return
        }
        if (bodyMatrix.b != 0f || bodyMatrix.c != 0f) {
            val whole = visible.left <= 0f && visible.top <= 0f && visible.right >= width && visible.bottom >= height
            if (whole) into.set(0, 0, body.layoutParams.width, body.layoutParams.height) else into.setEmpty()
            return
        }
        val x1 = inverse.mapX(visible.left, 0f)
        val x2 = inverse.mapX(visible.right, 0f)
        val y1 = inverse.mapY(0f, visible.top)
        val y2 = inverse.mapY(0f, visible.bottom)
        into.set(
            ceil(minOf(x1, x2)).toInt(),
            ceil(minOf(y1, y2)).toInt(),
            floor(maxOf(x1, x2)).toInt(),
            floor(maxOf(y1, y2)).toInt(),
        )
    }

    private fun setCutouts(value: List<NIVisualCutout>) {
        if (cutouts == value) return
        cutouts = value
        invalidate()
    }

    private fun setTints(value: List<NITint>) {
        if (tints == value) return
        val previous = tintShaders
        tints = value
        tintShaders = value.mapIndexed { index, tint ->
            val stops = tint.alphaStops ?: return@mapIndexed null
            previous.getOrNull(index)?.takeIf { it.color == tint.color && it.stops == stops }
                ?: TintShader(
                    tint.color,
                    stops,
                    LinearGradient(
                        0f, 0f, 0f, 1f,
                        stops.map { (_, alpha) ->
                            (tint.color and 0x00ffffff) or ((Color.alpha(tint.color) * alpha).roundToInt() shl 24)
                        }.toIntArray(),
                        stops.map { it.first }.toFloatArray(),
                        Shader.TileMode.CLAMP,
                    ),
                )
        }
        invalidate()
    }

    private fun setBlurs(value: List<NIBlur>) {
        if (blurs == value) return
        blurs = value
        invalidate()
    }

    private fun setScrollports(value: List<NIVisualCutout>) {
        givenScrollports = value
        val clipping = value.filterNot { it.clips.isEmpty() && it.containsBox(width.toFloat(), height.toFloat()) }
        if (scrollports == clipping) return
        scrollports = clipping
        invalidate()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        setScrollports(givenScrollports)
        viewport?.let(::setProtectedClip)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (cutouts.isEmpty() && scrollports.isEmpty()) {
            drawTinted(canvas)
            return
        }
        canvas.withSave {
            for (scrollport in scrollports) {
                clipShape(this, scrollport, out = false)
                for (clip in scrollport.clips) clipShape(this, clip, out = false)
            }
            for (cutout in cutouts) {
                if (cutout.clips.isEmpty()) {
                    clipShape(this, cutout, out = true)
                } else {
                    // Only a cut its own scrollports trim needs the shapes combined.
                    regionPath(cutout, shapePath)
                    clipOut(this, shapePath)
                }
            }
            drawTinted(this)
        }
    }

    private fun clipShape(canvas: Canvas, region: NIVisualCutout, out: Boolean) {
        if (region.cornerRadii.isSquare) {
            if (!out) {
                canvas.clipRect(region.left, region.top, region.right, region.bottom)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                canvas.clipOutRect(region.left, region.top, region.right, region.bottom)
            } else {
                @Suppress("DEPRECATION")
                canvas.clipRect(region.left, region.top, region.right, region.bottom, Region.Op.DIFFERENCE)
            }
            return
        }
        roundRectPath(region, shapePath)
        if (out) clipOut(canvas, shapePath) else canvas.clipPath(shapePath)
    }

    private fun clipOut(canvas: Canvas, path: Path) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            canvas.clipOutPath(path)
        } else {
            @Suppress("DEPRECATION")
            canvas.clipPath(path, Region.Op.DIFFERENCE)
        }
    }

    private fun drawTinted(canvas: Canvas) {
        if (tints.isEmpty()) {
            drawBlurred(canvas)
            return
        }
        if (lowered) {
            // A lowered surface is a hole in the window that a layer cannot keep: tint straight over
            // it, inside the island's shape. Around a shaped surface the page shows, tinted already.
            drawBlurred(canvas)
            canvas.withClip(loweredShape()) { drawTints(this, loweredTintPaint) }
            return
        }
        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        drawBlurred(canvas)
        drawTints(canvas, tintPaint)
        canvas.restoreToCount(layer)
    }

    private fun drawTints(canvas: Canvas, paint: Paint) {
        for ((index, tint) in tints.withIndex()) {
            regionPath(tint.region, shapePath)
            val gradient = tintShaders[index]?.shader
            if (gradient != null) {
                tintMatrix.setScale(1f, tint.region.bottom - tint.region.top)
                tintMatrix.postTranslate(0f, tint.region.top)
                gradient.setLocalMatrix(tintMatrix)
            }
            paint.shader = gradient
            paint.color = if (gradient == null) tint.color else Color.WHITE
            canvas.drawPath(shapePath, paint)
        }
    }

    /** The lowered surface's shape, as drawn in the host's pixels. */
    private fun loweredShape(): Path {
        shapePath.reset()
        if (shaped) {
            shapePath.addRoundRect(RectF(islandShape), islandOutline.radius, islandOutline.radius, Path.Direction.CW)
        } else {
            shapePath.addRoundRect(0f, 0f, body.layoutParams.width.toFloat(), body.layoutParams.height.toFloat(), bodyRadii, Path.Direction.CW)
        }
        tintMatrix.setValues(bodyMatrix.values())
        shapePath.transform(tintMatrix)
        return shapePath
    }

    /**
     * Draws the island, then over each blur region the island again through that blur: the page's
     * backdrop filter above it cannot reach a view under the WebView. The recording reuses the
     * island's display lists, so it follows the island's own drawing.
     */
    private fun drawBlurred(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (blurs.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !canvas.isHardwareAccelerated) return
        while (blurNodes.size < blurs.size) blurNodes.add(RenderNode("NativeIslandBlur"))
        for ((index, blur) in blurs.withIndex()) {
            val node = blurNodes[index]
            node.setPosition(0, 0, width, height)
            super.dispatchDraw(node.beginRecording())
            node.endRecording()
            // A blur radius r draws a standard deviation of 0.57735 r + 0.5.
            val radius = ((blur.radius - 0.5f) / 0.57735f).coerceAtLeast(0f)
            node.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.DECAL))
            regionPath(blur.region, shapePath)
            canvas.withClip(shapePath) { drawRenderNode(node) }
        }
    }

    /** Sets `path` to `region`, cut to its clips. */
    private fun regionPath(region: NIVisualCutout, path: Path) {
        roundRectPath(region, path)
        for (clip in region.clips) {
            roundRectPath(clip, clipPath)
            path.op(clipPath, Path.Op.INTERSECT)
        }
    }

    private fun roundRectPath(region: NIVisualCutout, path: Path) {
        path.reset()
        path.addRoundRect(region.left, region.top, region.right, region.bottom, region.cornerRadii.pathRadii(), Path.Direction.CW)
    }
}

/** The island's own box, rounded in its own space: by its outline where one can, else by a clip. */
private class NIIslandBody(context: Context) : FrameLayout(context) {
    private var shape: NICornerRadii? = null
    private var outlineShape: NIOutlineShape? = null
    private var outlined = false
    private val shapePath = Path()

    init {
        clipToOutline = true
    }

    fun setRadii(radii: NICornerRadii) {
        val outline = NIOutlineShape.of(radii)
        val clipped = if (outline == null) radii else null
        if (shape != clipped) {
            shape = clipped
            invalidate()
        }
        if (outlined && outlineShape == outline) return
        outlined = true
        outlineShape = outline
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, target: Outline) {
                val shape = outline ?: NIOutlineShape.SQUARE
                target.setRoundRect(-shape.left, -shape.top, view.width + shape.right, view.height + shape.bottom, shape.radius)
            }
        }
        invalidateOutline()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val radii = shape
        if (radii == null) {
            super.dispatchDraw(canvas)
            return
        }
        val width = width.toFloat()
        val height = height.toFloat()
        shapePath.reset()
        shapePath.addRoundRect(0f, 0f, width, height, radii.fitted(width, height).pathRadii(), Path.Direction.CW)
        canvas.withClip(shapePath) { super.dispatchDraw(this) }
    }
}
