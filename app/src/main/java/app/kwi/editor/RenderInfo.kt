// Port of Shared/EditorLayer/RenderInfo.swift and iD/Style.swift

package app.kwi.editor

import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmRelation
import app.kwi.osm.OsmTags
import app.kwi.osm.OsmWay
import kotlin.math.max

private const val RenderInfoMaxPriority = (33 + 1) * 3

/** Platform-neutral color with an optional dark-mode variant (UIColor with dynamicProvider) */
data class RGBAColor(val r: Double, val g: Double, val b: Double, val a: Double, val dark: RGBAColor? = null) {
    fun withAlpha(alpha: Double) = RGBAColor(r, g, b, alpha, dark?.copy(a = alpha))

    fun resolved(darkMode: Boolean): RGBAColor = if (darkMode && dark != null) dark else this

    /** Android ARGB int */
    fun argb(darkMode: Boolean = false): Int {
        val c = resolved(darkMode)
        fun ch(v: Double) = (v.coerceIn(0.0, 1.0) * 255 + 0.5).toInt()
        return (ch(c.a) shl 24) or (ch(c.r) shl 16) or (ch(c.g) shl 8) or ch(c.b)
    }

    companion object {
        val white = RGBAColor(1.0, 1.0, 1.0, 1.0)
        val black = RGBAColor(0.0, 0.0, 0.0, 1.0)
        val red = RGBAColor(1.0, 0.0, 0.0, 1.0)
        val green = RGBAColor(0.0, 1.0, 0.0, 1.0)
        val blue = RGBAColor(0.0, 0.0, 1.0, 1.0)
        val yellow = RGBAColor(1.0, 1.0, 0.0, 1.0)
        val cyan = RGBAColor(0.0, 1.0, 1.0, 1.0)
        val magenta = RGBAColor(1.0, 0.0, 1.0, 1.0)
        val orange = RGBAColor(1.0, 0.5, 0.0, 1.0)
        val purple = RGBAColor(0.5, 0.0, 0.5, 1.0)
        val gray = RGBAColor(0.5, 0.5, 0.5, 1.0)
        val lightGray = RGBAColor(2 / 3.0, 2 / 3.0, 2 / 3.0, 1.0)
        val darkGray = RGBAColor(1 / 3.0, 1 / 3.0, 1 / 3.0, 1.0)
        val clear = RGBAColor(0.0, 0.0, 0.0, 0.0)

        fun fromArgb(c: Int) = RGBAColor(
            ((c shr 16) and 0xff) / 255.0,
            ((c shr 8) and 0xff) / 255.0,
            (c and 0xff) / 255.0,
            ((c ushr 24) and 0xff) / 255.0,
        )
    }
}

/** lighten colors for dark mode */
fun DynamicColor(r: Double, g: Double, b: Double, alpha: Double): RGBAColor {
    val delta = 0.3
    val dark = RGBAColor(r * (1 - delta) + delta, g * (1 - delta) + delta, b * (1 - delta) + delta, alpha)
    return RGBAColor(r, g, b, alpha, dark)
}

enum class LineCap { butt, round, square }

