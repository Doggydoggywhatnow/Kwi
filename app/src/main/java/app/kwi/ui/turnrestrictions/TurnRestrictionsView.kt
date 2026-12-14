// Port of TurnRestrictions/TurnRestrictController.swift and TurnRestrictHwyView.swift

package app.kwi.ui.turnrestrictions

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.osm.ONEWAY
import app.kwi.osm.OsmMapData
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmRelation
import app.kwi.osm.OsmWay
import app.kwi.osm.canDelete
import app.kwi.osm.updateTurnRestrictionRelation
import app.kwi.ui.AlertAction
import app.kwi.ui.Icons
import app.kwi.ui.Kwi
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.ui.Modals
import app.kwi.util.DistanceToVector
import app.kwi.util.OSMPoint
import app.kwi.util.tr
import app.kwi.util.trf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

private const val LINE_WIDTH = 12f

enum class TurnRestrict { NONE, NO, ONLY }

/** A highway leaving the intersection; port of TurnRestrictHwyView */
class TurnRestrictHwy(
    var wayObj: OsmWay,
    val centerNode: OsmNode,
    val connectedNode: OsmNode,
    val centerPoint: OSMPoint,
    val endPoint: OSMPoint,
) {
    var objRel: OsmRelation? = null
    var restriction = TurnRestrict.NONE
    var arrowVisible = false
    var highlighted = false

    val buttonCenter: OSMPoint get() = OSMPoint((centerPoint.x + endPoint.x) / 2, (centerPoint.y + endPoint.y) / 2)

    fun isOneWayExitingCenter(): Boolean {
        if (wayObj.isOneWay == ONEWAY.NONE) return false
        val ci = wayObj.nodes.indexOf(centerNode)
        val oi = wayObj.nodes.indexOf(connectedNode)
        return ci >= 0 && oi >= 0 && (oi > ci) == (wayObj.isOneWay == ONEWAY.FORWARD)
    }

    fun isOneWayEnteringCenter(): Boolean {
        if (wayObj.isOneWay == ONEWAY.NONE) return false
        val ci = wayObj.nodes.indexOf(centerNode)
        val oi = wayObj.nodes.indexOf(connectedNode)
        return ci >= 0 && oi >= 0 && (oi < ci) == (wayObj.isOneWay == ONEWAY.FORWARD)
    }

    fun turnAngleDegrees(from: OSMPoint): Double {
        val fromAngle = atan2(centerPoint.y - from.y, centerPoint.x - from.x)
        val toAngle = atan2(endPoint.y - centerPoint.y, endPoint.x - centerPoint.x)
        var angle = (toAngle - fromAngle) * 180 / PI
        if (angle > 180) angle -= 360
        if (angle <= -180) angle += 360
        return angle
    }

    companion object {
        fun heading(a: OSMPoint, b: OSMPoint): Double = atan2(-(b.x - a.x), b.y - a.y)
    }
}

class TurnRestrictController(val mainView: MainViewController, val centralNode: OsmNode, val size: OSMPoint) {
    private val mapData: OsmMapData get() = mainView.mapView.mapData
    var parentWays: MutableList<OsmWay> = mapData.waysContaining(centralNode).filter { it.tags["highway"] != null }.toMutableList()
    val highways = ArrayList<TurnRestrictHwy>()
    var selectedFromHwy: TurnRestrictHwy? = null
    var uTurnVisible = false
    var uTurnSelected = false
    var uTurnAngle = 0.0
    private var currentUTurnRelation: OsmRelation? = null
    private var allRelations = ArrayList<OsmRelation>()
    private var editedRelations = ArrayList<OsmRelation>()
    var detailText = tr("Select a highway approaching the intersection")
    val center = OSMPoint(size.x / 2, size.y / 2)

