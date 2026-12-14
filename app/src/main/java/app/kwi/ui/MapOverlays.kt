// Port of GoMap's MagnifyingGlass.swift and RotateObjectOverlayViewController.swift
// (Copyright (c) 2012 Bryce Cogswell, ISC License).
package app.kwi.ui

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import app.kwi.util.OSMPoint
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val GLASS_RADIUS = 70f
private const val GLASS_SCALE = 2f

/**
 * Shows a magnified view of the aerial imagery under the pushpin while dragging, so the
 * user can see what is hidden under their finger. It hops to the other top corner when
 * the pushpin moves underneath it.
 */
@Composable
fun MagnifyingGlass(vc: MainViewController) {
    if (!vc.magnifyingGlassVisible.value) return
    val source = vc.magnifyingGlassPoint.value
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    var onRight by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screenW = maxWidth.value
        val screenH = maxHeight.value
        val insets = WindowInsets.safeDrawing
        val safeLeft = insets.getLeft(density, layoutDirection) / density.density
        val safeRight = insets.getRight(density, layoutDirection) / density.density
        val safeTop = insets.getTop(density) / density.density
        val diameter = 2 * GLASS_RADIUS

        // source point in top-left based screen coordinates
        val sx = screenW / 2 + source.x.toFloat()
        val sy = screenH / 2 + source.y.toFloat()
        fun glassLeft(right: Boolean) = if (right) screenW - safeRight - diameter else safeLeft
        val left = glassLeft(onRight)
        if (sx >= left && sx <= left + diameter && sy >= safeTop && sy <= safeTop + diameter) {
            onRight = !onRight
        }
        val x by animateDpAsState(
            glassLeft(onRight).dp,
            spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessLow),
            label = "magnifier",
        )

        val image = remember(source, vc.aerialLayer.width, vc.aerialLayer.height) {
            captureAerial(vc, source, density.density)
        }
        Box(
            Modifier
                .offset(x = x, y = safeTop.dp)
                .size(diameter.dp)
                .clip(CircleShape)
                .background(Color.White)
                .border(5.dp, Color.White, CircleShape),
        ) {
            image?.let {
                Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            }
            // cross hairs, matching the map's center cross hairs
            Canvas(Modifier.fillMaxSize()) {
                val c = center
                val r = 12.dp.toPx()
                val sw = 2.dp.toPx()
                drawRect(Color.Black, Offset(c.x - r - sw + 1, c.y - sw), androidx.compose.ui.geometry.Size(2 * (r + sw - 1), 2 * sw))
                drawRect(Color.Black, Offset(c.x - sw, c.y - r - sw + 1), androidx.compose.ui.geometry.Size(2 * sw, 2 * (r + sw - 1)))
                val yellow = Color(1f, 1f, 0.5f)
                drawLine(yellow, Offset(c.x - r, c.y), Offset(c.x + r, c.y), sw)
                drawLine(yellow, Offset(c.x, c.y - r), Offset(c.x, c.y + r), sw)
            }
        }
    }
}

/** Renders the region of the aerial layer around `point` (centered screen points) into a bitmap */
private fun captureAerial(vc: MainViewController, point: OSMPoint, density: Float): Bitmap? {
    val layer = vc.aerialLayer
    if (layer.width == 0 || layer.height == 0) return null
    val captureRadius = GLASS_RADIUS / GLASS_SCALE * density
    val size = (2 * captureRadius).roundToInt().coerceAtLeast(1)
    val cx = layer.width / 2f + point.x.toFloat() * density
    val cy = layer.height / 2f + point.y.toFloat() * density
    return try {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.translate(-(cx - captureRadius), -(cy - captureRadius))
        layer.draw(canvas)
        bmp
    } catch (_: Throwable) {
        null
    }
}

/**
 * Full screen overlay shown while rotating the selected object: two-finger rotation
 * rotates the object, a tap finishes.
 */
@Composable
fun RotateObjectOverlay(vc: MainViewController) {
    if (!vc.rotateObjectActive.value) return
    var cumulative by remember { mutableStateOf(0.0) }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { vc.mapView.finishObjectRotation() }
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, _, _, rotation ->
                    if (rotation != 0f) {
                        // the editor expects the total rotation since the overlay appeared
                        cumulative += rotation * PI / 180.0
                        vc.mapView.rotateObject(cumulative)
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val density = density
            val cx = size.width / 2
            val cy = size.height / 2
            val radiusInner = 70 * density
            val radiusOuter = 90 * density
            val arrowWidth = 60 * density
            val mid = (radiusOuter + radiusInner) / 2
            val path = Path().apply {
                // three-quarter ring: inner arc from bottom, counter-clockwise round to the left
                arcTo(
                    androidx.compose.ui.geometry.Rect(cx - radiusInner, cy - radiusInner, cx + radiusInner, cy + radiusInner),
                    90f, -270f, true,
                )
                lineTo(cx - mid + arrowWidth / 2, cy)
                lineTo(cx - mid, cy + arrowWidth / sqrt(2f))
                lineTo(cx - mid - arrowWidth / 2, cy)
                arcTo(
                    androidx.compose.ui.geometry.Rect(cx - radiusOuter, cy - radiusOuter, cx + radiusOuter, cy + radiusOuter),
                    180f, 270f, false,
                )
                close()
            }
            drawPath(path, Color(0f, 1f, 1f, 0.4f))
        }
    }
}