class RenderInfo(
    var key: String = "",
    var value: String? = null,
    var lineColor: RGBAColor? = RGBAColor.white,
    var lineOpacity: Double = 1.0,
    var lineWidth: Double = 1.0,
    var lineCap: LineCap = LineCap.round,
    var lineDashPattern: List<Double>? = null,
    var casingColor: RGBAColor? = null,
    var casingOpacity: Double = 1.0,
    var casingWidth: Double = 0.0,
    var casingCap: LineCap = LineCap.butt,
    var casingDashPattern: List<Double>? = null,
    var areaColor: RGBAColor? = null,
) {
    var renderPriority = 0
    var isAddressPoint = false

    override fun toString() = "RenderInfo: $key=${value ?: ""}"

    fun isDefault(): Boolean =
        lineColor == RGBAColor.white && lineOpacity == 1.0 && lineWidth == 1.0 && lineCap == LineCap.round &&
            lineDashPattern == null && casingColor == null && casingOpacity == 1.0 && casingWidth == 0.0 &&
            casingCap == LineCap.butt && casingDashPattern == null && areaColor == null

    /** The priority is a small integer bounded by RenderInfoMaxPriority, cached in renderPriority */
    fun computeRenderPriority(obj: OsmBaseObject): Int {
        if (renderPriority != 0) return renderPriority
        var priority: Int = if (obj.isModified) {
            33
        } else {
            when {
                key == "natural" && value == "coastline" -> 32
                key == "natural" && value == "water" -> 31
                key == "waterway" && value == "riverbank" -> 30
                key == "landuse" -> 29
                key == "highway" && value == "motorway" -> 29
                key == "highway" && value == "trunk" -> 28
                key == "highway" && value == "motorway_link" -> 27
                key == "highway" && value == "primary" -> 26
                key == "highway" && value == "trunk_link" -> 25
                key == "highway" && value == "secondary" -> 24
                key == "highway" && value == "tertiary" -> 23
                key == "railway" -> 22
                key == "highway" && value == "primary_link" -> 21
                key == "highway" && value == "residential" -> 20
                key == "highway" && value == "raceway" -> 19
                key == "highway" && value == "secondary_link" -> 18
                key == "highway" && value == "tertiary_link" -> 17
                key == "highway" && value == "living_street" -> 16
                key == "highway" && value == "road" -> 15
                key == "highway" && value == "unclassified" -> 14
                key == "highway" && value == "service" -> 13
                key == "highway" && value == "bus_guideway" -> 12
                key == "highway" && value == "track" -> 11
                key == "building" -> 10
                key == "highway" && value == "cycleway" -> 9
                key == "highway" && value in setOf("pedestrian", "path", "footway", "steps") -> 8
                key == "highway" && value == "bridleway" -> 7
                key == "highway" && value == "construction" -> 5
                key == "highway" && value == "proposed" -> 4
                key == "highway" -> 3
                else -> if (isAddressPoint) 1 else 2
            }
        }
        val bonus = when {
            obj is OsmWay || (obj as? OsmRelation)?.isMultipolygon() == true -> 2
            obj is OsmRelation -> 1
            else -> 0
        }
        priority = 3 * priority + bonus
        return priority
    }

    companion object {
        fun forObject(obj: OsmBaseObject): RenderInfo {
            var tags = obj.tags
            // if the object is part of a rendered relation then inherit that relation's tags
            if (obj is OsmWay && !obj.hasInterestingTags()) {
                obj.parentRelations.firstOrNull { it.isBoundary() }?.let { tags = it.tags }
            }
            val renderInfo = style(tags)
            val isDefault = renderInfo.isDefault()

            // adjust things for improved visibility
            renderInfo.lineWidth = 2 * renderInfo.lineWidth
            renderInfo.casingWidth = 2 * renderInfo.casingWidth
            renderInfo.lineDashPattern = renderInfo.lineDashPattern?.map { it * 0.5 }
            renderInfo.casingDashPattern = renderInfo.casingDashPattern?.map { it * 0.5 }
            if (renderInfo.casingColor == null) {
                renderInfo.casingColor = RGBAColor.black
                renderInfo.casingWidth = renderInfo.lineWidth + 1
            } else if (renderInfo.casingDashPattern != null) {
                renderInfo.casingWidth = max(renderInfo.casingWidth, renderInfo.lineWidth + 4)
            } else if (renderInfo.lineWidth >= renderInfo.casingWidth) {
                renderInfo.casingWidth = renderInfo.lineWidth + 1
            }

            // combine opacity with color's alpha channel
            renderInfo.lineColor?.let { renderInfo.lineColor = it.withAlpha(it.a * renderInfo.lineOpacity) }
            renderInfo.casingColor?.let { renderInfo.casingColor = it.withAlpha(it.a * renderInfo.casingOpacity) }

            // check if it is an address point
            if (isDefault && obj is OsmNode && tags.isNotEmpty() &&
                tags.keys.firstOrNull { OsmTags.IsInterestingKey(it) && !it.startsWith("addr:") } == null
            ) {
                renderInfo.isAddressPoint = true
            }
            renderInfo.renderPriority = renderInfo.computeRenderPriority(obj)
            return renderInfo
        }

        fun sortByPriority(list: List<OsmBaseObject>, keepingFirst: Int): List<OsmBaseObject> {
            val k = keepingFirst
            val listCount = list.size
            val countOfPriority = IntArray(RenderInfoMaxPriority)
            for (obj in list) countOfPriority[(RenderInfoMaxPriority - 1) - obj.renderInfo.renderPriority] += 1
            var max = listCount
            for (i in 1 until RenderInfoMaxPriority) {
                val prevSum = countOfPriority[i - 1]
                val newSum = countOfPriority[i] + prevSum
                countOfPriority[i] = newSum
                if (max == listCount && (prevSum >= k || newSum >= 2 * k)) max = prevSum
            }
            if (list.isEmpty()) return emptyList()
            val output = arrayOfNulls<OsmBaseObject>(max)
            for (obj in list) {
                val index = (RenderInfoMaxPriority - 1) - obj.renderInfo.renderPriority
                val dest = countOfPriority[index] - 1
                countOfPriority[index] = dest
                if (dest < max) output[dest] = obj
            }
            @Suppress("UNCHECKED_CAST")
            return output.toList() as List<OsmBaseObject>
        }

        // MARK: iD Style

        private val primaries = listOf(
            "building", "highway", "railway", "waterway", "aeroway", "aerialway",
            "piste:type", "boundary", "power", "amenity", "natural", "landuse",
            "leisure", "military", "place", "man_made", "route", "attraction",
            "roller_coaster", "building:part", "indoor",
        )
        private val statuses = listOf(
            "proposed", "planned", "construction", "disused", "abandoned", "was",
            "dismantled", "razed", "demolished", "destroyed", "removed", "obliterated", "intermittent",
        )
        private val osmPathHighwayTagValues = setOf("path", "footway", "cycleway", "bridleway", "pedestrian", "corridor", "steps")
        private val osmPavedTags = mapOf(
            "surface" to setOf("paved", "asphalt", "concrete", "chipseal", "concrete:lanes", "concrete:plates"),
            "tracktype" to setOf("grade1"),
        )
        private val osmSemipavedTags = mapOf(
            "surface" to setOf("cobblestone", "cobblestone:flattened", "unhewn_cobblestone", "sett", "paving_stones", "metal", "wood"),
        )

        fun style(tags: Map<String, String>): RenderInfo {
            var primary: String? = null
            var primaryValue: String? = null
            var status: String? = null
            var surface: String? = null

            for (key in primaries) {
                val v = tags[key]
                if (v != null && v != "no") {
                    primary = key
                    if (statuses.contains(v)) status = v else primaryValue = v
                    break
                }
            }
            if (primary == null) {
                for (stat in statuses) {
                    for (prim in primaries) {
                        val v = tags["$stat:$prim"]
                        if (v != null && v != "no") {
                            status = stat
                            break
                        }
                    }
                }
            }
            if (status == null) {
                for (stat in statuses) {
                    val v = tags[stat] ?: continue
                    if (v == "no") continue
                    if (v == "yes") {
                        status = stat
                    } else if (primary != null && primary == v) {
                        status = stat
                    } else if (primary == null && primaries.contains(v)) {
                        status = stat
                        primary = v
                    }
                    if (status != null) break
                }
            }
            if ((primary == "highway" && !osmPathHighwayTagValues.contains(tags["highway"] ?: "")) || primary == "aeroway") {
                surface = if (tags["highway"] == "track") "unpaved" else "paved"
                for ((key, v) in tags) {
                    osmPavedTags[key]?.let { if (it.contains(v)) surface = "paved" }
                    osmSemipavedTags[key]?.let { if (it.contains(v)) surface = "semipaved" }
                }
            }
            return ThemeMatch.match(primary, primaryValue, status, surface, tags)
        }
    }
}
