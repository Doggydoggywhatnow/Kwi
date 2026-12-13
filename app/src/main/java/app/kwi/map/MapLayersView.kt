// Port of Shared/MapLayersView.swift plus the gesture recognizers installed by
// MainViewController (pan, pinch, rotation, tap, tap-and-drag, long-press).

package app.kwi.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import app.kwi.util.OSMPoint
import app.kwi.util.OSMSize
import kotlin.math.atan2
import kotlin.math.hypot

enum class MapViewState { EDITOR, EDITORAERIAL, AERIAL, BASEMAP }

/** MapViewOverlays option set */
object MapViewOverlays {
    const val LOCATOR = 1 shl 0
    const val GPSTRACE = 1 shl 1
    const val NOTES = 1 shl 2
    const val QUESTS = 1 shl 4
    const val DATAOVERLAY = 1 shl 5
}

fun Int.contains(flag: Int) = (this and flag) != 0

/** Receives gestures recognized by MapLayersView */
interface MapGestureDelegate {
    fun gesturePanBegan()
    fun gesturePan(delta: OSMPoint)
    fun gesturePanEnded(velocity: OSMPoint)
    fun gesturePinch(scale: Double, center: OSMPoint)
    fun gestureRotate(angle: Double, center: OSMPoint)
    fun gestureRotateEnded()
    fun gestureTap(point: OSMPoint)
    fun gestureLongPress(point: OSMPoint)
    fun gestureTapAndDragBegan()
    fun gestureTapAndDrag(deltaY: Double)
    fun gestureBirdsEye(deltaY: Double)
    fun gestureTouchDown()
}

/** Crosshairs drawn at the center of the screen (CrossHairsLayer.swift) */
class CrossHairsView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 255, 128); strokeWidth = 2f }
    private val shadow = Paint().apply { color = Color.BLACK }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(density, density)
        val r = 12f
        val sw = 2f
        canvas.drawRect(-(r + sw - 1), -sw, r + sw - 1, sw, shadow)
        canvas.drawRect(-sw, -(r + sw - 1), sw, r + sw - 1, shadow)
        canvas.drawLine(-r, 0f, r, 0f, paint)
        canvas.drawLine(0f, -r, 0f, r, paint)
        canvas.restore()
    }
}