    init {
        val transform = mainView.viewPort.mapTransform
        val centerPos = transform.screenPoint(forLatLon = centralNode.latLon, birdsEye = false)
        for (relation in centralNode.parentRelations) {
            if (relation.isRestriction() && relation.members.size >= 3) allRelations.add(relation)
        }
        editedRelations = ArrayList(allRelations)
        for (node in adjacentNodes(centralNode, parentWays)) {
            val p = transform.screenPoint(forLatLon = node.latLon, birdsEye = false)
            val direction = OSMPoint(p.x - centerPos.x, p.y - centerPos.y)
            val w = size.x
            val h = size.y
            val dists = listOf(
                DistanceToVector(center, direction, OSMPoint.zero, OSMPoint(w, 0.0)),
                DistanceToVector(center, direction, OSMPoint.zero, OSMPoint(0.0, h)),
                DistanceToVector(center, direction, OSMPoint(w, 0.0), OSMPoint(0.0, h)),
                DistanceToVector(center, direction, OSMPoint(0.0, h), OSMPoint(w, 0.0)),
            )
            val best = dists.filter { it > 0 }.minOrNull() ?: continue
            val end = OSMPoint(center.x + best * direction.x, center.y + best * direction.y)
            highways.add(TurnRestrictHwy(node.turnRestrictionParentWay!!, centralNode, node, center, end))
        }
        val fromWay: OsmWay? = if (allRelations.size == 1) {
            allRelations.last().member(byRole = "from")?.obj as? OsmWay
        } else {
            mainView.mapView.selections.way
        }
        if (fromWay != null) highways.firstOrNull { it.wayObj === fromWay }?.let { select(it) }
    }

    private fun findRelation(list: List<OsmRelation>, from: OsmWay?, via: OsmNode?, to: OsmWay?): OsmRelation? {
        if (from == null || via == null || to == null) return null
        return list.firstOrNull {
            it.member(byRole = "from")?.obj === from && it.member(byRole = "via")?.obj === via && it.member(byRole = "to")?.obj === to
        }
    }

    fun select(hwy: TurnRestrictHwy) {
        selectedFromHwy = hwy
        mainView.mapView.selectObject(hwy.wayObj)
        hwy.wayObj = hwy.connectedNode.turnRestrictionParentWay!!
        uTurnVisible = hwy.wayObj.isOneWay == ONEWAY.NONE
        uTurnAngle = PI + TurnRestrictHwy.heading(hwy.endPoint, hwy.centerPoint)
        currentUTurnRelation = findRelation(editedRelations, hwy.wayObj, centralNode, hwy.wayObj)
        uTurnSelected = currentUTurnRelation != null
        detailText = trf("Travel from %@", hwy.wayObj.friendlyDescription())
        val exits = hwy.isOneWayExitingCenter()
        for (h in highways) {
            if (h === hwy) {
                h.highlighted = true
                h.arrowVisible = false
            } else {
                h.highlighted = false
                h.arrowVisible = true
                val relation = findRelation(editedRelations, hwy.wayObj, centralNode, h.wayObj)
                h.objRel = relation
                var restriction = ""
                if (relation != null) {
                    restriction = relation.tags["restriction"] ?: ""
                    if (restriction == "") relation.extendedKeys("restriction").lastOrNull()?.let { restriction = relation.tags[it] ?: "" }
                }
                h.restriction = when {
                    restriction.startsWith("no_") -> TurnRestrict.NO
                    restriction.startsWith("only_") -> TurnRestrict.ONLY
                    else -> TurnRestrict.NONE
                }
                if (exits || h.isOneWayEnteringCenter()) h.arrowVisible = false
            }
        }
    }

    private fun turnType(from: TurnRestrictHwy, to: TurnRestrictHwy): String {
        val angle = to.turnAngleDegrees(from.endPoint)
        return when {
            abs(angle) < 23.0 -> "straight_on"
            to.wayObj.isOneWay != ONEWAY.NONE && from.wayObj.isOneWay != ONEWAY.NONE && abs(abs(angle) - 180.0) < 40.0 -> "u_turn"
            abs(abs(angle) - 180.0) < 23.0 -> "u_turn"
            angle < 0.0 -> "left_turn"
            else -> "right_turn"
        }
    }

