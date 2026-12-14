// Android Canvas renderer for the editor layer.
//
// Go Map!! builds a CALayer per visual element (getShapeLayers in EditorMapLayer.swift) and
// lets Core Animation composite them by zPosition. Here each object caches its geometry in
// map coordinates (ObjectShapes) and every frame we draw the elements in the same z order.

package app.kwi.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import app.kwi.map.MapTransform
import app.kwi.osm.GEOMETRY
import app.kwi.osm.ONEWAY
import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmPath
import app.kwi.osm.OsmRelation
import app.kwi.osm.OsmWay
import app.kwi.osm.PATH_SCALING
import app.kwi.osm.NodeDirection
import app.kwi.osm.direction
import app.kwi.presets.AppEnvironment
import app.kwi.presets.PresetsDatabase
import app.kwi.ui.Icons
import app.kwi.util.LatLon
import app.kwi.util.OSMPoint
import app.kwi.util.OSMRect
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val MinIconSizeInPixels = 24.0
private const val Pixels_Per_Character = 8.0
private const val NodeHighlightRadius = 6.0
private val ModifiedObjectHaloColor = RGBAColor.yellow

/** Approximate the point deepest inside a polygon (pole of inaccessibility). */
private fun labelPoint(rings: List<List<OSMPoint>>, centroid: OSMPoint): OSMPoint {
    fun depth(p: OSMPoint): Double {
        var inside = false
        var minSq = Double.MAX_VALUE
        for (ring in rings) {
            if (ring.isEmpty()) continue
            var a = ring[ring.size - 1]
            for (b in ring) {
                if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
                val dx = b.x - a.x
                val dy = b.y - a.y
                val len = dx * dx + dy * dy
                val t = if (len > 0) max(0.0, min(1.0, ((p.x - a.x) * dx + (p.y - a.y) * dy) / len)) else 0.0
                val ex = p.x - (a.x + t * dx)
                val ey = p.y - (a.y + t * dy)
                minSq = min(minSq, ex * ex + ey * ey)
                a = b
            }
        }
        return (if (inside) 1 else -1) * sqrt(minSq)
    }
    var minX = Double.MAX_VALUE
    var minY = Double.MAX_VALUE
    var maxX = -Double.MAX_VALUE
    var maxY = -Double.MAX_VALUE
    for (ring in rings) for (p in ring) {
        minX = min(minX, p.x); minY = min(minY, p.y); maxX = max(maxX, p.x); maxY = max(maxY, p.y)
    }
    val w = maxX - minX
    val h = maxY - minY
    var best = centroid
    var bestDepth = max(depth(centroid), 0.0) * 1.25
    val n = 8
    for (i in 0 until n) for (j in 0 until n) {
        val p = OSMPoint(minX + w * (i + 0.5) / n, minY + h * (j + 0.5) / n)
        val d = depth(p)
        if (d > bestDepth) {
            best = p
            bestDepth = d
        }
    }
    return best
}

/** Cached per-object drawing information in map coordinates (obj.shapeLayers) */
class ObjectShapes {
    class Stroke(val path: Path, val ref: OSMPoint, val color: Int, val width: Double, val cap: LineCap, val dash: List<Double>?, val z: Int) {
        /** dash effect in path units, valid for dashScale */
        var dashEffect: DashPathEffect? = null
        var dashScale = 0.0
    }
    class Fill(val path: Path, val ref: OSMPoint, val color: Int, val z: Int)
    class Icon(val pos: OSMPoint, val iconName: String?, val tint: Int, val genericBox: Boolean, val boxColor: Int)
    class Label(val pos: OSMPoint, val texts: List<String>, val isNode: Boolean, val offsetX: Double)
    class Direction(val pos: OSMPoint, val heading: Double, val arcWidth: Double)
    class Halo(val pos: OSMPoint, val size: Double)
    class TurnIcon(val pos: OSMPoint, val imageName: String)

    val strokes = ArrayList<Stroke>()
    val fills = ArrayList<Fill>()
    var icon: Icon? = null
    val labels = ArrayList<Label>()
    val directions = ArrayList<Direction>()
    var halo: Halo? = null
    val turnIcons = ArrayList<TurnIcon>()
    /** outline used for label fitting (map coords relative to ref, scaled by PATH_SCALING) */
    var outline: OsmPath? = null
    var outlineRef: OSMPoint = OSMPoint.zero
}

class EditorDraw(private val layer: EditorMapLayer) {
    private val density get() = layer.resources.displayMetrics.density
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val tmpPath = Path()
    private val tmpMatrix = Matrix()

