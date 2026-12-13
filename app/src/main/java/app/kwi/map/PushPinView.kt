// Port of Shared/CustomViews/PushPinView.swift
//
// The balloon that marks the selected object. It lives inside MapLayersView, whose
// coordinates are points with (0,0) at the center of the map.

package app.kwi.map

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import app.kwi.util.LatLon
import app.kwi.util.OSMPoint
import kotlin.math.max
import kotlin.math.min

typealias PushPinViewDragCallback = (PushPinView, DragState, Double, Double) -> Unit

enum class DragState { began, changed, ended, cancelled }

@SuppressLint("ViewConstructor")
class PushPinView(context: Context, private val viewPort: MapViewPort) : View(context) {
    private val density = resources.displayMetrics.density
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GRAY; style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 1f }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 17f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private var shapePath = Path()
    private var hittestRect = RectF()
    private var boxWidth = 0f
    private var boxHeight = 0f
    private var arrowHeight = 0f
    private val moveIconSize = 25f

    /** Draw a "?" placeholder at the arrow point (new, unattached pin) */
    var showPlaceholder = false
        set(value) {
            field = value
            invalidate()
        }

    /** only move the pin by setting the location, not the arrowPoint */
    var location: LatLon = LatLon.zero
        set(value) {
            field = value
            updateScreenPosition()
        }

    var arrowPoint: OSMPoint = OSMPoint.zero
        private set

    var texts: List<String> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            relayout()
        }

    var dragCallback: PushPinViewDragCallback = { _, _, _, _ -> }

    var isDragging = false
        private set

    init {
        viewPort.mapTransform.onChange.subscribe(this) { updateScreenPosition() }
        setWillNotDraw(false)
        setLayerType(LAYER_TYPE_SOFTWARE, null) // for shadow
    }

    fun updateScreenPosition() {
        val p = viewPort.mapTransform.screenPoint(location, birdsEye = true)
        if (p.x.isNaN() || p.y.isNaN()) return
        arrowPoint = p
        reposition()
    }

    private fun relayout() {
        val lineSpacing = 2f
        val moveButtonGap = 3f
        val textAlleyWidth = 5f
        val buttonVerticalSpacing = 55f
        arrowHeight = 20 + buttonVerticalSpacing / 2
        val arrowWidth = 20f
        val fm = textPaint.fontMetrics
        val lineHeight = fm.descent - fm.ascent
        var maxTextWidth = 0f
        for (t in texts) maxTextWidth = max(maxTextWidth, min(300f, textPaint.measureText(t)))
        val totalTextHeight = lineHeight * texts.size + lineSpacing * max(texts.size - 1, 0)
        boxWidth = maxTextWidth + 2 * textAlleyWidth + moveButtonGap + moveIconSize
        boxHeight = totalTextHeight + 2 * textAlleyWidth

        val r = 4f
        val p = Path()
        p.moveTo(boxWidth / 2, 0f)
        p.lineTo(boxWidth / 2 - arrowWidth / 2, arrowHeight)
        p.lineTo(r, arrowHeight)
        p.quadTo(0f, arrowHeight, 0f, arrowHeight + r)
        p.lineTo(0f, arrowHeight + boxHeight - r)
        p.quadTo(0f, arrowHeight + boxHeight, r, arrowHeight + boxHeight)
        p.lineTo(boxWidth - r, arrowHeight + boxHeight)
        p.quadTo(boxWidth, arrowHeight + boxHeight, boxWidth, arrowHeight + boxHeight - r)
        p.lineTo(boxWidth, arrowHeight + r)
        p.quadTo(boxWidth, arrowHeight, boxWidth - r, arrowHeight)
        p.lineTo(boxWidth / 2 + arrowWidth / 2, arrowHeight)
        p.close()
        shapePath = p
        hittestRect = RectF(-7f, arrowHeight - 7f, boxWidth + 7f, arrowHeight + boxHeight + 7f)
        reposition()
        invalidate()
    }

    /** Position ourselves within the parent (which is in pixels, with origin at top-left) */
    private fun reposition() {
        val parent = parent as? View ?: return
        val w = (boxWidth + 20) * density
        val h = (arrowHeight + boxHeight + 20) * density
        val lp = layoutParams
        if (lp != null && (lp.width != w.toInt() || lp.height != h.toInt())) {
            lp.width = w.toInt()
            lp.height = h.toInt()
            layoutParams = lp
        }
        // place so the arrow tip is at arrowPoint; 10pt margin on the left for the shadow
        translationX = (parent.width / 2f + (arrowPoint.x.toFloat() - boxWidth / 2 - 10) * density)
        translationY = (parent.height / 2f + (arrowPoint.y.toFloat() - 10) * density)
        // if the label is covering the crosshairs then decrease our opacity
        val local = OSMPoint(-arrowPoint.x + boxWidth / 2, -arrowPoint.y)
        alpha = if (local.x >= 0 && local.x <= boxWidth && local.y >= arrowHeight && local.y <= arrowHeight + boxHeight) 0.4f else 1.0f
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.scale(density, density)
        canvas.translate(10f, 10f)
        shapePaint.setShadowLayer(3f, 3f, 3f, Color.argb(153, 0, 0, 0))
        canvas.drawPath(shapePath, shapePaint)
        shapePaint.clearShadowLayer()
        canvas.drawPath(shapePath, strokePaint)
        // texts
        val fm = textPaint.fontMetrics
        val lineHeight = fm.descent - fm.ascent
        var y = arrowHeight + 5f - fm.ascent
        val maxW = boxWidth - 2 * 5f - 3f - moveIconSize
        for (t in texts) {
            val s = TextUtils.ellipsize(t, textPaint, maxW, TextUtils.TruncateAt.END).toString()
            val tw = textPaint.measureText(s)
            canvas.drawText(s, 5f + (maxW - tw) / 2, y, textPaint)
            y += lineHeight + 2f
        }
        // move icon (four arrows)
        drawMoveIcon(canvas, boxWidth - moveIconSize - 3f, arrowHeight + (boxHeight - moveIconSize) / 2)
        // placeholder "?" for a new pin
        if (showPlaceholder) {
            val cx = boxWidth / 2
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0, 150, 255) }
            p.setShadowLayer(3f, 3f, 3f, Color.argb(128, 0, 0, 0))
            canvas.drawCircle(cx, 0f, 12f, p)
            canvas.drawCircle(cx, 0f, 12f, strokePaint)
            val q = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 18f; typeface = android.graphics.Typeface.DEFAULT_BOLD }
            canvas.drawText("?", cx - q.measureText("?") / 2, 7f, q)
        }
        canvas.restore()
    }

    private fun drawMoveIcon(c: Canvas, x: Float, y: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 1.8f; strokeCap = Paint.Cap.ROUND }
        val cx = x + moveIconSize / 2
        val cy = y + moveIconSize / 2
        val r = moveIconSize / 2 - 2
        c.drawLine(cx - r, cy, cx + r, cy, p)
        c.drawLine(cx, cy - r, cx, cy + r, p)
        val a = 3.5f
        for ((dx, dy) in listOf(Pair(1f, 0f), Pair(-1f, 0f), Pair(0f, 1f), Pair(0f, -1f))) {
            val tx = cx + dx * r
            val ty = cy + dy * r
            c.drawLine(tx, ty, tx - dx * a + dy * a, ty - dy * a + dx * a, p)
            c.drawLine(tx, ty, tx - dx * a - dy * a, ty - dy * a - dx * a, p)
        }
    }

    fun animateMove(from: OSMPoint) {
        val end = arrowPoint
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = 500
        anim.interpolator = DecelerateInterpolator()
        anim.addUpdateListener { a ->
            val t = a.animatedValue as Float
            // quadratic curve from A to C with control point (C.x, A.y)
            val bx = end.x
            val by = from.y
            val x = (1 - t) * (1 - t) * from.x + 2 * (1 - t) * t * bx + t * t * end.x
            val y = (1 - t) * (1 - t) * from.y + 2 * (1 - t) * t * by + t * t * end.y
            arrowPoint = OSMPoint(x, y)
            reposition()
        }
        anim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                updateScreenPosition()
            }
        })
        anim.start()
    }

    // MARK: Dragging

    private var lastX = 0f
    private var lastY = 0f
    private var initialOffset = OSMPoint.zero

    /** Returns true if the touch (in parent points relative to map center) hits our balloon */
    fun hits(point: OSMPoint): Boolean {
        val local = OSMPoint(point.x - arrowPoint.x + boxWidth / 2, point.y - arrowPoint.y)
        return hittestRect.contains(local.x.toFloat(), local.y.toFloat())
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val localX = event.x / density - 10
        val localY = event.y / density - 10
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!hittestRect.contains(localX, localY)) return false
                lastX = event.rawX
                lastY = event.rawY
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1) {
                    if (isDragging) finishDrag(DragState.cancelled)
                    return false
                }
                val dx = (event.rawX - lastX) / density
                val dy = (event.rawY - lastY) / density
                if (!isDragging && dx * dx + dy * dy < 4) return true
                lastX = event.rawX
                lastY = event.rawY
                val state = if (isDragging) DragState.changed else DragState.began
                isDragging = true
                location = viewPort.mapTransform.latLon(forScreenPoint = OSMPoint(arrowPoint.x + dx, arrowPoint.y + dy))
                dragCallback(this, state, dx.toDouble(), dy.toDouble())
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDragging) finishDrag(if (event.actionMasked == MotionEvent.ACTION_UP) DragState.ended else DragState.cancelled)
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return false
    }

    private fun finishDrag(state: DragState) {
        isDragging = false
        dragCallback(this, state, 0.0, 0.0)
    }
}