    fun restrictionName(target: TurnRestrictHwy): String? {
        val from = selectedFromHwy ?: return null
        if (target.restriction == TurnRestrict.NONE) return null
        return (if (target.restriction == TurnRestrict.ONLY) "only_" else "no_") + turnType(from, target)
    }

    private fun apply(from: OsmWay, fromNode: OsmNode, to: OsmWay, toNode: OsmNode, restriction: String): OsmRelation? {
        var relation = findRelation(allRelations, from, centralNode, to)
        val newWays = ArrayList<OsmWay>()
        relation = mapData.updateTurnRestrictionRelation(relation, centralNode, from, fromNode, to, toNode, restriction, newWays, null)
        if (newWays.isNotEmpty()) {
            parentWays.addAll(newWays)
            for (way in parentWays) for (n in way.nodes) n.turnRestrictionParentWay = way
            for (h in highways) h.wayObj = h.connectedNode.turnRestrictionParentWay!!
        }
        if (relation != null) {
            if (!allRelations.contains(relation)) allRelations.add(relation)
            if (!editedRelations.contains(relation)) editedRelations.add(relation)
        }
        return relation
    }

    private fun remove(relation: OsmRelation) {
        try {
            mapData.canDelete(relation)()
        } catch (e: Exception) {
            MessageDisplay.presentAlert(tr("The restriction cannot be deleted"), e.message, listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)))
        }
    }

    private fun toggleUnsafe(target: TurnRestrictHwy) {
        target.restriction = when (target.restriction) {
            TurnRestrict.NO -> TurnRestrict.ONLY
            TurnRestrict.NONE -> TurnRestrict.NO
            TurnRestrict.ONLY -> TurnRestrict.NONE
        }
        val from = selectedFromHwy!!
        if (target.restriction != TurnRestrict.NONE) {
            target.objRel = apply(from.wayObj, from.connectedNode, target.wayObj, target.connectedNode, restrictionName(target)!!)
        } else {
            target.objRel?.let { rel ->
                remove(rel)
                editedRelations.removeAll { it === rel }
                target.objRel = null
            }
        }
        val fromName = from.wayObj.friendlyDescription()
        val toName = target.wayObj.friendlyDescription()
        detailText = when (target.restriction) {
            TurnRestrict.NONE -> trf("Travel ALLOWED from %@ to %@", fromName, toName)
            TurnRestrict.NO -> trf("Travel PROHIBITED from %@ to %@", fromName, toName)
            TurnRestrict.ONLY -> trf("Travel ONLY from %@ to %@", fromName, toName)
        }
        mainView.mapView.selectObject(from.wayObj)
    }

    fun toggle(target: TurnRestrictHwy, changed: () -> Unit) {
        if (target.objRel != null && target.objRel?.tags?.get("restriction") == null) {
            MessageDisplay.presentAlert(
                tr("Warning"),
                tr("The turn contains an unrecognized turn restriction style. Proceeding will destroy it."),
                listOf(
                    AlertAction(tr("Cancel"), AlertAction.Style.cancel),
                    AlertAction(tr("Modify"), AlertAction.Style.destructive) {
                        toggleUnsafe(target)
                        changed()
                    },
                ),
            )
        } else {
            toggleUnsafe(target)
        }
    }

    fun toggleUTurn() {
        val from = selectedFromHwy ?: return
        uTurnSelected = !uTurnSelected
        if (uTurnSelected) {
            currentUTurnRelation = apply(from.wayObj, from.connectedNode, from.wayObj, from.connectedNode, "no_u_turn")
        } else {
            currentUTurnRelation?.let { rel ->
                remove(rel)
                editedRelations.removeAll { it === rel }
                currentUTurnRelation = null
            }
        }
        val name = from.wayObj.friendlyDescription()
        detailText = if (uTurnSelected) trf("U-Turn from %@ prohibited", name) else trf("U-Turn from %@ allowed", name)
        mainView.mapView.editorLayer.setNeedsLayout()
    }

    companion object {
        fun adjacentNodes(center: OsmNode, ways: List<OsmWay>): List<OsmNode> {
            val list = ArrayList<OsmNode>()
            for (way in ways) {
                if (way.isArea()) continue
                for (i in way.nodes.indices) {
                    if (way.nodes[i] !== center) continue
                    if (i + 1 < way.nodes.size) {
                        val n = way.nodes[i + 1]
                        if (!list.contains(n)) {
                            n.turnRestrictionParentWay = way
                            list.add(n)
                        }
                    }
                    if (i > 0) {
                        val n = way.nodes[i - 1]
                        if (!list.contains(n)) {
                            n.turnRestrictionParentWay = way
                            list.add(n)
                        }
                    }
                }
            }
            return list
        }
    }
}

