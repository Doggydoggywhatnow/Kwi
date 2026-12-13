// Port of Direction/OsmNode+Direction.swift

package app.kwi.osm

import kotlin.math.roundToInt

/** start and end are always 0..359 */
data class NodeDirection(private val start0: Int, private val end0: Int) {
    val start: Int = clamp(start0)
    val end: Int = clamp(end0)

    constructor(direction: Int) : this(direction, direction)
    constructor(start: Float, end: Float) : this(start.roundToInt(), end.roundToInt())
    constructor(direction: Float) : this(direction, direction)

    val direction: Int
        get() = if (start <= end) (start + end) / 2 else clamp((start + end + 360) / 2)

    val arcWidth: Int
        get() = if (start <= end) end - start else (end + 360) - start

    /** Returns a new Direction with the given start bearing and the same arc width. */
    fun with(start: Int): NodeDirection = NodeDirection(start, start + arcWidth)

    fun valueString(): String = if (start == end) "$start" else "$start-$end"

    companion object {
        fun clamp(angle: Int) = ((angle % 360) + 360) % 360
    }
}

val OsmNodeCardinalDictionary: Map<String, Float> = mapOf(
    "north" to 0f, "N" to 0f, "NNE" to 22.5f, "NE" to 45f, "ENE" to 67.5f,
    "east" to 90f, "E" to 90f, "ESE" to 112.5f, "SE" to 135f, "SSE" to 157.5f,
    "south" to 180f, "S" to 180f, "SSW" to 202.5f, "SW" to 225f, "WSW" to 247.5f,
    "west" to 270f, "W" to 270f, "WNW" to 292.5f, "NW" to 315f, "NNW" to 337.5f,
)

private fun directionFromString(string: String): NodeDirection? {
    val d = string.toFloatOrNull() ?: OsmNodeCardinalDictionary[string]
    if (d != null) return NodeDirection(d)
    val a = string.split("-")
    if (a.size == 2) {
        val d1 = a[0].toFloatOrNull() ?: OsmNodeCardinalDictionary[a[0]]
        val d2 = a[1].toFloatOrNull() ?: OsmNodeCardinalDictionary[a[1]]
        if (d1 != null && d2 != null) return NodeDirection(d1, d2)
    }
    return null
}

/** The direction in which the node is facing, with the tag key it came from. */
val OsmNode.direction: Pair<String, NodeDirection>?
    get() {
        for (key in listOf("direction", "camera:direction")) {
            val value = tags[key] ?: continue
            directionFromString(value)?.let { return Pair(key, it) }
        }
        return null
    }