    companion object {
        const val Z_OCEAN = 1
        const val Z_AREA = 2
        const val Z_HALO = 3
        const val Z_CASING = 4
        const val Z_LINE = 5
        const val Z_TEXT = 6
        const val Z_ARROW = 7
        const val Z_NODE = 8
        const val Z_TURN = 9
        const val Z_HIGHLIGHT_WAY = 12
        const val Z_HIGHLIGHT_NODE = 13
        const val Z_HIGHLIGHT_ARROW = 14

        fun capOf(c: LineCap) = when (c) {
            LineCap.butt -> Paint.Cap.BUTT
            LineCap.round -> Paint.Cap.ROUND
            LineCap.square -> Paint.Cap.SQUARE
        }

        private fun houseNumberForObjectTags(tags: Map<String, String>): String? {
            val houseNumber = tags["addr:housenumber"] ?: return null
            val unit = tags["addr:unit"]
            return if (unit != null) "$houseNumber/$unit" else houseNumber
        }

        fun toAndroidPath(p: OsmPath): Path {
            val path = Path()
            for (sp in p.subpaths) {
                if (sp.isEmpty()) continue
                path.moveTo(sp[0].x.toFloat(), sp[0].y.toFloat())
                for (i in 1 until sp.size) path.lineTo(sp[i].x.toFloat(), sp[i].y.toFloat())
            }
            return path
        }
    }

    private val dark get() = false

    // MARK: Shape construction (getShapeLayers)

    private fun shapesFor(obj: OsmBaseObject): ObjectShapes {
        (obj.shapeLayers as? ObjectShapes)?.let { return it }
        val shapes = ObjectShapes()
        val renderInfo = obj.renderInfo
        val owner = layer.owner

        if (obj is OsmNode) nodeShapes(obj, shapes)

        val isWayOrMultipolygon = obj is OsmWay || obj.isRelation()?.isMultipolygon() == true
        val isArea = obj.geometry() == GEOMETRY.AREA && renderInfo.areaColor != null && !obj.isCoastline()
        val pathRef = if (isWayOrMultipolygon) (if (isArea) obj.shapePathForObject() else obj.linePathForObject()) else null
        if (pathRef != null) {
            val (osmPath, refPoint) = pathRef
            val path = toAndroidPath(osmPath)
            shapes.outline = osmPath
            shapes.outlineRef = refPoint
            // casing
            val casingColor = renderInfo.casingColor
            if (renderInfo.casingWidth > renderInfo.lineWidth && casingColor != null) {
                shapes.strokes.add(ObjectShapes.Stroke(path, refPoint, casingColor.argb(dark), renderInfo.casingWidth,
                    renderInfo.casingCap, renderInfo.casingDashPattern, Z_CASING))
                // halo for streets that don't have a name
                if (!isArea && owner.useNoNameRoadHalo() && (obj as? OsmWay)?.needsNoNameHighlight() == true) {
                    shapes.strokes.add(ObjectShapes.Stroke(path, refPoint, Color.RED, renderInfo.lineWidth + 4, LineCap.butt, null, Z_HALO))
                }
            }
            // halo for modified objects
            if (owner.useModifiedObjectHalo() && obj.isModified) {
                shapes.strokes.add(ObjectShapes.Stroke(path, refPoint, ModifiedObjectHaloColor.argb(), renderInfo.lineWidth + 6, LineCap.butt, null, Z_HALO))
                if (isArea) shapes.fills.add(ObjectShapes.Fill(path, refPoint, ModifiedObjectHaloColor.withAlpha(0.15).argb(), Z_HALO))
            }
            // way line
            var lineWidth = renderInfo.lineWidth
            if (lineWidth == 0.0) lineWidth = 2.0
            shapes.strokes.add(ObjectShapes.Stroke(path, refPoint, (renderInfo.lineColor ?: RGBAColor.white).argb(dark), lineWidth,
                renderInfo.lineCap, renderInfo.lineDashPattern, Z_LINE))
            // area fill
            val areaColor = renderInfo.areaColor
            if (isArea && areaColor != null) {
                val alpha = if (obj.tags["landuse"] != null) 0.15 else 0.25
                shapes.fills.add(ObjectShapes.Fill(path, refPoint, areaColor.withAlpha(alpha).argb(dark), Z_AREA))
            }
        }

        // Names: use object name, or address if no name
        if (obj.geometry() == GEOMETRY.AREA) {
            val houseNumber = houseNumberForObjectTags(obj.tags)
            val name = obj.givenName() ?: houseNumber
            if (name != null) {
                var pt = MapTransform.mapPoint(obj.centerPoint())
                if (obj is OsmWay && obj.nodes.size > 5) {
                    pt = labelPoint(listOf(obj.nodes.map { MapTransform.mapPoint(it.latLon) }), pt)
                } else if (obj is OsmRelation && obj.isMultipolygon()) {
                    val loops = obj.buildMultipolygonRepairing(true)
                    if (loops.isNotEmpty()) pt = labelPoint(loops.map { l -> l.map { MapTransform.mapPoint(it.latLon) } }, pt)
                }
                val labels = mutableListOf(name)
                if (houseNumber != null && houseNumber != name) labels.add(houseNumber)
                shapes.labels.add(ObjectShapes.Label(pt, labels, false, 0.0))
            }
        }

        // Turn Restrictions
        val rel = obj.isRelation()
        if (owner.useTurnRestrictions() && rel != null && rel.isRestriction()) {
            for (viaMember in rel.members(byRole = "via")) {
                val via = viaMember.obj ?: continue
                if (via !is OsmNode && via !is OsmWay) continue
                val pt = MapTransform.mapPoint(via.selectionPoint())
                val image = if (viaMember.isWay() && obj.tags["restriction"] == "no_u_turn") "no_u_turn" else "restriction_sign"
                shapes.turnIcons.add(ObjectShapes.TurnIcon(pt, image))
            }
        }
        obj.shapeLayers = shapes
        return shapes
    }

