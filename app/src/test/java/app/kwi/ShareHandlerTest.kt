package app.kwi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareHandlerTest {
    @Test
    fun extractsFirstWebUrl() {
        assertEquals(
            "https://maps.app.goo.gl/1G7doKp5QEgBCkir7",
            ShareHandler.extractUrl("Corner Coffee\nhttps://maps.app.goo.gl/1G7doKp5QEgBCkir7"),
        )
        assertEquals(
            "https://www.openstreetmap.org/#map=18/47.6062/-122.3321",
            ShareHandler.extractUrl("See (https://www.openstreetmap.org/#map=18/47.6062/-122.3321)."),
        )
        assertNull(ShareHandler.extractUrl("no links here, geo:1,2"))
    }
}
