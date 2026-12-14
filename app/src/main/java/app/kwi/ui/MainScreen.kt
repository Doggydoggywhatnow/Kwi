// The button overlay of the main map screen, laid out to match MainStoryboard.storyboard

package app.kwi.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.util.OSMPoint
import app.kwi.util.tr
import kotlin.math.PI

val ButtonBlue = Color(0xFF007AFF)
private val ButtonBackground = Color.White
private val ButtonHighlight = Color(0xFFF2F2F7)

/** Callbacks for the buttons that open other screens */
class MainScreenActions(
    val settings: () -> Unit = {},
    val search: () -> Unit = {},
    val upload: () -> Unit = {},
    val display: () -> Unit = {},
)

@Composable
fun MapButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    tint: Color = ButtonBlue,
    size: Dp = 42.dp,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(10.dp),
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .size(size)
            .shadow(2.dp, shape)
            .clip(shape)
            .background(ButtonBackground)
            .combinedClickable(enabled = enabled, onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = if (enabled) tint else tint.copy(alpha = 0.35f), modifier = Modifier.size(26.dp))
    }
}

@Composable
fun CompassButton(angle: Double, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Canvas(
        modifier
            .size(42.dp)
            .shadow(2.dp, CircleShape)
            .clip(CircleShape)
            .background(Color.White)
            .clickable(onClick = onClick),
    ) {
        val radius = size.minDimension / 2
        val needleWidth = (radius / 5).toInt().toFloat()
        val c = Offset(radius, radius)
        rotate((angle * 180 / PI).toFloat(), c) {
            val north = Path().apply {
                moveTo(c.x - needleWidth, c.y)
                lineTo(c.x + needleWidth, c.y)
                lineTo(c.x, c.y - radius * 0.9f)
                close()
            }
            val south = Path().apply {
                moveTo(c.x - needleWidth, c.y)
                lineTo(c.x + needleWidth, c.y)
                lineTo(c.x, c.y + radius * 0.9f)
                close()
            }
            drawPath(north, Color(0xFFFF3B30))
            drawPath(north, Color.White, style = Stroke(0.5f * density))
            drawPath(south, Color.LightGray)
            drawPath(south, Color.White, style = Stroke(0.5f * density))
            drawCircle(Color.White, needleWidth / 2, c)
            drawCircle(Color.Black, needleWidth / 2, c, style = Stroke(1f))
        }
    }
}

@Composable
private fun Ruler(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .width(120.dp)
            .height(15.dp)
            .clickable(onClick = onClick),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 2.dp.toPx()
            val path = Path().apply {
                moveTo(0f, 0f)
                lineTo(0f, size.height)
                lineTo(size.width, size.height)
                lineTo(size.width, 0f)
            }
            drawPath(path, Color.White.copy(alpha = 0.4f), style = Stroke(w + 4f))
            drawPath(path, Color.Black, style = Stroke(w))
        }
        Text(
            text,
            color = Color.Black,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.Center,
            style = androidx.compose.ui.text.TextStyle(
                lineHeight = 13.sp,
                platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
            ),
            softWrap = false,
            modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(top = 1.dp),
        )
    }
}

@Composable
private fun EditToolbar(vc: MainViewController, modifier: Modifier = Modifier) {
    val actions = vc.editToolbarActions.value
    Row(modifier.height(43.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (action in actions) {
            val label = action.actionTitle(contextMenu = false).first
            Box(
                Modifier
                    .height(43.dp)
                    .shadow(2.dp, RoundedCornerShape(8.dp))
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .clickable { vc.mapView.performEdit(action) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp)
            }
        }
    }
}

@Composable
private fun DPad(vc: MainViewController) {
    val step = 1.0
    Box(Modifier.size(100.dp)) {
        @Composable
        fun arrow(text: String, align: Alignment, shift: OSMPoint) {
            Box(
                Modifier
                    .align(align)
                    .size(34.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White.copy(alpha = 0.8f))
                    .border(1.dp, ButtonBlue, RoundedCornerShape(6.dp))
                    .clickable { vc.dPadPress(shift) },
                contentAlignment = Alignment.Center,
            ) { Text(text, color = ButtonBlue, fontSize = 18.sp) }
        }
        arrow("▲", Alignment.TopCenter, OSMPoint(0.0, step))
        arrow("▼", Alignment.BottomCenter, OSMPoint(0.0, -step))
        arrow("◀", Alignment.CenterStart, OSMPoint(-step, 0.0))
        arrow("▶", Alignment.CenterEnd, OSMPoint(step, 0.0))
        Box(
            Modifier
                .align(Alignment.Center)
                .size(26.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.8f))
                .clickable { vc.dPadReset() },
            contentAlignment = Alignment.Center,
        ) { Text("0", color = ButtonBlue, fontSize = 14.sp) }
    }
}

