// Port of GoMapTests/OpeningHoursFixUpTestCase.swift

package app.kwi

import app.kwi.osm.OsmTags
import app.kwi.presets.PresetField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpeningHoursFixUpTest {
    @Test
    fun testFixUpOpeningHours() {
        val complex = "Mo-Su 10:00-22:00; Nov Th[4] off; Dec 24 10:00-16:00; Dec 25 off; Dec 31,Jan 01 10:00-20:00"
        val cases = listOf(
            "Mo-Su 8-20" to "Mo-Su 08:00-20:00",
            "Mo-Fr 17" to "Mo-Fr 17:00",
            complex to complex,
            "Su[-1] 10-14" to "Su[-1] 10:00-14:00",
            "week 1-20 Mo 9-17" to "week 1-20 Mo 09:00-17:00",
            "Dec 24-26 10-16" to "Dec 24-26 10:00-16:00",
            "Dec 24,26 10-16" to "Dec 24,26 10:00-16:00",
            "Dec 24-Jan 02 off" to "Dec 24-Jan 02 off",
            "Jan-Mar 10-16" to "Jan-Mar 10:00-16:00",
            "2026 Dec 24 off" to "2026 Dec 24 off",
            "mo-fr 8-12, 13-17, sa 9-12" to "Mo-Fr 08:00-12:00,13:00-17:00, Sa 09:00-12:00",
            "Mo-Fr 08:00-12:00,Sa 10:00-14:00" to "Mo-Fr 08:00-12:00, Sa 10:00-14:00",
            "Mo-Fr 10-18, PH off" to "Mo-Fr 10:00-18:00, PH off",
            "Mo 8-20;tu 9-17" to "Mo 08:00-20:00; Tu 09:00-17:00",
            "Mo,  We   10:30-12" to "Mo,We 10:30-12:00",
            "Sa 18+" to "Sa 18:00+",
            "Mo 22:00-26:00" to "Mo 22:00-26:00",
            "10:00-16:00/90" to "10:00-16:00/90",
            "PH +1 day off" to "PH +1 day off",
            "easter -2 days off" to "easter -2 days off",
            "sunrise-sunset" to "sunrise-sunset",
            "24/7" to "24/7",
            "Mo 10-16 \"call 555 1234, mo\"" to "Mo 10:00-16:00 \"call 555 1234, mo\"",
            "Mo 10-12 \"a\" tu 9-12 \"unclosed mo 8" to "Mo 10:00-12:00 \"a\" Tu 09:00-12:00 \"unclosed mo 8",
        )
        for ((input, expected) in cases) {
            assertEquals(input, expected, OsmTags.fixUpOpeningHours(PresetField.FieldType.schedule, input))
        }
        assertNull(OsmTags.fixUpOpeningHours(PresetField.FieldType.text, "Mo 8-20"))
    }
}