    private fun nodeShapes(node: OsmNode, shapes: ObjectShapes) {
        directionShapes(node, shapes)
        val pt = MapTransform.mapPoint(node.latLon)
        var drawRef = true
        val isModifiedNodeInWay = node.isModified && node.wayCount > 0 && !node.hasInterestingTags()
        val feature = if (isModifiedNodeInWay) null else PresetsDatabase.shared.presetFeatureMatching(
            node.tags, node.geometry(), AppEnvironment.currentRegion, includeNSI = false,
        )
        var iconName = feature?.iconName
        if (iconName != null && Icons.poiIcon(iconName, 16) == null) iconName = null
        if (iconName == null) {
            val poiList = listOf("amenity", "highway", "name")
            if ((feature != null && feature.featureID != "point") || poiList.any { node.tags[it] != null }) iconName = "maki-marker-stroked"
        }
        val color = layer.defaultColor(node)
        if (iconName != null) {
            shapes.icon = ObjectShapes.Icon(pt, iconName, (color ?: RGBAColor.black).argb(), false, 0)
        } else if (!isModifiedNodeInWay) {
            val houseNumber = if (color != null) null else houseNumberForObjectTags(node.tags)
            if (houseNumber != null) {
                shapes.labels.add(ObjectShapes.Label(pt, listOf(houseNumber), true, 0.0))
                drawRef = false
            } else {
                shapes.icon = ObjectShapes.Icon(pt, null, 0, true, (color ?: RGBAColor.black).argb())
            }
        }
        if (drawRef) {
            val ref = node.tags["ref"] ?: node.tags["addr:housenumber"]
            if (ref != null && !isUUID(ref)) shapes.labels.add(ObjectShapes.Label(pt, listOf(ref), true, 12.0))
        }
        if (layer.owner.useModifiedObjectHalo() && node.isModified) {
            val haloSize = if (isModifiedNodeInWay) NodeHighlightRadius * 2 + 4 else MinIconSizeInPixels + 6
            shapes.halo = ObjectShapes.Halo(pt, haloSize)
        }
    }

    private fun isUUID(s: String) = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$").matches(s)

    private fun directionShapes(node: OsmNode, shapes: ObjectShapes) {
        val pt = MapTransform.mapPoint(node.latLon)
        val dir = node.direction
        if (dir != null) {
            shapes.directions.add(ObjectShapes.Direction(pt, (dir.second.direction - 90).toDouble(), (if (dir.second.arcWidth != 0) dir.second.arcWidth else 55).toDouble()))
            return
        }
        val highway = node.tags["highway"] ?: return
        val directionValue = when (highway) {
            "traffic_signals" -> node.tags["traffic_signals:direction"]
            "stop", "give_way" -> node.tags["direction"]
            else -> null
        } ?: return
        val isForward = directionValue == "forward"
        val isBackward = directionValue == "backward"
        val isAll = directionValue == "all"
        if (!(isForward || isBackward || directionValue == "both" || isAll)) return
        val wayList = layer.mapData.waysContaining(node).filter { it.tags["highway"] != null }
        if (wayList.isEmpty()) return
        if (wayList.size > 1 && !isAll) return
        for (way in wayList) {
            val pos = way.nodes.indexOfFirst { it === node }
            fun facing(second: Int) {
                if (second < 0 || second >= way.nodes.size) return
                val p1 = MapTransform.mapPoint(node.latLon)
                val p2 = MapTransform.mapPoint(way.nodes[second].latLon)
                val angle = atan2(p2.y - p1.y, p2.x - p1.x)
                var direction = 90 + (angle * 180 / PI).roundToInt()
                if (direction < 0) direction += 360
                val d = NodeDirection(direction)
                shapes.directions.add(ObjectShapes.Direction(pt, (d.direction - 90).toDouble(), 55.0))
            }
            if (!isForward) facing(max(pos, 0) + 1)
            if (!isBackward) facing(max(pos, 0) - 1)
        }
    }

    // MARK: Drawing

    private class DrawOp(val z: Int, val draw: (Canvas) -> Unit)