@Composable
fun MainScreenOverlay(vc: MainViewController, actions: MainScreenActions) {
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        val buttonsOnRight = vc.buttonLayoutState.value == MainViewButtonLayout.buttonsOnRight
        val sideAlign = if (buttonsOnRight) Alignment.TopEnd else Alignment.TopStart

        // top-left: aerial attribution and help button; image offset and dPad to its right
        Row(Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val attribution = vc.aerialAttribution.value
            if (attribution != null) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    AttributionLogo(attribution, vc)
                    Box(
                        Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable { vc.openHelp() },
                        contentAlignment = Alignment.Center,
                    ) { Text("i", color = ButtonBlue, fontSize = 16.sp) }
                }
            }
            if (vc.aerialAlignmentVisible.value) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(15.dp)) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.4f))
                            .clickable { vc.aerialAlignmentPressed() }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                    ) { Text(vc.aerialAlignmentText.value, color = ButtonBlue, fontSize = 15.sp) }
                    if (vc.dPadVisible.value) DPad(vc)
                }
            }
        }

        // zoom to edit
        if (vc.zoomInToEditVisible.value) {
            Text(
                tr("Zoom to Edit"),
                color = Color.White,
                fontSize = 17.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 25.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Color.Black.copy(alpha = 0.3f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }

        // progress spinner
        if (vc.progressActiveState.value) {
            CircularProgressIndicator(color = Color.Green, modifier = Modifier.align(Alignment.TopCenter).padding(top = 40.dp).size(37.dp))
        }

        // compass, location, center buttons (always on the right)
        Column(
            Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(15.dp),
        ) {
            CompassButton(vc.compassAngle.value) { vc.compassPressed() }
            val gpsActive = vc.gpsStateValue.value != GPS_STATE.NONE
            MapButton(
                if (gpsActive) Icons.Filled.NearMe else Icons.Outlined.NearMe,
                tr("Current location"),
            ) { vc.toggleLocationButton() }
            if (vc.centerOnGPSVisible.value) {
                Box(
                    Modifier
                        .shadow(2.dp, RoundedCornerShape(10.dp))
                        .clip(RoundedCornerShape(10.dp))
                        .background(ButtonBackground)
                        .clickable { vc.centerOnGPS() }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                ) { Text(tr("Center"), color = ButtonBlue, fontSize = 15.sp) }
            }
        }

        // display + plus buttons: plus is centered 71 below the middle of the screen
        if (!vc.mapView.isHidden || true) {
            val plusCenterY = maxHeight / 2 + 71.dp
            Column(
                Modifier
                    .align(sideAlign)
                    .offset(y = plusCenterY - 30.dp - 42.dp - 15.dp)
                    .padding(start = if (buttonsOnRight) 0.dp else 10.dp, end = if (buttonsOnRight) 10.dp else 0.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(15.dp),
            ) {
                MapButton(Icons.Outlined.Map, tr("Display options"), onLongClick = { vc.displayButtonLongPress() }) { actions.display() }
                if (vc.addNodeVisible.value) {
                    PlusButton(vc)
                } else {
                    Spacer(Modifier.size(60.dp))
                }
            }
        }

        // bottom: settings + search on left; undo/redo + upload on right
        Row(
            Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(15.dp),
        ) {
            MapButton(Icons.Outlined.Settings, tr("Settings")) { actions.settings() }
            MapButton(Icons.Outlined.Search, tr("Search")) { actions.search() }
        }
        Row(
            Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (vc.undoRedoVisible.value) {
                Row(
                    Modifier
                        .height(42.dp)
                        .shadow(2.dp, RoundedCornerShape(10.dp))
                        .clip(RoundedCornerShape(10.dp))
                        .background(ButtonBackground),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    UndoRedoButton(Icons.AutoMirrored.Filled.Undo, tr("Undo"), vc.undoEnabled.value) { vc.mapView.undo() }
                    Box(Modifier.width(1.dp).height(30.dp).background(Color.LightGray))
                    UndoRedoButton(Icons.AutoMirrored.Filled.Redo, tr("Redo"), vc.redoEnabled.value) { vc.mapView.redo() }
                }
            }
            val count = vc.uploadCount.intValue
            if (count > 0) {
                val tint = when {
                    count < 25 -> ButtonBlue
                    count < 50 -> Color(1.0f, 0.55f, 0.0f)
                    else -> Color.Red
                }
                MapButton(Icons.Outlined.CloudUpload, tr("Upload your changes"), tint = tint) { actions.upload() }
            }
        }

        // ruler / edit toolbar
        if (vc.editToolbarVisible.value) {
            EditToolbar(vc, Modifier.align(Alignment.BottomCenter).padding(bottom = 70.dp))
        } else {
            Ruler(vc.rulerText.value, Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 65.dp)) { vc.toggleRulerUnits() }
        }

        // flash message
        vc.flashMessage.value?.let { msg ->
            Text(
                msg,
                color = Color.White,
                fontSize = 17.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 12.dp, end = 12.dp, bottom = 92.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.7f))
                    .padding(12.dp),
            )
        }
    }
    MagnifyingGlass(vc)
    RotateObjectOverlay(vc)
    vc.safeAreaTop = with(density) { WindowInsets.safeDrawing.getTop(this) / this.density }.toDouble()
}

@Composable
private fun UndoRedoButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(42.dp).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = if (enabled) ButtonBlue else ButtonBlue.copy(alpha = 0.35f), modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun PlusButton(vc: MainViewController) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(60.dp)
            .shadow(3.dp, CircleShape)
            .clip(CircleShape)
            .background(if (pressed) ButtonHighlight else ButtonBackground)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    pressed = true
                    vc.plusButtonDown()
                    val up = waitForUpOrCancellation()
                    pressed = false
                    vc.plusButtonUp(up != null)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Add, tr("Add node"), tint = ButtonBlue, modifier = Modifier.size(32.dp))
    }
}

@Composable
private fun AttributionLogo(attribution: Pair<String?, String>, vc: MainViewController) {
    val text = attribution.second
    var reload by remember { mutableStateOf(0) }
    val heightPx = with(LocalDensity.current) { 24.dp.roundToPx() }
    val server = vc.aerialLayer.tileServer
    val bitmap = remember(server, reload) { server.attributionIcon(heightPx) { reload++ } }
    Row(
        Modifier
            .height(24.dp)
            .clickable { vc.requestAerialServiceAttribution() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), contentDescription = text, modifier = Modifier.height(24.dp))
        }
        if (text.isNotEmpty()) {
            Text(
                text,
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.3f))
                    .padding(horizontal = 4.dp),
            )
        }
    }
}
