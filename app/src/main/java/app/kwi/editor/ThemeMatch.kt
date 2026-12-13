// Generated from src/Shared/EditorLayer/iD/Theme.swift by tools/convert_theme.py.
// Copyright (c) 2017, iD Contributors (ISC license)

package app.kwi.editor

@Suppress("KotlinConstantConditions", "SENSELESS_COMPARISON")
internal object ThemeMatch {
    private fun has(tags: Map<String, String>, key: String): Boolean {
        val value = tags[key]
        return value != null && value != "no"
    }

    fun match(primary: String?, primaryValue: String?, status: String?, surface: String?, tags: Map<String, String>): RenderInfo {
    val r = RenderInfo(key = primary ?: "", value = primaryValue)
        if ((tags["barrier"] == "hedge") || (primary == "landuse" && primaryValue == "flowerbed") || (primary == "landuse" && primaryValue == "forest") || (primary == "landuse" && primaryValue == "grass") || (primary == "landuse" && primaryValue == "recreation_ground") || (primary == "landuse" && primaryValue == "village_green") || ((primary == "leisure" && primaryValue == "garden") || tags["leisure"] == "garden") || ((primary == "leisure" && primaryValue == "golf_course") || tags["leisure"] == "golf_course") || ((primary == "leisure" && primaryValue == "nature_reserve") || tags["leisure"] == "nature_reserve") || ((primary == "leisure" && primaryValue == "park") || tags["leisure"] == "park") || ((primary == "leisure" && primaryValue == "pitch") || tags["leisure"] == "pitch") || ((primary == "leisure" && primaryValue == "track") || tags["leisure"] == "track") || (primary == "natural") || (primary == "natural" && primaryValue == "wood") || (tags["golf"] == "tee") || (tags["golf"] == "fairway") || (tags["golf"] == "rough") || (tags["golf"] == "green")) {
                r.lineColor = DynamicColor(0.549, 0.816, 0.373, 1.0)
                r.areaColor = DynamicColor(0.549, 0.816, 0.373, 0.3)
            }
        if (primary == "amenity" && primaryValue == "fountain") {
                r.lineColor = DynamicColor(0.467, 0.827, 0.871, 1.0)
            }
        if (primary == "landuse" && primaryValue == "basin") {
                r.areaColor = DynamicColor(0.467, 0.827, 0.871, 1.0)
            }
        if (((primary == "leisure" && primaryValue == "swimming_pool") || tags["leisure"] == "swimming_pool") || (primary == "natural" && primaryValue == "bay") || (primary == "natural" && primaryValue == "strait") || (primary == "natural" && primaryValue == "water")) {
                r.lineColor = DynamicColor(0.467, 0.827, 0.871, 1.0)
            }
        if ((primary == "amenity" && primaryValue == "fountain") || (primary == "landuse" && primaryValue == "basin") || ((primary == "leisure" && primaryValue == "swimming_pool") || tags["leisure"] == "swimming_pool") || (primary == "natural" && primaryValue == "bay") || (primary == "natural" && primaryValue == "strait") || (primary == "natural" && primaryValue == "water")) {
                r.areaColor = DynamicColor(0.467, 0.827, 0.871, 0.3)
            }
        if (((primary == "leisure" && primaryValue == "track") || tags["leisure"] == "track") || (primary == "natural" && primaryValue == "beach") || (primary == "natural" && primaryValue == "sand") || (primary == "natural" && primaryValue == "scrub") || (primary == "amenity" && primaryValue == "childcare") || (primary == "amenity" && primaryValue == "kindergarten") || (primary == "amenity" && primaryValue == "school") || (primary == "amenity" && primaryValue == "college") || (primary == "amenity" && primaryValue == "university") || (primary == "amenity" && primaryValue == "research_institute")) {
                r.lineColor = DynamicColor(1.0, 1.0, 0.58, 0.75)
                r.areaColor = DynamicColor(1.0, 1.0, 0.58, 0.25)
            }
        if ((primary == "landuse" && primaryValue == "residential") || (status == "construction")) {
                r.lineColor = DynamicColor(0.769, 0.741, 0.098, 1.0)
                r.areaColor = DynamicColor(0.769, 0.741, 0.098, 0.3)
            }
        if ((primary == "landuse" && primaryValue == "retail") || (primary == "landuse" && primaryValue == "commercial") || (primary == "landuse" && primaryValue == "landfill") || (primary == "military") || (primary == "landuse" && primaryValue == "military")) {
                r.lineColor = DynamicColor(0.839, 0.533, 0.102, 1.0)
                r.areaColor = DynamicColor(0.839, 0.533, 0.102, 0.3)
            }
        if ((primary == "landuse" && primaryValue == "industrial") || (primary == "power" && primaryValue == "plant")) {
                r.lineColor = DynamicColor(0.894, 0.643, 0.961, 1.0)
                r.areaColor = DynamicColor(0.894, 0.643, 0.961, 0.3)
            }
        if (primary == "natural" && primaryValue == "wetland") {
                r.lineColor = DynamicColor(0.6, 0.882, 0.667, 1.0)
                r.areaColor = DynamicColor(0.6, 0.882, 0.667, 0.3)
            }
        if ((primary == "landuse" && primaryValue == "cemetery") || (primary == "landuse" && primaryValue == "farmland") || (primary == "landuse" && primaryValue == "meadow") || (primary == "landuse" && primaryValue == "orchard") || (primary == "landuse" && primaryValue == "vineyard")) {
                r.lineColor = DynamicColor(0.749, 0.91, 0.247, 1.0)
                r.areaColor = DynamicColor(0.749, 0.91, 0.247, 0.3)
            }
        if ((primary == "landuse" && primaryValue == "farmyard") || ((primary == "leisure" && primaryValue == "horse_riding") || tags["leisure"] == "horse_riding")) {
                r.lineColor = DynamicColor(0.961, 0.863, 0.729, 1.0)
                r.areaColor = DynamicColor(0.961, 0.863, 0.729, 0.3)
            }
        if ((primary == "amenity" && primaryValue == "parking") || (primary == "landuse" && primaryValue == "railway") || (primary == "landuse" && primaryValue == "quarry") || ((primary == "man_made" && primaryValue == "adit") || tags["man_made"] == "adit") || ((primary == "man_made" && primaryValue == "groyne") || tags["man_made"] == "groyne") || ((primary == "man_made" && primaryValue == "breakwater") || tags["man_made"] == "breakwater") || (primary == "natural" && primaryValue == "bare_rock") || (primary == "natural" && primaryValue == "cave_entrance") || (primary == "natural" && primaryValue == "cliff") || (primary == "natural" && primaryValue == "rock") || (primary == "natural" && primaryValue == "scree") || (primary == "natural" && primaryValue == "stone") || (primary == "natural" && primaryValue == "shingle") || (primary == "waterway" && primaryValue == "dam") || (primary == "waterway" && primaryValue == "weir")) {
                r.lineColor = DynamicColor(0.667, 0.667, 0.667, 1.0)
            }
        if ((primary == "amenity" && primaryValue == "parking") || (primary == "landuse" && primaryValue == "railway") || (primary == "landuse" && primaryValue == "quarry") || ((primary == "man_made" && primaryValue == "adit") || tags["man_made"] == "adit") || ((primary == "man_made" && primaryValue == "groyne") || tags["man_made"] == "groyne") || ((primary == "man_made" && primaryValue == "breakwater") || tags["man_made"] == "breakwater") || (primary == "natural" && primaryValue == "bare_rock") || (primary == "natural" && primaryValue == "cliff") || (primary == "natural" && primaryValue == "cave_entrance") || (primary == "natural" && primaryValue == "rock") || (primary == "natural" && primaryValue == "scree") || (primary == "natural" && primaryValue == "stone") || (primary == "natural" && primaryValue == "shingle") || (primary == "waterway" && primaryValue == "dam") || (primary == "waterway" && primaryValue == "weir")) {
                r.areaColor = DynamicColor(0.549, 0.549, 0.549, 0.5)
            }
        if ((primary == "natural" && primaryValue == "cave_entrance") || (primary == "natural" && primaryValue == "glacier")) {
                r.lineColor = DynamicColor(0.667, 0.667, 0.667, 1.0)
                r.areaColor = DynamicColor(1.0, 1.0, 1.0, 0.3)
            }
        if (primary == "highway") {
                r.lineColor = DynamicColor(0.8, 0.8, 0.8, 1.0)
                r.lineWidth = 4.0
                r.casingColor = DynamicColor(0.267, 0.267, 0.267, 1.0)
                r.casingWidth = 5.0
            }
        if ((primary == "highway" && primaryValue == "motorway") || (primary == "highway" && primaryValue == "motorway_link") || has(tags, "motorway")) {
                r.lineColor = DynamicColor(0.812, 0.125, 0.506, 1.0)
                r.casingColor = DynamicColor(0.439, 0.216, 0.184, 1.0)
            }
        if ((primary == "highway" && primaryValue == "trunk") || (primary == "highway" && primaryValue == "trunk_link") || has(tags, "trunk")) {
                r.lineColor = DynamicColor(0.867, 0.184, 0.133, 1.0)
                r.casingColor = DynamicColor(0.439, 0.216, 0.184, 1.0)
            }
        if ((primary == "highway" && primaryValue == "primary") || (primary == "highway" && primaryValue == "primary_link") || has(tags, "primary")) {
                r.lineColor = DynamicColor(0.976, 0.596, 0.024, 1.0)
                r.casingColor = DynamicColor(0.439, 0.216, 0.184, 1.0)
            }
        if ((primary == "highway" && primaryValue == "secondary") || (primary == "highway" && primaryValue == "secondary_link") || has(tags, "secondary")) {
                r.lineColor = DynamicColor(0.953, 0.953, 0.071, 1.0)
                r.casingColor = DynamicColor(0.439, 0.216, 0.184, 1.0)
            }
        if ((primary == "highway" && primaryValue == "tertiary") || (primary == "highway" && primaryValue == "tertiary_link") || has(tags, "tertiary")) {
                r.lineColor = DynamicColor(1.0, 0.976, 0.702, 1.0)
                r.casingColor = DynamicColor(0.439, 0.216, 0.184, 1.0)
            }
        if ((primary == "highway" && primaryValue == "residential") || has(tags, "residential")) {
                r.lineColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
                r.casingColor = DynamicColor(0.267, 0.267, 0.267, 1.0)
            }
        if ((primary == "highway" && primaryValue == "unclassified") || has(tags, "unclassified")) {
                r.lineColor = DynamicColor(0.867, 0.8, 0.667, 1.0)
                r.casingColor = DynamicColor(0.267, 0.267, 0.267, 1.0)
            }
        if ((primary == "highway" && primaryValue == "living_street") || (primary == "highway" && primaryValue == "bus_guideway") || (primary == "highway" && primaryValue == "service") || (primary == "highway" && primaryValue == "track") || (primary == "highway" && primaryValue == "road") || (primary == "highway" && primaryValue == "motorway_link") || (primary == "highway" && primaryValue == "trunk_link") || (primary == "highway" && primaryValue == "primary_link") || (primary == "highway" && primaryValue == "secondary_link") || (primary == "highway" && primaryValue == "tertiary_link")) {
                r.lineWidth = 2.5
                r.casingWidth = 3.5
            }
        if ((primary == "highway" && primaryValue == "path") || (primary == "highway" && primaryValue == "footway") || (primary == "highway" && primaryValue == "cycleway") || (primary == "highway" && primaryValue == "bridleway") || (primary == "highway" && primaryValue == "corridor") || (primary == "highway" && primaryValue == "ladder") || (primary == "highway" && primaryValue == "via_ferrata") || (primary == "highway" && primaryValue == "steps")) {
                r.lineWidth = 1.5
                r.casingWidth = 2.5
            }
        if ((primary == "highway" && primaryValue == "living_street") || has(tags, "living_street")) {
                r.lineColor = DynamicColor(0.8, 0.8, 0.8, 1.0)
                r.casingColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
            }
        if ((primary == "highway" && primaryValue == "corridor") || has(tags, "corridor")) {
                r.lineColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
                r.lineDashPattern = listOf(1.0, 4.0)
                r.casingColor = DynamicColor(0.549, 0.816, 0.373, 1.0)
                r.casingCap = LineCap.round
                r.casingDashPattern = null
            }
        if ((primary == "highway" && primaryValue == "pedestrian") || has(tags, "pedestrian")) {
                r.lineColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
                r.lineWidth = 1.75
                r.lineCap = LineCap.butt
                r.lineDashPattern = listOf(3.0, 3.0)
                r.casingColor = DynamicColor(0.6, 0.533, 0.533, 1.0)
                r.casingCap = LineCap.round
                r.casingDashPattern = null
            }
        if ((primary == "highway" && primaryValue == "road") || has(tags, "road")) {
                r.lineColor = DynamicColor(0.62, 0.62, 0.62, 1.0)
                r.casingColor = DynamicColor(0.4, 0.4, 0.4, 1.0)
            }
        if (primary == "highway" && primaryValue == "service") {
                r.lineColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
                r.casingColor = DynamicColor(0.4, 0.4, 0.4, 1.0)
            }
        if (primary == "highway" && primaryValue == "bus_guideway") {
                r.lineColor = DynamicColor(0.867, 0.8, 0.667, 1.0)
                r.casingColor = DynamicColor(0.4, 0.4, 0.4, 1.0)
            }
        if ((primary == "highway" && primaryValue == "track") || has(tags, "track")) {
                r.lineColor = DynamicColor(0.773, 0.71, 0.624, 1.0)
                r.casingColor = DynamicColor(0.455, 0.435, 0.435, 1.0)
            }
        if ((primary == "highway" && primaryValue == "path") || (primary == "highway" && primaryValue == "footway") || (primary == "highway" && primaryValue == "cycleway") || (primary == "highway" && primaryValue == "bridleway")) {
                r.lineCap = LineCap.butt
                r.lineDashPattern = listOf(3.0, 3.0)
            }
        if (has(tags, "crossing") || (tags["footway"] == "access_aisle") || (tags["public_transport"] == "platform") || (primary == "highway" && primaryValue == "platform") || (primary == "railway" && primaryValue == "platform") || (primary == "railway" && primaryValue == "platform_edge") || ((primary == "man_made" && primaryValue == "pier") || tags["man_made"] == "pier")) {
                r.lineColor = DynamicColor(0.867, 0.8, 0.667, 1.0)
            }
        if (primary == "highway" && primaryValue == "path") {
                r.casingColor = DynamicColor(0.867, 0.8, 0.667, 1.0)
                r.casingCap = LineCap.round
                r.casingDashPattern = null
            }
        if ((primary == "highway" && primaryValue == "footway") || (primary == "highway" && primaryValue == "cycleway") || (primary == "highway" && primaryValue == "bridleway")) {
                r.casingColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
                r.casingCap = LineCap.round
                r.casingDashPattern = null
            }
        if ((primary == "highway" && primaryValue == "path") || (primary == "highway" && primaryValue == "footway") || (primary == "highway" && primaryValue == "bus_stop")) {
                r.lineColor = DynamicColor(0.6, 0.533, 0.533, 1.0)
            }
        if (primary == "highway" && primaryValue == "cycleway") {
                r.lineColor = DynamicColor(0.345, 0.663, 0.929, 1.0)
            }
        if (primary == "highway" && primaryValue == "bridleway") {
                r.lineColor = DynamicColor(0.878, 0.427, 0.373, 1.0)
            }
        if ((primary == "leisure" && primaryValue == "track") || tags["leisure"] == "track") {
                r.lineColor = DynamicColor(0.898, 0.722, 0.169, 1.0)
            }
        if ((primary == "highway" && primaryValue == "steps") || (primary == "highway" && primaryValue == "ladder")) {
                r.lineCap = LineCap.butt
                r.lineDashPattern = listOf(1.5, 1.5)
            }
        if (primary == "highway" && primaryValue == "steps") {
                r.casingColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
                r.casingCap = LineCap.round
                r.casingDashPattern = null
            }
        if (primary == "highway" && primaryValue == "ladder") {
                r.lineColor = DynamicColor(0.435, 0.122, 0.122, 1.0)
                r.casingColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
                r.casingCap = LineCap.round
                r.casingDashPattern = null
            }
        if (primary == "highway" && primaryValue == "steps") {
                r.lineColor = DynamicColor(0.506, 0.824, 0.361, 1.0)
            }
        if (primary == "highway" && primaryValue == "via_ferrata") {
                r.lineColor = DynamicColor(0.435, 0.122, 0.122, 1.0)
                r.lineWidth = 2.5
                r.lineCap = LineCap.round
                r.lineDashPattern = listOf(0.0, 4.5)
            }
        if (primary == "aeroway") {
                r.lineColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
                r.lineWidth = 0.5
                r.lineDashPattern = null
            }
        if (primary == "aeroway" && primaryValue == "runway") {
                r.areaColor = DynamicColor(0.0, 0.0, 0.0, 0.6)
            }
        if ((primary == "aeroway" && primaryValue == "taxiway") || has(tags, "taxiway")) {
                r.lineColor = DynamicColor(1.0, 1.0, 0.0, 1.0)
                r.lineWidth = 2.5
                r.casingColor = DynamicColor(0.4, 0.4, 0.4, 1.0)
                r.casingWidth = 3.5
            }
        if (primary == "aeroway" && primaryValue == "runway") {
                r.lineColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
                r.lineWidth = 1.0
                r.lineCap = LineCap.butt
                r.lineDashPattern = listOf(12.0, 24.0)
                r.casingColor = DynamicColor(0.0, 0.0, 0.0, 1.0)
                r.casingWidth = 5.0
                r.casingCap = LineCap.square
            }
        if (primary == "railway") {
                r.lineColor = DynamicColor(0.933, 0.933, 0.933, 1.0)
                r.lineWidth = 1.0
                r.lineCap = LineCap.butt
                r.lineDashPattern = listOf(5.0, 4.0)
                r.casingColor = DynamicColor(0.333, 0.333, 0.333, 1.0)
                r.casingWidth = 3.5
            }
        if (primary == "railway" && primaryValue == "subway") {
                r.lineColor = DynamicColor(0.733, 0.733, 0.733, 1.0)
                r.casingColor = DynamicColor(0.133, 0.133, 0.133, 1.0)
            }
        if ((primary == "waterway" && primaryValue == "dock") || (primary == "waterway" && primaryValue == "boatyard") || (primary == "waterway" && primaryValue == "fuel")) {
                r.lineColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
                r.lineWidth = 0.5
                r.areaColor = DynamicColor(1.0, 1.0, 1.0, 0.3)
            }
        if (primary == "waterway") {
                r.lineWidth = 2.5
                r.casingWidth = 3.5
            }
        if ((primary == "waterway" && primaryValue == "river") || (primary == "waterway" && primaryValue == "flowline")) {
                r.casingWidth = 5.0
            }
        if (primary == "waterway" && primaryValue == "river") {
                r.lineWidth = 4.0
            }
        if (primary == "waterway" && primaryValue == "flowline") {
                r.lineOpacity = 0.5
                r.lineWidth = 4.0
            }
        if (primary == "waterway" && primaryValue == "ditch") {
                r.lineColor = DynamicColor(0.2, 0.6, 0.667, 1.0)
            }
        if ((primary == "aerialway") || (primary == "attraction" && primaryValue == "summer_toboggan") || (primary == "attraction" && primaryValue == "water_slide") || (tags["golf"] == "cartpath") || ((primary == "man_made" && primaryValue == "pipeline") || tags["man_made"] == "pipeline") || (primary == "natural" && primaryValue == "tree_row") || (primary == "roller_coaster" && primaryValue == "track") || (primary == "roller_coaster" && primaryValue == "support") || (primary == "piste:type")) {
                r.lineWidth = 2.5
                r.casingWidth = 3.5
            }
        if (primary == "route" && primaryValue == "ferry") {
                r.lineColor = DynamicColor(0.345, 0.663, 0.929, 1.0)
                r.lineWidth = 1.5
                r.lineCap = LineCap.butt
                r.lineDashPattern = listOf(6.0, 4.0)
            }
        if (primary == "aerialway") {
                r.lineColor = DynamicColor(0.8, 0.333, 0.333, 1.0)
                r.casingColor = DynamicColor(0.267, 0.267, 0.267, 1.0)
            }
        if (primary == "piste:type") {
                r.lineColor = DynamicColor(0.667, 0.6, 0.867, 1.0)
                r.casingColor = DynamicColor(0.267, 0.267, 0.267, 1.0)
            }
        if (tags["climbing"] == "route") {
                r.lineColor = DynamicColor(0.435, 0.122, 0.122, 1.0)
                r.lineWidth = 1.5
                r.lineCap = LineCap.round
                r.lineDashPattern = listOf(0.0, 3.5)
            }
        if (primary == "attraction" && primaryValue == "summer_toboggan") {
                r.lineColor = DynamicColor(0.62, 0.62, 0.62, 1.0)
                r.casingColor = DynamicColor(0.4, 0.4, 0.4, 1.0)
            }
        if (primary == "attraction" && primaryValue == "water_slide") {
                r.lineColor = DynamicColor(0.667, 0.878, 0.796, 1.0)
                r.casingColor = DynamicColor(0.239, 0.424, 0.443, 1.0)
            }
        if (primary == "roller_coaster" && primaryValue == "track") {
                r.lineColor = DynamicColor(0.867, 0.867, 0.867, 1.0)
                r.lineWidth = 1.5
                r.lineCap = LineCap.butt
                r.lineDashPattern = listOf(2.5, 0.5)
                r.casingColor = DynamicColor(0.439, 0.439, 0.439, 1.0)
            }
        if (primary == "roller_coaster" && primaryValue == "support") {
                r.lineColor = DynamicColor(0.439, 0.439, 0.439, 1.0)
            }
        if (tags["golf"] == "cartpath") {
                r.lineColor = DynamicColor(0.867, 0.8, 0.667, 1.0)
                r.casingColor = DynamicColor(0.4, 0.4, 0.4, 1.0)
            }
        if (primary == "power") {
                r.lineColor = DynamicColor(0.576, 0.576, 0.576, 1.0)
                r.lineWidth = 1.0
            }
        if ((primary == "man_made" && primaryValue == "pipeline") || tags["man_made"] == "pipeline") {
                r.lineColor = DynamicColor(0.796, 0.816, 0.847, 1.0)
                r.lineCap = LineCap.butt
                r.lineDashPattern = listOf(40.0, 0.625)
                r.casingColor = DynamicColor(0.4, 0.4, 0.4, 1.0)
            }
        if (primary == "boundary") {
                r.lineColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
                r.lineWidth = 1.0
                r.lineCap = LineCap.butt
                r.lineDashPattern = listOf(10.0, 2.5, 2.5, 2.5)
                r.casingColor = DynamicColor(0.51, 0.71, 0.996, 1.0)
                r.casingWidth = 3.0
            }
        if ((primary == "boundary" && primaryValue == "protected_area") || (primary == "boundary" && primaryValue == "national_park")) {
                r.casingColor = DynamicColor(0.69, 0.886, 0.596, 1.0)
            }
        if (((primary == "man_made" && primaryValue == "groyne") || tags["man_made"] == "groyne") || ((primary == "man_made" && primaryValue == "breakwater") || tags["man_made"] == "breakwater")) {
                r.lineWidth = 1.5
                r.lineCap = LineCap.round
                r.lineDashPattern = listOf(7.5, 2.5, 0.5, 2.5)
            }
        if (has(tags, "bridge")) {
                r.casingColor = DynamicColor(0.0, 0.0, 0.0, 1.0)
                r.casingOpacity = 0.6
                r.casingWidth = 8.0
                r.casingCap = LineCap.butt
                r.casingDashPattern = null
            }
        if (has(tags, "tunnel") || (tags["location"] == "underground") || (tags["location"] == "underwater")) {
                r.lineOpacity = 0.3
                r.casingOpacity = 0.5
                r.casingCap = LineCap.butt
                r.casingDashPattern = null
            }
        if (has(tags, "embankment") || has(tags, "cutting")) {
                r.casingColor = DynamicColor(0.0, 0.0, 0.0, 1.0)
                r.casingOpacity = 0.5
                r.casingWidth = 11.0
                r.casingCap = LineCap.butt
                r.casingDashPattern = listOf(1.0, 2.0)
            }
        if (surface == "unpaved") {
                r.casingColor = DynamicColor(0.8, 0.8, 0.8, 1.0)
                r.casingCap = LineCap.butt
                r.casingDashPattern = listOf(2.0, 2.0)
            }
        if (surface == "semipaved") {
                r.casingCap = LineCap.butt
                r.casingDashPattern = listOf(3.0, 1.0)
            }
        if (primary == "building") {
                r.lineColor = DynamicColor(0.878, 0.431, 0.373, 1.0)
                r.areaColor = DynamicColor(0.878, 0.431, 0.373, 0.3)
            }
        if ((((primary == "leisure" && primaryValue == "pitch") || tags["leisure"] == "pitch") && tags["sport"] == "beachvolleyball") || (((primary == "leisure" && primaryValue == "pitch") || tags["leisure"] == "pitch") && tags["sport"] == "baseball") || (((primary == "leisure" && primaryValue == "pitch") || tags["leisure"] == "pitch") && tags["sport"] == "softball")) {
                r.lineColor = DynamicColor(1.0, 1.0, 0.58, 0.75)
                r.areaColor = DynamicColor(1.0, 1.0, 0.58, 0.25)
            }
        if ((primary == "landuse" && primaryValue == "grass") && tags["golf"] == "green") {
                r.lineColor = DynamicColor(0.749, 0.91, 0.247, 1.0)
                r.areaColor = DynamicColor(0.749, 0.91, 0.247, 0.3)
            }
        if ((((primary == "leisure" && primaryValue == "pitch") || tags["leisure"] == "pitch") && tags["sport"] == "basketball") || (((primary == "leisure" && primaryValue == "pitch") || tags["leisure"] == "pitch") && tags["sport"] == "skateboard")) {
                r.lineColor = DynamicColor(0.667, 0.667, 0.667, 1.0)
                r.areaColor = DynamicColor(0.549, 0.549, 0.549, 0.5)
            }
        if ((primary == "highway" && primaryValue == "service") && tags["service"] == "driveway") {
                r.lineWidth = 2.125
                r.casingWidth = 3.125
            }
        if (((primary == "highway" && primaryValue == "pedestrian") && has(tags, "oneway")) || (has(tags, "pedestrian") && has(tags, "oneway"))) {
                r.lineDashPattern = listOf(3.0, 3.0, 3.0, 9.0)
            }
        if ((primary == "highway" && primaryValue == "service") && has(tags, "service")) {
                r.lineColor = DynamicColor(0.867, 0.8, 0.667, 1.0)
                r.casingColor = DynamicColor(0.4, 0.4, 0.4, 1.0)
            }
        if ((primary == "highway" && primaryValue == "service") && tags["service"] == "parking_aisle") {
                r.lineColor = DynamicColor(0.8, 0.792, 0.78, 1.0)
            }
        if ((primary == "highway" && primaryValue == "service") && tags["service"] == "driveway") {
                r.lineColor = DynamicColor(1.0, 0.965, 0.894, 1.0)
            }
        if ((primary == "highway" && primaryValue == "service") && tags["service"] == "emergency_access") {
                r.lineColor = DynamicColor(0.867, 0.698, 0.667, 1.0)
            }
        if (((primary == "highway" && primaryValue == "path") && has(tags, "oneway")) || ((primary == "highway" && primaryValue == "footway") && has(tags, "oneway")) || ((primary == "highway" && primaryValue == "cycleway") && has(tags, "oneway")) || ((primary == "highway" && primaryValue == "bridleway") && has(tags, "oneway"))) {
                r.lineDashPattern = listOf(3.0, 3.0, 3.0, 9.0)
            }
        if (((primary == "highway" && primaryValue == "footway") && tags["public_transport"] == "platform") || ((primary == "highway" && primaryValue == "footway") && ((primary == "man_made" && primaryValue == "pier") || tags["man_made"] == "pier")) || (primary == "highway" && has(tags, "crossing")) || (primary == "highway" && tags["footway"] == "access_aisle")) {
                r.casingColor = DynamicColor(0.867, 0.8, 0.667, 1.0)
                r.casingCap = LineCap.round
                r.casingDashPattern = null
            }
        if ((primary == "highway" && primaryValue == "path") && tags["bridge"] == "boardwalk") {
                r.lineColor = DynamicColor(0.867, 0.8, 0.667, 1.0)
            }
        if ((primary == "highway" && primaryValue == "footway") && tags["footway"] == "sidewalk") {
                r.lineColor = DynamicColor(0.831, 0.706, 0.706, 1.0)
            }
        if ((primary == "highway" && primaryValue == "cycleway") && tags["foot"] == "designated") {
                r.lineColor = DynamicColor(0.706, 0.345, 0.929, 1.0)
            }
        if (primary == "highway" && tags["crossing"] == "unmarked") {
                r.lineDashPattern = listOf(3.0, 2.0)
            }
        if (primary == "highway" && tags["crossing"] == "marked") {
                r.lineDashPattern = listOf(3.0, 1.5)
            }
        if ((primary == "highway" && primaryValue == "footway") && tags["crossing"] == "marked") {
                r.lineColor = DynamicColor(0.298, 0.267, 0.267, 1.0)
            }
        if ((primary == "highway" && primaryValue == "footway") && tags["crossing"] == "unmarked") {
                r.lineColor = DynamicColor(0.467, 0.416, 0.416, 1.0)
            }
        if ((primary == "highway" && primaryValue == "cycleway") && tags["crossing"] == "marked") {
                r.lineColor = DynamicColor(0.267, 0.376, 0.467, 1.0)
            }
        if (primary == "highway" && tags["footway"] == "access_aisle") {
                r.lineColor = DynamicColor(0.298, 0.267, 0.267, 1.0)
                r.lineDashPattern = listOf(2.0, 1.0)
            }
        if (primary == "railway" && has(tags, "oneway")) {
                r.lineDashPattern = listOf(5.0, 13.0)
            }
        if ((primary == "railway" && (primary == "railway" && primaryValue == "platform_edge")) || (primary == "railway" && (primary == "railway" && primaryValue == "platform"))) {
                r.lineDashPattern = null
                r.casingWidth = 0.0
            }
        if (primary == "railway" && status != null) {
                r.casingColor = DynamicColor(0.6, 0.6, 0.6, 1.0)
            }
        if (primary == "railway" && status == "disused") {
                r.casingColor = DynamicColor(0.502, 0.502, 0.502, 1.0)
            }
        if (primary == "railway" && has(tags, "service")) {
                r.lineColor = DynamicColor(0.867, 0.8, 0.667, 1.0)
                r.casingColor = DynamicColor(0.4, 0.4, 0.4, 1.0)
            }
        if (primary == "waterway" && primary == "waterway" && primaryValue != "dam") {
                r.lineColor = DynamicColor(0.467, 0.867, 0.867, 1.0)
                r.casingColor = DynamicColor(0.267, 0.267, 0.267, 1.0)
                r.areaColor = DynamicColor(0.467, 0.827, 0.871, 0.3)
            }
        if (has(tags, "barrier") && primary != "waterway") {
                r.lineWidth = 1.5
                r.lineCap = LineCap.round
                r.lineDashPattern = listOf(7.5, 2.5, 0.5, 2.5)
            }
        if ((has(tags, "barrier") && tags["barrier"] == "wall") || (has(tags, "barrier") && tags["barrier"] == "retaining_wall") || (has(tags, "barrier") && tags["barrier"] == "city_wall")) {
                r.lineCap = LineCap.butt
                r.lineDashPattern = listOf(8.0, 1.5, 4.5, 1.5)
            }
        if ((primary == "railway" && has(tags, "bridge")) || ((primary == "highway" && primaryValue == "living_street") && has(tags, "bridge")) || ((primary == "highway" && primaryValue == "path") && has(tags, "bridge")) || ((primary == "highway" && primaryValue == "corridor") && has(tags, "bridge")) || ((primary == "highway" && primaryValue == "pedestrian") && has(tags, "bridge")) || ((primary == "highway" && primaryValue == "service") && has(tags, "bridge")) || ((primary == "highway" && primaryValue == "track") && has(tags, "bridge")) || ((primary == "highway" && primaryValue == "steps") && has(tags, "bridge")) || ((primary == "highway" && primaryValue == "ladder") && has(tags, "bridge")) || ((primary == "highway" && primaryValue == "footway") && has(tags, "bridge")) || ((primary == "highway" && primaryValue == "cycleway") && has(tags, "bridge")) || ((primary == "highway" && primaryValue == "bridleway") && has(tags, "bridge"))) {
                r.casingWidth = 5.0
            }
        if ((has(tags, "bridge") && surface == "unpaved") || (has(tags, "bridge") && surface == "semipaved")) {
                r.casingColor = DynamicColor(0.0, 0.0, 0.0, 1.0)
            }
        if (status != null && status != "disused") {
                r.lineCap = LineCap.butt
                r.lineDashPattern = listOf(3.5, 1.5)
                r.casingCap = LineCap.butt
                r.casingDashPattern = listOf(3.5, 1.5)
            }
        if ((primary == "highway" && primaryValue == "cycleway") && tags["foot"] == "designated" && !has( tags, "crossing")) {
                r.casingColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
            }
        if ((primary == "highway" && primaryValue == "path") && tags["bicycle"] == "designated" && tags["foot"] == "designated") {
                r.lineColor = DynamicColor(0.706, 0.345, 0.929, 1.0)
            }
        if (primary == "highway" && tags["crossing"] == "unmarked" && has(tags, "oneway")) {
                r.lineDashPattern = listOf(3.0, 2.0, 3.0, 10.0)
            }
        if (primary == "railway" && status != null && !has(tags, "service")) {
                r.lineColor = DynamicColor(0.933, 0.933, 0.933, 1.0)
            }
        if (has(tags, "barrier") && tags["barrier"] != "hedge" && primary != "waterway") {
                r.lineColor = DynamicColor(0.867, 0.867, 0.867, 1.0)
            }
        if (primary == "highway" && status != null && status == "construction") {
                r.lineColor = DynamicColor(0.988, 0.424, 0.078, 1.0)
                r.lineWidth = 4.0
                r.lineCap = LineCap.butt
                r.lineDashPattern = listOf(5.0, 5.0)
                r.casingColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
                r.casingWidth = 5.0
                r.casingCap = LineCap.butt
                r.casingDashPattern = null
            }
        if ((primary == "highway" && primaryValue == "path") && tags["bicycle"] == "designated" && tags["foot"] == "designated" && !has( tags, "crossing")) {
                r.casingColor = DynamicColor(1.0, 1.0, 1.0, 1.0)
            }
        if ((primary == "highway" && tags["construction"] == "path" && status != null && status == "construction") || (primary == "highway" && tags["construction"] == "footway" && status != null && status == "construction") || (primary == "highway" && tags["construction"] == "cycleway" && status != null && status == "construction") || (primary == "highway" && tags["construction"] == "bridleway" && status != null && status == "construction") || (primary == "highway" && tags["construction"] == "corridor" && status != null && status == "construction") || (primary == "highway" && tags["construction"] == "steps" && status != null && status == "construction") || (primary == "highway" && tags["construction"] == "ladder" && status != null && status == "construction")) {
                r.lineWidth = 2.0
                r.lineCap = LineCap.butt
                r.lineDashPattern = listOf(5.0, 5.0)
                r.casingWidth = 2.5
                r.casingCap = LineCap.butt
                r.casingDashPattern = null
            }
        if ((primary == "highway" && tags["proposed"] == "path" && status != null && status == "proposed") || (primary == "highway" && tags["proposed"] == "footway" && status != null && status == "proposed") || (primary == "highway" && tags["proposed"] == "cycleway" && status != null && status == "proposed") || (primary == "highway" && tags["proposed"] == "bridleway" && status != null && status == "proposed") || (primary == "highway" && tags["proposed"] == "steps" && status != null && status == "proposed") || (primary == "highway" && tags["proposed"] == "ladder" && status != null && status == "proposed")) {
                r.lineWidth = 1.5
                r.casingWidth = 2.25
            }
        if ((primary == "highway" && has(tags, "bridge") && tags["proposed"] == "path" && status != null && status == "proposed") || (primary == "highway" && has(tags, "bridge") && tags["proposed"] == "footway" && status != null && status == "proposed") || (primary == "highway" && has(tags, "bridge") && tags["proposed"] == "cycleway" && status != null && status == "proposed") || (primary == "highway" && has(tags, "bridge") && tags["proposed"] == "bridleway" && status != null && status == "proposed") || (primary == "highway" && has(tags, "bridge") && tags["proposed"] == "steps" && status != null && status == "proposed") || (primary == "highway" && has(tags, "bridge") && tags["proposed"] == "ladder" && status != null && status == "proposed")) {
                r.casingWidth = 5.0
            }
        return r
    }
}