fun presentTurnRestrictions(mainView: MainViewController, node: OsmNode) {
    mainView.mapView.mapData.beginUndoGrouping()
    Modals.present { dismiss -> TurnRestrictionsView(mainView, node, dismiss) }
}

@Composable
fun TurnRestrictionsView(mainView: MainViewController, node: OsmNode, dismiss: () -> Unit) {
    val sizeDp = 300
    val controller = remember { TurnRestrictController(mainView, node, OSMPoint(sizeDp.toDouble(), sizeDp.toDouble())) }
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) { onDispose { mainView.mapView.mapData.endUndoGrouping() } }
    @Suppress("UNUSED_EXPRESSION")
    version
    val density = androidx.compose.ui.platform.LocalDensity.current.density

    fun imageName(h: TurnRestrictHwy) = controller.restrictionName(h) ?: "arrowAllow"

    // dim background; tapping outside dismisses
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)).clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
        ) { dismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .clip(RoundedCornerShape(3.dp))
                .border(1.dp, Color.Gray, RoundedCornerShape(3.dp))
                .background(Kwi.colors.cellBackground)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(controller.detailText, color = Kwi.colors.label, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Text(
                    "ⓘ",
                    color = Kwi.colors.link,
                    fontSize = 20.sp,
                    modifier = Modifier.clickable {
                        MessageDisplay.presentAlert(
                            tr("Turn Restrictions"),
                            tr("Turn restrictions specify which roads you can turn onto when entering an intersection from a given direction.\n\nSelect the highway from which you are approaching the intersection, then tap an arrow to toggle whether the destination road is a permitted route."),
                            listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)),
                        )
                    }.padding(horizontal = 6.dp),
                )
            }
            Box(Modifier.size(sizeDp.dp).background(Color(0xFFE8E8E8))) {
                Canvas(
                    Modifier.fillMaxSize().pointerInput(Unit) {
                        detectTapGestures { off ->
                            val pt = OSMPoint(off.x / density.toDouble(), off.y / density.toDouble())
                            // u-turn button
                            if (controller.uTurnVisible && controller.selectedFromHwy != null &&
                                abs(pt.x - controller.center.x) < 15 && abs(pt.y - controller.center.y) < 15
                            ) {
                                controller.toggleUTurn()
                                version++
                                return@detectTapGestures
                            }
                            // arrow buttons
                            for (h in controller.highways) {
                                val b = h.buttonCenter
                                if (h.arrowVisible && abs(pt.x - b.x) < 15 && abs(pt.y - b.y) < 15) {
                                    controller.toggle(h) { version++ }
                                    version++
                                    return@detectTapGestures
                                }
                            }
                            // highways
                            for (h in controller.highways) {
                                if (pt.distanceToLineSegment(h.centerPoint, h.endPoint) < 10.0) {
                                    controller.select(h)
                                    version++
                                    return@detectTapGestures
                                }
                            }
                        }
                    },
                ) {
                    @Suppress("UNUSED_EXPRESSION")
                    version
                    val d = density
                    fun o(p: OSMPoint) = Offset((p.x * d).toFloat(), (p.y * d).toFloat())
                    for (h in controller.highways) {
                        if (h.highlighted) {
                            drawLine(Color.Cyan, o(h.centerPoint), o(h.endPoint), (LINE_WIDTH + 10) * d, StrokeCap.Round)
                        }
                    }
                    for (h in controller.highways) {
                        val color = h.wayObj.renderInfo.lineColor?.let { Color(it.argb(false)) } ?: Color.Black
                        drawLine(color, o(h.centerPoint), o(h.endPoint), LINE_WIDTH * d, StrokeCap.Round)
                        // one-way arrows
                        if (h.wayObj.isOneWay != ONEWAY.NONE) {
                            val ci = h.wayObj.nodes.indexOf(h.centerNode)
                            val oi = h.wayObj.nodes.indexOf(h.connectedNode)
                            if (ci >= 0 && oi >= 0) {
                                val forward = (h.wayObj.isOneWay == ONEWAY.FORWARD) == (oi > ci)
                                val l1 = OSMPoint((h.centerPoint.x + h.endPoint.x) / 2, (h.centerPoint.y + h.endPoint.y) / 2)
                                val l2 = OSMPoint((l1.x + h.centerPoint.x) / 2, (l1.y + h.centerPoint.y) / 2)
                                val l3 = OSMPoint((l1.x + h.endPoint.x) / 2, (l1.y + h.endPoint.y) / 2)
                                for (loc in listOf(l1, l2, l3)) {
                                    val angle = if (forward) TurnRestrictHwy.heading(loc, controller.center) else TurnRestrictHwy.heading(controller.center, loc)
                                    val path = Path().apply {
                                        moveTo(6f * d, 6f * d)
                                        lineTo(0f, -6f * d)
                                        lineTo(-6f * d, 6f * d)
                                        lineTo(0f, 0f)
                                        close()
                                    }
                                    translate(o(loc).x, o(loc).y) {
                                        rotateRad(angle.toFloat(), Offset.Zero) { drawPath(path, Color.Black) }
                                    }
                                }
                            }
                        }
                    }
                    drawCircle(Color.Green, 8 * d, o(controller.center))
                    fun button(name: String, c: OSMPoint, rotation: Double) {
                        val bmp = Icons.image(name, (30 * d).toInt()) ?: return
                        val left = (c.x * d - 15 * d).toInt()
                        val top = (c.y * d - 15 * d).toInt()
                        rotateRad(rotation.toFloat(), o(c)) {
                            drawRect(Color.White, Offset(left.toFloat(), top.toFloat()), androidx.compose.ui.geometry.Size(30 * d, 30 * d))
                            drawImage(bmp.asImageBitmap(), dstOffset = IntOffset(left, top), dstSize = IntSize((30 * d).toInt(), (30 * d).toInt()))
                            drawRect(Color.Black, Offset(left.toFloat(), top.toFloat()), androidx.compose.ui.geometry.Size(30 * d, 30 * d), style = Stroke(1 * d))
                        }
                    }
                    for (h in controller.highways) {
                        if (!h.arrowVisible) continue
                        val rotation = if (h.restriction == TurnRestrict.NONE) PI + TurnRestrictHwy.heading(h.centerPoint, h.endPoint) else 0.0
                        button(imageName(h), h.buttonCenter, rotation)
                    }
                    if (controller.uTurnVisible && controller.selectedFromHwy != null) {
                        button(if (controller.uTurnSelected) "no_u_turn" else "uTurnAllow", controller.center, controller.uTurnAngle)
                    }
                }
            }
        }
    }
}
