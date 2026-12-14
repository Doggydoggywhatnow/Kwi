package app.kwi

import app.kwi.ocr.BoxRect
import app.kwi.ocr.HoursRecognizer
import app.kwi.ocr.RecognizedWord
import app.kwi.ocr.levenshteinDistance
import org.junit.Assert.assertEquals
import org.junit.Test

class HoursRecognizerTest {
    /** Lay out lines of text as OCR words, one row per line */
    private fun words(vararg lines: String): List<RecognizedWord> {
        val list = ArrayList<RecognizedWord>()
        lines.forEachIndexed { row, line ->
            var x = 0.0
            for (w in line.split(" ").filter { it.isNotEmpty() }) {
                val width = w.length * 10.0
                list.add(RecognizedWord(w, BoxRect(x, row * 30.0, width, 20.0), 0.9f))
                x += width + 10
            }
        }
        return list
    }

    private val english get() = HoursRecognizer.languageList.first { it.isoCode == "en" }

    @Test fun levenshtein() {
        assertEquals(0, levenshteinDistance("Monday", "monday"))
        assertEquals(1, levenshteinDistance("Monday", "Mondey"))
        assertEquals(3, levenshteinDistance("kitten", "sitting"))
    }

    @Test fun simpleWeek() {
        val text = HoursRecognizer.recognize(words("Monday - Friday", "9:00 - 17:30"), english)
        assertEquals("Mo-Fr 09:00-17:30", text)
    }

    @Test fun separateDays() {
        val text = HoursRecognizer.recognize(
            words("Monday - Friday 8:00 - 18:00", "Saturday 10:00 - 14:00", "Sunday closed"),
            english,
        )
        assertEquals("Mo-Fr 08:00-18:00, Sa 10:00-14:00, Su closed", text)
    }

    @Test fun amPm() {
        val text = HoursRecognizer.recognize(words("Monday - Sunday", "9 AM - 5 PM"), english)
        assertEquals("Mo-Su 09:00-17:00", text)
    }

    @Test fun nothingRecognized() {
        assertEquals("", HoursRecognizer.recognize(words("Welcome to our store"), english))
    }

    @Test fun recognizerNeedsRepeatedResults() {
        val r = HoursRecognizer()
        r.language = english
        val frame = words("Monday - Friday", "9:00 - 17:00")
        repeat(4) { r.update(frame) }
        assertEquals(false, r.finished)
        r.update(frame)
        assertEquals(true, r.finished)
        assertEquals("Mo-Fr 09:00-17:00", r.text)
    }
}