    fun draw(canvas: Canvas) {
        val vp = layer.viewPort
        val mt = vp.mapTransform
        val t = mt.transform
        val whiteText = layer.whiteText
        val foreColor = if (whiteText) Color.WHITE else Color.BLACK
        val backColor = if (whiteText) Color.argb(77, 0, 0, 0) else Color.argb(77, 255, 255, 255)
        val ops = ArrayList<DrawOp>(4096)
        val viewRect = vp.screenBounds

        canvas.save()
        canvas.translate(layer.width / 2f, layer.height / 2f)
        canvas.scale(density, density)
        mt.birdsEye()?.let { (distance, rotation) ->
            val camera = android.graphics.Camera()
            camera.setLocation(0f, 0f, (-distance / 72).toFloat())
            camera.rotateX((-rotation * 180 / PI).toFloat())
            val m = Matrix()
            camera.getMatrix(m)
            canvas.concat(m)
        }

        // Cached paths are drawn through a per-object matrix rather than copied to screen
        // coordinates each frame: no per-frame allocations, and the GPU can reuse a path's
        // geometry between frames while panning.
        val pathScale = mt.scale() / PATH_SCALING // screen points per path unit
        val la = (t.a / PATH_SCALING).toFloat()
        val lb = (t.b / PATH_SCALING).toFloat()
        val lc = (t.c / PATH_SCALING).toFloat()
        val ld = (t.d / PATH_SCALING).toFloat()
        val matrixValues = FloatArray(9).also { it[8] = 1f }
        fun drawMapPath(c: Canvas, path: Path, ox: Float, oy: Float, paint: Paint) {
            matrixValues[0] = la; matrixValues[1] = lc; matrixValues[2] = ox
            matrixValues[3] = lb; matrixValues[4] = ld; matrixValues[5] = oy
            tmpMatrix.setValues(matrixValues)
            c.save()
            c.concat(tmpMatrix)
            c.drawPath(path, paint)
            c.restore()
        }

        val labelFont = 15f
        for (obj in layer.shownObjects) {
            val shapes = shapesFor(obj)
            for (f in shapes.fills) {
                val o = f.ref.withTransform(t)
                val ox = o.x.toFloat()
                val oy = o.y.toFloat()
                ops.add(DrawOp(f.z) { c ->
                    fillPaint.color = f.color
                    drawMapPath(c, f.path, ox, oy, fillPaint)
                })
            }
            for (s in shapes.strokes) {
                val o = s.ref.withTransform(t)
                val ox = o.x.toFloat()
                val oy = o.y.toFloat()
                ops.add(DrawOp(s.z) { c ->
                    strokePaint.color = s.color
                    strokePaint.strokeWidth = (s.width / pathScale).toFloat()
                    strokePaint.strokeCap = capOf(s.cap)
                    strokePaint.pathEffect = s.dash?.let { d ->
                        if (s.dashEffect == null || s.dashScale != pathScale) {
                            val intervals = d.map { (it / pathScale).toFloat() }.toFloatArray().let { if (it.size % 2 == 1) it + it else it }
                            s.dashEffect = DashPathEffect(intervals, 0f)
                            s.dashScale = pathScale
                        }
                        s.dashEffect
                    }
                    drawMapPath(c, s.path, ox, oy, strokePaint)
                    strokePaint.pathEffect = null
                })
            }
            shapes.halo?.let { h ->
                val p = mt.screenPoint(h.pos, birdsEye = false)
                ops.add(DrawOp(Z_HALO) { c ->
                    strokePaint.color = ModifiedObjectHaloColor.argb()
                    strokePaint.strokeWidth = 3f
                    c.drawCircle(p.x.toFloat(), p.y.toFloat(), (h.size / 2).toFloat(), strokePaint)
                })
            }
            for (d in shapes.directions) {
                val p = mt.screenPoint(d.pos, birdsEye = false)
                val screenAngle = mt.rotation() * 180 / PI
                ops.add(DrawOp(Z_NODE) { c ->
                    val r = 30f
                    val rect = RectF(p.x.toFloat() - r, p.y.toFloat() - r, p.x.toFloat() + r, p.y.toFloat() + r)
                    val path = Path()
                    path.moveTo(p.x.toFloat(), p.y.toFloat())
                    path.arcTo(rect, (d.heading - d.arcWidth / 2 + screenAngle).toFloat(), d.arcWidth.toFloat())
                    path.close()
                    fillPaint.color = Color.argb(128, 51, 51, 51)
                    c.drawPath(path, fillPaint)
                    strokePaint.color = Color.argb(128, 255, 255, 255)
                    strokePaint.strokeWidth = 1f
                    c.drawPath(path, strokePaint)
                })
            }
            shapes.icon?.let { icon ->
                val p = mt.screenPoint(icon.pos, birdsEye = false)
                ops.add(DrawOp(Z_NODE) { c -> drawNodeIcon(c, p, icon) })
            }
            var labelShown = false
            for (label in shapes.labels) {
                val p0 = mt.screenPoint(label.pos, birdsEye = false)
                for (text in label.texts) {
                    if (labelShown && !label.isNode) break
                    val layout = textLayout(text, foreColor, labelFont)
                    val w = layout.width + 6.0
                    val h = layout.height + 2.0
                    if (!label.isNode) {
                        if (!labelFitsInArea(obj, shapes, p0, w, h)) continue
                        labelShown = true
                    }
                    val cx = if (label.offsetX != 0.0) p0.x + label.offsetX + w / 2 else p0.x
                    val p = OSMPoint(cx, p0.y)
                    ops.add(DrawOp(Z_TEXT) { c -> drawLabel(c, layout, p, w, h, backColor) })
                    if (!label.isNode) break
                }
            }
            for (ti in shapes.turnIcons) {
                val p = mt.screenPoint(ti.pos, birdsEye = false)
                ops.add(DrawOp(Z_TURN) { c ->
                    val bmp = Icons.image(ti.imageName, (MinIconSizeInPixels * density).toInt()) ?: return@DrawOp
                    val s = MinIconSizeInPixels.toFloat()
                    c.drawBitmap(bmp, null, RectF(p.x.toFloat() - s / 2, p.y.toFloat() - s / 2, p.x.toFloat() + s / 2, p.y.toFloat() + s / 2), bitmapPaint)
                })
            }
        }

        highlightOps(ops, foreColor, backColor, viewRect)

        // ocean
        Ocean.oceanPath(layer.shownObjects, viewRect) { mt.screenPoint(it, birdsEye = false) }?.let { ocean ->
            val path = toAndroidPath(ocean)
            ops.add(DrawOp(Z_OCEAN) { c ->
                fillPaint.color = Ocean.oceanColor.argb()
                c.drawPath(path, fillPaint)
            })
        }

        // stable sort by z, preserving insertion order
        ops.sortWith(compareBy { it.z })
        for (op in ops) op.draw(canvas)

        drawBlinks(canvas)
        canvas.restore()
    }