@SuppressLint("ViewConstructor")
class MapLayersView(context: Context, val viewPort: MapViewPort) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    var gestureDelegate: MapGestureDelegate? = null

    /** set when a child (the pushpin) should receive the touch stream */
    var pushPinHitTest: ((OSMPoint) -> Boolean)? = null

    /** Allows 3-finger birds-eye gesture */
    var enableBirdsEye: () -> Boolean = { false }
    var enableRotation: () -> Boolean = { true }

    init {
        setBackgroundColor(Color.rgb(26, 26, 26)) // UIColor(white: 0.1)
        clipChildren = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewPort.screenSize = OSMSize(w / density.toDouble(), h / density.toDouble())
        viewPort.mapTransform.center = OSMPoint.zero
    }

    /** Convert view pixels to centered points */
    fun toPoint(x: Float, y: Float) = OSMPoint((x - width / 2f) / density.toDouble(), (y - height / 2f) / density.toDouble())

    // MARK: Gesture recognition

    private enum class Mode { none, possibleTap, pan, multi, tapAndDrag, birdsEye, longPressed }

    private var mode = Mode.none
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downTime = 0L
    private var lastTapUpTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var prevSpan = 0f
    private var prevAngle = 0.0
    private var prevFocusX = 0f
    private var prevFocusY = 0f
    private var prevAvgY = 0f
    private var velocityTracker: android.view.VelocityTracker? = null
    private var pendingTap: Runnable? = null
    private val longPress = Runnable {
        if (mode == Mode.possibleTap) {
            mode = Mode.longPressed
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            gestureDelegate?.gestureLongPress(toPoint(downX, downY))
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            // let the pushpin handle the touch if it is on its balloon
            val hit = pushPinHitTest?.invoke(toPoint(ev.x, ev.y)) ?: false
            return !hit
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val delegate = gestureDelegate ?: return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                delegate.gestureTouchDown()
                velocityTracker?.recycle()
                velocityTracker = android.view.VelocityTracker.obtain()
                velocityTracker?.addMovement(ev)
                downX = ev.x
                downY = ev.y
                lastX = ev.x
                lastY = ev.y
                downTime = ev.eventTime
                // second tap of a tap-and-drag?
                val isSecondTap = ev.eventTime - lastTapUpTime < 350 && hypot(ev.x - lastTapX, ev.y - lastTapY) < 40 * density
                if (isSecondTap) {
                    pendingTap?.let { removeCallbacks(it) }
                    pendingTap = null
                    mode = Mode.tapAndDrag
                    delegate.gestureTapAndDragBegan()
                } else {
                    mode = Mode.possibleTap
                    postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(longPress)
                if (mode == Mode.tapAndDrag) return true
                if (mode == Mode.pan) delegate.gesturePanEnded(OSMPoint.zero)
                if (ev.pointerCount == 3 && enableBirdsEye()) {
                    mode = Mode.birdsEye
                    prevAvgY = avgY(ev)
                    return true
                }
                mode = Mode.multi
                prevSpan = span(ev)
                prevAngle = angle(ev)
                prevFocusX = focusX(ev)
                prevFocusY = focusY(ev)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                when (mode) {
                    Mode.possibleTap -> {
                        if (hypot(ev.x - downX, ev.y - downY) > touchSlop) {
                            removeCallbacks(longPress)
                            mode = Mode.pan
                            delegate.gesturePanBegan()
                            delegate.gesturePan(OSMPoint(((ev.x - lastX) / density).toDouble(), ((ev.y - lastY) / density).toDouble()))
                            lastX = ev.x
                            lastY = ev.y
                        }
                    }
                    Mode.pan -> {
                        delegate.gesturePan(OSMPoint(((ev.x - lastX) / density).toDouble(), ((ev.y - lastY) / density).toDouble()))
                        lastX = ev.x
                        lastY = ev.y
                    }
                    Mode.tapAndDrag -> {
                        delegate.gestureTapAndDrag(((ev.y - lastY) / density).toDouble())
                        lastY = ev.y
                    }
                    Mode.birdsEye -> {
                        val y = avgY(ev)
                        delegate.gestureBirdsEye(((y - prevAvgY) / density).toDouble())
                        prevAvgY = y
                    }
                    Mode.multi -> {
                        if (ev.pointerCount < 2) return true
                        val fx = focusX(ev)
                        val fy = focusY(ev)
                        delegate.gesturePan(OSMPoint(((fx - prevFocusX) / density).toDouble(), ((fy - prevFocusY) / density).toDouble()))
                        val s = span(ev)
                        val center = toPoint(fx, fy)
                        if (prevSpan > 0 && s > 0) delegate.gesturePinch((s / prevSpan).toDouble(), center)
                        val a = angle(ev)
                        if (enableRotation()) {
                            var d = a - prevAngle
                            while (d > Math.PI) d -= 2 * Math.PI
                            while (d < -Math.PI) d += 2 * Math.PI
                            delegate.gestureRotate(d, center)
                        }
                        prevSpan = s
                        prevAngle = a
                        prevFocusX = fx
                        prevFocusY = fy
                    }
                    else -> {}
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (mode == Mode.multi) {
                    delegate.gestureRotateEnded()
                    // continue as a pan with the remaining finger
                    val remaining = if (ev.actionIndex == 0) 1 else 0
                    lastX = ev.getX(remaining)
                    lastY = ev.getY(remaining)
                    mode = if (ev.pointerCount - 1 >= 2) Mode.multi else Mode.pan
                    if (mode == Mode.multi) {
                        prevSpan = span(ev, ev.actionIndex)
                        prevAngle = angle(ev, ev.actionIndex)
                        prevFocusX = focusX(ev, ev.actionIndex)
                        prevFocusY = focusY(ev, ev.actionIndex)
                    } else {
                        delegate.gesturePanBegan()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                when (mode) {
                    Mode.possibleTap -> {
                        val pt = toPoint(ev.x, ev.y)
                        lastTapUpTime = ev.eventTime
                        lastTapX = ev.x
                        lastTapY = ev.y
                        delegate.gestureTap(pt)
                    }
                    Mode.pan -> {
                        velocityTracker?.computeCurrentVelocity(1000)
                        val vx = (velocityTracker?.xVelocity ?: 0f) / density
                        val vy = (velocityTracker?.yVelocity ?: 0f) / density
                        delegate.gesturePanEnded(OSMPoint(vx.toDouble(), vy.toDouble()))
                    }
                    Mode.multi -> delegate.gestureRotateEnded()
                    else -> {}
                }
                mode = Mode.none
                velocityTracker?.recycle()
                velocityTracker = null
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (mode == Mode.pan) delegate.gesturePanEnded(OSMPoint.zero)
                mode = Mode.none
                return true
            }
        }
        return true
    }

    private fun span(ev: MotionEvent, skip: Int = -1): Float {
        val (i, j) = twoIndices(ev, skip)
        return hypot(ev.getX(i) - ev.getX(j), ev.getY(i) - ev.getY(j))
    }

    private fun angle(ev: MotionEvent, skip: Int = -1): Double {
        val (i, j) = twoIndices(ev, skip)
        return atan2((ev.getY(j) - ev.getY(i)).toDouble(), (ev.getX(j) - ev.getX(i)).toDouble())
    }

    private fun focusX(ev: MotionEvent, skip: Int = -1): Float {
        val (i, j) = twoIndices(ev, skip)
        return (ev.getX(i) + ev.getX(j)) / 2
    }

    private fun focusY(ev: MotionEvent, skip: Int = -1): Float {
        val (i, j) = twoIndices(ev, skip)
        return (ev.getY(i) + ev.getY(j)) / 2
    }

    private fun avgY(ev: MotionEvent): Float {
        var s = 0f
        for (i in 0 until ev.pointerCount) s += ev.getY(i)
        return s / ev.pointerCount
    }

    private fun twoIndices(ev: MotionEvent, skip: Int): Pair<Int, Int> {
        val list = (0 until ev.pointerCount).filter { it != skip }
        return if (list.size >= 2) Pair(list[0], list[1]) else Pair(0, 0)
    }
}