    private fun drawNodeIcon(c: Canvas, p: OSMPoint, icon: ObjectShapes.Icon) {
        val s = MinIconSizeInPixels.toFloat()
        val x = p.x.toFloat()
        val y = p.y.toFloat()
        if (icon.genericBox) {
            // white circle with a small colored square
            fillPaint.color = Color.WHITE
            c.drawCircle(x, y, s / 2, fillPaint)
            strokePaint.color = Color.DKGRAY
            strokePaint.strokeWidth = 1f
            c.drawCircle(x, y, s / 2, strokePaint)
            strokePaint.color = icon.boxColor
            strokePaint.strokeWidth = 2f
            val q = (s / 4).roundToInt().toFloat()
            c.drawRect(x - s / 2 + q, y - s / 2 + q, x - s / 2 + q + (s / 2).roundToInt(), y - s / 2 + q + (s / 2).roundToInt(), strokePaint)
            return
        }
        fillPaint.color = Color.WHITE
        c.drawCircle(x, y, s / 2, fillPaint)
        strokePaint.color = Color.DKGRAY
        strokePaint.strokeWidth = 1f
        c.drawCircle(x, y, s / 2, strokePaint)
        val name = icon.iconName ?: return
        val padding = 4f
        val imageSize = s - padding * 2
        val bmp: Bitmap = Icons.poiIcon(name, (imageSize * density).toInt()) ?: return
        val iw = bmp.width / density
        val ih = bmp.height / density
        bitmapPaint.colorFilter = PorterDuffColorFilter(icon.tint, PorterDuff.Mode.SRC_IN)
        c.drawBitmap(bmp, null, RectF(x - iw / 2, y - ih / 2, x + iw / 2, y + ih / 2), bitmapPaint)
        bitmapPaint.colorFilter = null
    }

    private val layoutCache = android.util.LruCache<String, StaticLayout>(400)

    private fun textLayout(text: String, color: Int, size: Float): StaticLayout {
        val key = "$color|$text"
        layoutCache.get(key)?.let { return it }
        textPaint.color = color
        textPaint.textSize = size
        val maxW = 100
        var width = min(maxW, textPaint.measureText(text).toInt() + 1)
        var layout = StaticLayout.Builder.obtain(text, 0, text.length, TextPaint(textPaint), max(1, width)).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        while (layout.height >= width && width < 1600) {
            width *= 2
            layout = StaticLayout.Builder.obtain(text, 0, text.length, TextPaint(textPaint), width).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        }
        var w = 0f
        for (i in 0 until layout.lineCount) w = max(w, layout.getLineWidth(i))
        layout = StaticLayout.Builder.obtain(text, 0, text.length, TextPaint(textPaint), max(1, w.toInt() + 1)).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        layoutCache.put(key, layout)
        return layout
    }

    private fun drawLabel(c: Canvas, layout: StaticLayout, center: OSMPoint, w: Double, h: Double, backColor: Int) {
        val left = (center.x - w / 2).toFloat()
        val top = (center.y - h / 2).toFloat()
        fillPaint.color = backColor
        c.drawRect(left, top, (left + w).toFloat(), (top + h).toFloat(), fillPaint)
        c.save()
        c.translate(left + 3, top + 1)
        layout.draw(c)
        c.restore()
    }

    /** Check that the label box fits inside the object's area */
    private fun labelFitsInArea(obj: OsmBaseObject, shapes: ObjectShapes, center: OSMPoint, w: Double, h: Double): Boolean {
        val outline = shapes.outline ?: return true
        val mt = layer.viewPort.mapTransform
        val overflow = 0.9
        val rcMap = MapTransform.mapRect(obj.boundingBox)
        val rcScreen = mt.boundingScreenRect(rcMap)
        if (w >= overflow * rcScreen.width || h >= overflow * rcScreen.height) return false
        // test corners of the label (inflated) inside the screen-space outline
        val ref = shapes.outlineRef
        val rings = outline.subpaths.map { sp -> sp.map { mt.screenPoint(OSMPoint(ref.x + it.x / PATH_SCALING, ref.y + it.y / PATH_SCALING), birdsEye = false) } }
        val hw = w / (2 * overflow)
        val hh = h / (2 * overflow)
        val corners = listOf(OSMPoint(center.x + hw, center.y + hh), OSMPoint(center.x - hw, center.y + hh), OSMPoint(center.x + hw, center.y - hh), OSMPoint(center.x - hw, center.y - hh))
        return corners.all { pointInRings(it, rings) }
    }

    private fun pointInRings(p: OSMPoint, rings: List<List<OSMPoint>>): Boolean {
        var winding = 0
        for (sp in rings) {
            for (i in sp.indices) {
                val a = sp[i]
                val b = sp[(i + 1) % sp.size]
                val isLeft = (b.x - a.x) * (p.y - a.y) - (p.x - a.x) * (b.y - a.y)
                if (a.y <= p.y) {
                    if (b.y > p.y && isLeft > 0) winding++
                } else if (b.y <= p.y && isLeft < 0) {
                    winding--
                }
            }
        }
        return winding != 0
    }

    // MARK: Highlights (getShapeLayersForHighlights)

    private fun wayScreenPath(way: OsmWay): Path {
        val mt = layer.viewPort.mapTransform
        val path = Path()
        var first = true
        for (node in way.nodes) {
            val pt = mt.screenPoint(node.latLon, birdsEye = false)
            if (pt.x.isInfinite()) break
            if (first) {
                path.moveTo(pt.x.toFloat(), pt.y.toFloat())
                first = false
            } else {
                path.lineTo(pt.x.toFloat(), pt.y.toFloat())
            }
        }
        return path
    }

    /** Invoke block for each screen-clipped segment of the way */
    private fun invokeAlongScreenClippedWay(way: OsmWay, viewRect: OSMRect, block: (OSMPoint, OSMPoint, Boolean, Boolean) -> Boolean) {
        val mt = layer.viewPort.mapTransform
        var prevInside = false
        var prev = OSMPoint.zero
        var first = true
        for (node in way.nodes) {
            val pt = mt.screenPoint(node.latLon, birdsEye = false)
            val inside = viewRect.containsPoint(pt)
            if (first) {
                first = false
                prev = pt
                prevInside = inside
                continue
            }
            var cross: List<OSMPoint> = emptyList()
            var skip = false
            if (!(prevInside && inside)) {
                cross = Ocean.clipLineToRect(prev, pt, viewRect)
                if (cross.isEmpty()) skip = true
            }
            if (!skip) {
                val p1 = if (prevInside) prev else cross[0]
                val p2 = if (inside) pt else cross.last()
                if (!block(p1, p2, !prevInside, !inside)) break
            }
            prev = pt
            prevInside = inside
        }
    }

    private fun invokeAlongWay(way: OsmWay, viewRect: OSMRect, initialOffset: Double, interval: Double, block: (OSMPoint, OSMPoint) -> Unit) {
        var offset = initialOffset
        invokeAlongScreenClippedWay(way, viewRect) { p1, p2, isEntry, _ ->
            if (isEntry) offset = initialOffset
            var dx = p2.x - p1.x
            var dy = p2.y - p1.y
            val len = hypot(dx, dy)
            dx /= len
            dy /= len
            while (offset < len) {
                block(OSMPoint(p1.x + offset * dx, p1.y + offset * dy), OSMPoint(dx, dy))
                offset += interval
            }
            offset -= len
            true
        }
    }

    private fun arrowPath(loc: OSMPoint, dir: OSMPoint, isReversed: Boolean): Path {
        val width = 5.0
        val len = if (isReversed) -15.0 else 15.0
        val p1 = OSMPoint(loc.x - dir.x * len + dir.y * width, loc.y - dir.y * len - dir.x * width)
        val p2 = OSMPoint(loc.x - dir.x * len - dir.y * width, loc.y - dir.y * len + dir.x * width)
        return Path().apply {
            moveTo(p1.x.toFloat(), p1.y.toFloat())
            lineTo(loc.x.toFloat(), loc.y.toFloat())
            lineTo(p2.x.toFloat(), p2.y.toFloat())
            lineTo((loc.x - dir.x * len * 0.5).toFloat(), (loc.y - dir.y * len * 0.5).toFloat())
            close()
        }
    }

    private fun pathClippedToViewRect(way: OsmWay, viewRect: OSMRect): Pair<List<OSMPoint>, Double>? {
        val points = ArrayList<OSMPoint>()
        var length = 0.0
        invokeAlongScreenClippedWay(way, viewRect) { p1, p2, _, isExit ->
            if (points.isEmpty()) points.add(p1)
            points.add(p2)
            length += hypot(p1.x - p2.x, p1.y - p2.y)
            !isExit
        }
        if (points.isEmpty()) return null
        if (points.last().x - points.first().x < 0) points.reverse()
        return Pair(points, length)
    }

    private fun highlightOps(ops: MutableList<DrawOp>, foreColor: Int, backColor: Int, viewRect: OSMRect) {
        val mt = layer.viewPort.mapTransform
        val selectedNode = layer.selectedNode
        val selectedWay = layer.selectedWay
        val selectedRelation = layer.selectedRelation
        val wayColor = RGBAColor(0.2, 1.0, 0.4, 1.0).argb()
        val nodeInWayColor = Color.CYAN
        val selectedNodeColor = Color.YELLOW
        val relationColor = RGBAColor(66 / 255.0, 188 / 255.0, 244 / 255.0, 1.0).argb()

        val highlights = LinkedHashSet<OsmBaseObject>()
        selectedNode?.let { highlights.add(it) }
        selectedWay?.let { highlights.add(it) }
        selectedRelation?.let { highlights.addAll(it.allMemberObjects()) }

        for (obj in highlights) {
            val selected = obj === selectedNode || obj === selectedWay
            if (obj is OsmWay) {
                val path = wayScreenPath(obj)
                val lineWidth = obj.renderInfo.lineWidth + 2
                val color = if (selected) wayColor else relationColor
                ops.add(DrawOp(Z_HIGHLIGHT_WAY) { c ->
                    strokePaint.color = color
                    strokePaint.strokeWidth = lineWidth.toFloat()
                    strokePaint.strokeCap = Paint.Cap.BUTT
                    c.drawPath(path, strokePaint)
                })
                // Turn restrictions
                if (layer.owner.useTurnRestrictions()) {
                    for (relation in obj.parentRelations) {
                        if (!relation.isRestriction() || relation.member(byRole = "from")?.obj !== obj) continue
                        if (selectedNode != null && relation.member(byRole = "via")?.obj !== selectedNode) continue
                        for (member in relation.members) {
                            val way = member.obj as? OsmWay ?: continue
                            val turnPath = wayScreenPath(way)
                            val color2 = when {
                                member.obj === obj && member.role != "to" -> Color.argb(191, 0, 0, 0)
                                relation.tags["restriction"]?.startsWith("only_") == true -> Color.argb(191, 0, 0, 255)
                                relation.tags["restriction"]?.startsWith("no_") == true -> Color.argb(191, 255, 0, 0)
                                else -> Color.argb(191, 255, 128, 0)
                            }
                            val dashed = (member.role == "to" && member.obj === obj) || (member.role == "via" && member.isWay())
                            val w = (way.renderInfo.lineWidth + 6) * layer.highwayScale
                            ops.add(DrawOp(Z_HALO) { c ->
                                strokePaint.color = color2
                                strokePaint.strokeWidth = w.toFloat()
                                strokePaint.strokeCap = Paint.Cap.ROUND
                                if (dashed) strokePaint.pathEffect = DashPathEffect(floatArrayOf((10 * layer.highwayScale).toFloat(), (10 * layer.highwayScale).toFloat()), 0f)
                                c.drawPath(turnPath, strokePaint)
                                strokePaint.pathEffect = null
                            })
                        }
                    }
                }
                // draw nodes of way
                if (obj === selectedWay) {
                    for (node in obj.nodeSet()) {
                        val p = mt.screenPoint(node.latLon, birdsEye = false)
                        val isSel = node === selectedNode
                        val interesting = node.hasInterestingTags()
                        ops.add(DrawOp(Z_HIGHLIGHT_NODE + if (isSel) 1 else 0) { c ->
                            val r = NodeHighlightRadius.toFloat()
                            strokePaint.strokeWidth = 3f
                            strokePaint.setShadowLayer(2f, 0f, 0f, Color.argb(128, 0, 0, 0))
                            strokePaint.color = if (isSel) selectedNodeColor else nodeInWayColor
                            if (interesting) {
                                c.drawRect(p.x.toFloat() - r, p.y.toFloat() - r, p.x.toFloat() + r, p.y.toFloat() + r, strokePaint)
                            } else {
                                c.drawCircle(p.x.toFloat(), p.y.toFloat(), r, strokePaint)
                            }
                            strokePaint.clearShadowLayer()
                        })
                    }
                }
            } else if (obj is OsmNode) {
                val p = mt.screenPoint(obj.latLon, birdsEye = false)
                ops.add(DrawOp(Z_HIGHLIGHT_NODE) { c ->
                    val s = (MinIconSizeInPixels / 2 + 3).toFloat()
                    strokePaint.color = if (selected) Color.GREEN else Color.WHITE
                    strokePaint.strokeWidth = 2f
                    c.drawRect(p.x.toFloat() - s, p.y.toFloat() - s, p.x.toFloat() + s, p.y.toFloat() + s, strokePaint)
                })
            }
        }

        // Arrow heads and street names
        var nameLimit = 15
        val nameSet = HashSet<String>()
        for (obj in layer.shownObjects) {
            val way = obj as? OsmWay ?: continue
            val isHighlight = highlights.contains(way)
            if (way.isOneWay != ONEWAY.NONE || isHighlight) {
                val z = if (isHighlight) Z_HIGHLIGHT_ARROW else Z_ARROW
                val isReversed = way.isOneWay == ONEWAY.BACKWARD
                invokeAlongWay(way, viewRect, 50.0, 100.0) { loc, dir ->
                    val path = arrowPath(loc, dir, isReversed)
                    ops.add(DrawOp(z) { c -> drawArrow(c, path, Color.BLACK) })
                }
                if (way.allowsBicycleContraflow()) {
                    val offset = if (isReversed) 50 + 45.0 else 50 - 45.0
                    invokeAlongWay(way, viewRect, offset, 100.0) { loc, dir ->
                        val path = arrowPath(loc, dir, !isReversed)
                        ops.add(DrawOp(z) { c -> drawArrow(c, path, Color.rgb(0, 122, 255)) })
                    }
                }
            }
            // street names
            if (nameLimit > 0) {
                val parentRelation = way.parentRelations.firstOrNull { it.isBoundary() || it.isWaterway() }
                if (!way.isArea() || parentRelation != null) {
                    val name = way.givenName() ?: parentRelation?.givenName()
                    if (name != null && !nameSet.contains(name) && way.nodes.size >= 2) {
                        val clipped = pathClippedToViewRect(way, viewRect)
                        if (clipped != null && clipped.second >= name.length * Pixels_Per_Character) {
                            textPaint.textSize = 15f
                            val textWidth = textPaint.measureText(name)
                            if (textWidth + 8 < clipped.second) {
                                val pts = clipped.first
                                val path = Path().apply {
                                    moveTo(pts[0].x.toFloat(), pts[0].y.toFloat())
                                    for (i in 1 until pts.size) lineTo(pts[i].x.toFloat(), pts[i].y.toFloat())
                                }
                                val hOffset = ((clipped.second - textWidth) / 2).toFloat()
                                ops.add(DrawOp(Z_HIGHLIGHT_ARROW) { c -> drawTextOnPath(c, name, path, hOffset, textWidth, foreColor, backColor) })
                                nameLimit -= 1
                                nameSet.add(name)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun drawArrow(c: Canvas, path: Path, color: Int) {
        fillPaint.color = color
        c.drawPath(path, fillPaint)
        strokePaint.color = Color.WHITE
        strokePaint.strokeWidth = 0.5f
        strokePaint.strokeCap = Paint.Cap.BUTT
        c.drawPath(path, strokePaint)
    }

    private fun drawTextOnPath(c: Canvas, text: String, path: Path, hOffset: Float, textWidth: Float, foreColor: Int, backColor: Int) {
        textPaint.textSize = 15f
        val fm = textPaint.fontMetrics
        // background band along the path where the glyphs go
        val measure = android.graphics.PathMeasure(path, false)
        val band = Path()
        measure.getSegment(hOffset, hOffset + textWidth, band, true)
        strokePaint.color = backColor
        strokePaint.strokeWidth = (fm.descent - fm.ascent)
        strokePaint.strokeCap = Paint.Cap.BUTT
        c.save()
        val baselineOffset = 3f
        // shift band to be centered on glyphs
        c.drawPath(band, strokePaint)
        c.restore()
        textPaint.color = foreColor
        c.drawTextOnPath(text, path, hOffset, -(fm.ascent + fm.descent) / 2 + baselineOffset - 3f, textPaint)
    }

    // MARK: Blink overlays

    private fun drawBlinks(c: Canvas) {
        val mt = layer.viewPort.mapTransform
        val phase = ((System.nanoTime() / 1e9) % 0.6) / 0.6 * 16
        val list = listOfNotNull(layer.currentBlink) + layer.closeAreaBlinks
        for (blink in list) {
            val pts = blink.provider(mt)
            if (pts.isEmpty()) continue
            val path = Path()
            if (blink.isCircle) {
                path.addCircle(pts[0].x.toFloat(), pts[0].y.toFloat(), 10f, Path.Direction.CW)
            } else {
                path.moveTo(pts[0].x.toFloat(), pts[0].y.toFloat())
                for (i in 1 until pts.size) path.lineTo(pts[i].x.toFloat(), pts[i].y.toFloat())
            }
            strokePaint.strokeWidth = 3f
            strokePaint.strokeCap = Paint.Cap.BUTT
            strokePaint.color = Color.BLACK
            c.drawPath(path, strokePaint)
            strokePaint.color = blink.color.argb()
            strokePaint.pathEffect = DashPathEffect(floatArrayOf(4f, 4f), (-phase).toFloat())
            c.drawPath(path, strokePaint)
            strokePaint.pathEffect = null
        }
    }

    @Suppress("unused")
    private fun unusedLatLon(l: LatLon) = l
}
