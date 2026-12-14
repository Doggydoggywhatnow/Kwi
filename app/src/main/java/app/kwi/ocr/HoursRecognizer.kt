// Port of OpeningHours/HoursRecognizer.swift and LevenshteinDistance.swift.
// The recognition algorithm is independent of the OCR engine: it consumes recognized words
// with their bounding boxes (top-left origin) and produces an opening_hours string.

package app.kwi.ocr

import app.kwi.util.Assets
import app.kwi.util.UserPrefs
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

data class BoxRect(val x: Double, val y: Double, val w: Double, val h: Double) {
    val minX get() = x
    val maxX get() = x + w
    val minY get() = y
    val maxY get() = y + h
    val midY get() = y + h / 2

    fun union(o: BoxRect): BoxRect {
        val nx = minOf(minX, o.minX)
        val ny = minOf(minY, o.minY)
        return BoxRect(nx, ny, maxOf(maxX, o.maxX) - nx, maxOf(maxY, o.maxY) - ny)
    }
}

/** A word recognized by OCR, with the confidence of its line */
class RecognizedWord(val text: String, val rect: BoxRect, val confidence: Float) {
    /** The rect of a character range within the word, interpolated across the word's box */
    fun rectFor(start: Int, end: Int): BoxRect {
        val n = maxOf(1, text.length)
        val x0 = rect.x + rect.w * start / n
        val x1 = rect.x + rect.w * end / n
        return BoxRect(x0, rect.y, maxOf(0.0, x1 - x0), rect.h)
    }
}

fun levenshteinDistance(w1a: CharSequence, w2a: CharSequence): Int {
    fun fold(s: CharSequence) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
    val w1 = fold(w1a)
    val w2 = fold(w2a)
    var last = IntArray(w2.length + 1) { it }
    for ((i, c1) in w1.withIndex()) {
        val cur = IntArray(w2.length + 1)
        cur[0] = i + 1
        for ((j, c2) in w2.withIndex()) {
            cur[j + 1] = if (c1 == c2) last[j] else minOf(last[j], last[j + 1], cur[j]) + 1
        }
        last = cur
    }
    return last.last()
}

enum class Day {
    Mo, Tu, We, Th, Fr, Sa, Su;

    fun advanced(n: Int) = entries[(ordinal + n + 7) % 7]
}

private enum class Modifier { open, closed }

private data class Time(val minutes: Int, val is24: Boolean) {
    constructor(hour: Int, minute: Int, is24: Boolean) : this(hour * 60 + minute, is24)

    val text: String get() = String.format(Locale.US, "%02d:%02d", minutes / 60, minutes % 60)
}

private data class DayRange(val start: Day, val end: Day)

private data class TimeRange(val start: Time, val end: Time) {
    companion object {
        val open = TimeRange(Time(-1, 0, true), Time(-1, 0, true))
    }
}

private sealed class Token {
    data class TTime(val time: Time) : Token()
    data class TDay(val day: Day) : Token()
    object TDash : Token()
    data class TModifier(val modifier: Modifier) : Token()
    data class TUnknown(val string: String) : Token()

    val isDay get() = this is TDay
    val isTime get() = this is TTime
    val isDash get() = this is TDash
    val isModifier get() = this is TModifier
    val isUnknown get() = this is TUnknown

    override fun toString(): String = when (this) {
        is TDay -> day.name
        is TTime -> time.text
        is TDash -> "-"
        is TModifier -> modifier.name
        is TUnknown -> "?"
    }
}

private class TokenRC(val token: Token, val rect: BoxRect, val confidence: Float)

private class StringRect(val string: String, val rect: BoxRect)

/** Scans one recognized word; port of RectScanner */
private class RectScanner(val word: RecognizedWord) {
    val string = word.text
    var currentIndex = 0
    val isAtEnd get() = currentIndex >= string.length

    private fun result(start: Int, end: Int) = StringRect(string.substring(start, end), word.rectFor(start, end))

    fun lastChar() = result(string.length - 1, string.length)

    fun scanString(s: String): StringRect? {
        if (string.regionMatches(currentIndex, s, 0, s.length, ignoreCase = true)) {
            val start = currentIndex
            currentIndex += s.length
            return result(start, currentIndex)
        }
        return null
    }

    fun scanWhitespace(): StringRect? {
        val start = currentIndex
        while (currentIndex < string.length && string[currentIndex].isWhitespace()) currentIndex++
        return if (currentIndex > start) result(start, currentIndex) else null
    }

    private fun scanWhile(pred: (Char) -> Boolean): String? {
        val start = currentIndex
        while (currentIndex < string.length && pred(string[currentIndex])) currentIndex++
        return if (currentIndex > start) string.substring(start, currentIndex) else null
    }

    fun scanUpToWhitespace(): StringRect? {
        val start = currentIndex
        if (start >= string.length) return null
        if (scanWhile { it.isLetter() } != null || scanWhile { it.isDigit() } != null) return result(start, currentIndex)
        currentIndex += 1
        return result(start, currentIndex)
    }

    fun scanInt(): StringRect? {
        val start = currentIndex
        var i = currentIndex
        if (i < string.length && (string[i] == '-' || string[i] == '+')) i++
        val digitStart = i
        while (i < string.length && string[i].isDigit()) i++
        if (i == digitStart) return null
        currentIndex = i
        return result(start, i)
    }

    fun scanWord(word: String): StringRect? = scanAnyWord(listOf(word))?.second

    fun scanAnyWord(words: List<String>): Pair<Float, StringRect>? {
        val index = currentIndex
        val scan = scanWhile { it.isLetter() } ?: return null
        if (scan.length in 2..3) {
            if (words.any { distanceFrom(it.take(scan.length), scan) == 0f }) return Pair(0f, result(index, currentIndex))
        } else {
            var best = 1f
            for (w in words) {
                val d = distanceFrom(w, scan)
                if (d < best) best = d
            }
            if (best <= 0.2f) return Pair(best, result(index, currentIndex))
        }
        currentIndex = index
        return null
    }

    companion object {
        fun distanceFrom(s1: String, s2: String): Float {
            if (s1.length > 4) return levenshteinDistance(s1, s2).toFloat() / s1.length
            val f1 = Normalizer.normalize(s1, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            val f2 = Normalizer.normalize(s2, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            return if (f1.equals(f2, ignoreCase = true)) 0f else 1f
        }
    }
}

/** Scans a sequence of words as if they were one string; port of MultiScanner */
private class MultiScanner(words: List<RecognizedWord>) {
    val scanners = words.map { RectScanner(it) }
    var scannerIndex = 0

    var currentIndex: Pair<Int, Int>
        get() = Pair(scannerIndex, scanners[scannerIndex].currentIndex)
        set(v) {
            scannerIndex = v.first
            scanners[scannerIndex].currentIndex = v.second
            for (s in scanners.drop(scannerIndex + 1)) s.currentIndex = 0
        }

    val scanner: RectScanner
        get() {
            while (scanners[scannerIndex].isAtEnd && scannerIndex + 1 < scanners.size) scannerIndex++
            return scanners[scannerIndex]
        }

    val isAtEnd get() = scanner.isAtEnd

    fun scanString(s: String): StringRect? {
        if (s == " " && scannerIndex > 0 && scanner.currentIndex == 0) {
            return StringRect(" ", scanners[scannerIndex - 1].lastChar().rect)
        }
        return scanner.scanString(s)
    }

    fun scanWhitespace(): StringRect? {
        var sub = scanner.scanWhitespace() ?: return null
        while (true) {
            val s = scanner.scanWhitespace() ?: break
            sub = StringRect(sub.string + s.string, sub.rect.union(s.rect))
        }
        return sub
    }

    fun scanUpToWhitespace() = scanner.scanUpToWhitespace()
    fun scanInt() = scanner.scanInt()
    fun scanWord(w: String) = scanner.scanWord(w)
    fun scanAnyWord(words: List<String>) = scanner.scanAnyWord(words)
}

class HoursLanguage(
    val isoCode: String,
    val days: Map<Day, List<String>>,
    val open: String,
    val closed: String,
    val through: String,
    val noon: String,
    val midnight: String,
    val minuteSeparators: String,
) {
    val name: String get() = Locale(isoCode).getDisplayName(Locale.getDefault())
}

class HoursRecognizer {
    var onRecognize: ((String) -> Unit)? = null
    private val resultHistory = HashMap<String, Int>()
    var finished = false
        private set(v) {
            field = v
            if (v) onRecognize?.invoke(text)
        }
    var text = ""
        private set

    var language: HoursLanguage = lastLanguageSelected
        set(v) {
            field = v
            lastLanguageSelected = v
            UserPrefs.shared.hoursRecognizerLanguage.value = v.isoCode
        }

    fun restart() {
        text = ""
        resultHistory.clear()
        finished = false
    }

    /** Processes one frame of recognized words (rects with top-left origin, any units) */
    fun update(words: List<RecognizedWord>) {
        if (finished) return
        val resultString = recognize(words, language)
        if (resultString != "") {
            resultHistory[resultString] = (resultHistory[resultString] ?: 0) + 1
            val best = resultHistory.maxByOrNull { it.value }!!
            text = best.key
            finished = best.value >= 5
        }
    }

    companion object {
        val languageList: List<HoursLanguage> by lazy {
            val json = JSONObject(String(Assets.data("ocr/HoursRecognizer.json")))
            val langs = json.getJSONArray("languages")
            (0 until langs.length()).map { i ->
                val l = langs.getJSONObject(i)
                val daysJson = l.getJSONObject("days")
                val days = LinkedHashMap<Day, List<String>>()
                for (d in Day.entries) {
                    val a = daysJson.optJSONArray(d.name) ?: continue
                    days[d] = (0 until a.length()).map { a.getString(it) }
                }
                HoursLanguage(
                    l.getString("isoCode"), days, l.getString("open"), l.getString("closed"), l.getString("through"),
                    l.getString("noon"), l.getString("midnight"), l.getString("minuteSeparators"),
                )
            }
        }

        private var lastLanguageSelected: HoursLanguage = run {
            val raw = try {
                UserPrefs.shared.hoursRecognizerLanguage.value
            } catch (_: Exception) {
                null
            }
            languageList.firstOrNull { it.isoCode == raw } ?: languageList.first { it.isoCode == "en" }
        }

        // MARK: scanning tokens

        private fun scanModifier(s: MultiScanner, lang: HoursLanguage): TokenRC? {
            s.scanWord(lang.open)?.let { return TokenRC(Token.TModifier(Modifier.open), it.rect, it.string.length.toFloat()) }
            s.scanWord(lang.closed)?.let { return TokenRC(Token.TModifier(Modifier.closed), it.rect, it.string.length.toFloat()) }
            return null
        }

        private fun scanDay(s: MultiScanner, lang: HoursLanguage): TokenRC? {
            var bestDistance = 1f
            var bestDay: Day? = null
            var bestString: StringRect? = null
            for ((day, strings) in lang.days) {
                val r = s.scanAnyWord(strings) ?: continue
                if (r.first < bestDistance) {
                    bestDistance = r.first
                    bestDay = day
                    bestString = r.second
                }
            }
            if (bestDay != null && bestString != null) return TokenRC(Token.TDay(bestDay), bestString.rect, bestString.string.length.toFloat())
            return null
        }

        private fun scanTime(s: MultiScanner, lang: HoursLanguage): TokenRC? {
            val index = s.currentIndex
            s.scanString(lang.noon)?.let { return TokenRC(Token.TTime(Time(12, 0, true)), it.rect, 8f) }
            s.scanString(lang.midnight)?.let { return TokenRC(Token.TTime(Time(0, 0, true)), it.rect, 8f) }
            val hour = s.scanInt() ?: return null
            val iHour = hour.string.toIntOrNull()
            if (iHour != null && iHour in 0..24) {
                val index2 = s.currentIndex
                var minutes: StringRect? = null
                val sepFound = lang.minuteSeparators.map { it.toString() }.firstOrNull { s.scanString(it) != null } != null
                val minute = if (sepFound) s.scanInt() else null
                if (minute != null && minute.string.length == 2 && minute.string >= "00" && minute.string < "60") {
                    minutes = minute
                } else {
                    s.currentIndex = index2
                }
                s.scanWhitespace()
                val iMinutes = minutes?.string?.toInt() ?: 0
                (s.scanString("AM") ?: s.scanString("A.M."))?.let { am ->
                    return TokenRC(Token.TTime(Time(iHour % 12, iMinutes, true)), hour.rect.union(am.rect), if (minutes != null) 8f else 4f)
                }
                (s.scanString("PM") ?: s.scanString("P.M."))?.let { pm ->
                    return TokenRC(Token.TTime(Time(iHour % 12 + 12, iMinutes, true)), hour.rect.union(pm.rect), if (minutes != null) 8f else 4f)
                }
                // (upstream drops the minutes of 24-hour times here, turning 9:30 into 09:00)
                return TokenRC(
                    Token.TTime(Time(iHour, iMinutes, iHour > 12 || (hour.string >= "00" && hour.string <= "09"))),
                    if (minutes != null) hour.rect.union(minutes.rect) else hour.rect,
                    if (minutes != null) 6f else 1f,
                )
            }
            s.currentIndex = index
            return null
        }

        private fun scanDash(s: MultiScanner, lang: HoursLanguage): TokenRC? {
            val r = s.scanString("-") ?: s.scanWord(lang.through) ?: return null
            return TokenRC(Token.TDash, r.rect, r.string.length.toFloat())
        }

        private fun scanToken(s: MultiScanner, lang: HoursLanguage): TokenRC? =
            scanDay(s, lang) ?: scanTime(s, lang) ?: scanDash(s, lang) ?: scanModifier(s, lang)
                ?: s.scanUpToWhitespace()?.let { TokenRC(Token.TUnknown(it.string), it.rect, 0f) }

        // MARK: pipeline

        private fun getStringLines(all: List<RecognizedWord>): List<List<RecognizedWord>> {
            val lines = ArrayList<List<RecognizedWord>>()
            val list = all.toMutableList()
            while (list.isNotEmpty()) {
                val best = list.maxByOrNull { it.confidence }!!
                list.remove(best)
                val line = ArrayList<RecognizedWord>()
                line.add(best)
                var prev = best
                while (true) {
                    val candidates = list.filter { it.rect.maxX <= prev.rect.minX && it.rect.midY in prev.rect.minY..prev.rect.maxY }
                    if (candidates.isEmpty()) break
                    prev = candidates.minByOrNull { prev.rect.minX - it.rect.maxX }!!
                    line.add(0, prev)
                    list.remove(prev)
                }
                prev = best
                while (true) {
                    val candidates = list.filter { it.rect.minX >= prev.rect.maxX && it.rect.midY in prev.rect.minY..prev.rect.maxY }
                    if (candidates.isEmpty()) break
                    prev = candidates.minByOrNull { it.rect.minX - prev.rect.maxX }!!
                    line.add(prev)
                    list.remove(prev)
                }
                lines.add(line)
            }
            lines.sortBy { it.first().rect.minY }
            return lines
        }

        private fun tokensForStrings(words: List<RecognizedWord>, lang: HoursLanguage): List<TokenRC> {
            val list = ArrayList<TokenRC>()
            val s = MultiScanner(words)
            s.scanWhitespace()
            while (!s.isAtEnd) {
                scanToken(s, lang)?.let { list.add(it) }
                s.scanWhitespace()
            }
            return list
        }

        private fun removeUnknownTokens(lines0: List<List<TokenRC>>): List<List<TokenRC>> {
            val density = lines0.map { l -> l.count { !it.token.isUnknown }.toFloat() / l.size }
            var keep = lines0.indices.map { density[it] > 0.3f }
            keep = keep.indices.map { i -> i == 0 || i == keep.size - 1 || (keep[i] && (keep[i - 1] || keep[i + 1])) }
            return lines0.filterIndexed { i, _ -> keep[i] }.map { l -> l.filter { !it.token.isUnknown } }.filter { it.isNotEmpty() }
        }

        private fun homogeneousSequences(lines: List<List<TokenRC>>): List<MutableList<TokenRC>> {
            val sets = ArrayList<MutableList<TokenRC>>()
            for (line in lines) {
                val first = line.indexOfFirst { !it.token.isDash }
                if (first < 0) continue
                sets.add(mutableListOf(line[first]))
                var prevDash: TokenRC? = null
                for (tok in line.drop(first + 1)) {
                    val prev = sets.lastOrNull()?.firstOrNull()?.token
                    if (tok.token.isDash) {
                        prevDash = tok
                    } else if (prev != null && ((tok.token.isDay && prev.isDay) || (tok.token.isTime && prev.isTime) || (tok.token.isModifier && prev.isModifier))) {
                        if (prevDash != null && !prev.isModifier) sets.last().add(prevDash)
                        sets.last().add(tok)
                        prevDash = null
                    } else {
                        sets.add(mutableListOf(tok))
                        prevDash = null
                    }
                }
                sets.add(mutableListOf())
            }
            return sets.filter { it.isNotEmpty() }.toMutableList()
        }

        private fun goodTimes(tokenSet: List<TokenRC>): List<TokenRC>? {
            val list = tokenSet.toMutableList()
            val pairs = ArrayList<Pair<TokenRC, TokenRC>>()
            while (true) {
                val dash = list.indexOfFirst { it.token.isDash }
                if (dash < 0) break
                if (dash > 1 && dash + 1 < list.size) {
                    val priors = list.subList(0, dash - 1).toMutableList()
                    if (priors.size % 2 == 1) priors.removeAt(priors.indices.minByOrNull { priors[it].confidence }!!)
                    while (priors.isNotEmpty()) {
                        pairs.add(Pair(priors[0], priors[1]))
                        priors.removeAt(0)
                        priors.removeAt(0)
                    }
                    pairs.add(Pair(list[dash - 1], list[dash + 1]))
                    repeat(dash + 2) { list.removeAt(0) }
                } else {
                    list.removeAt(dash)
                }
            }
            if (list.size % 2 == 1) list.removeAt(list.indices.minByOrNull { list[it].confidence }!!)
            while (list.isNotEmpty()) {
                pairs.add(Pair(list[0], list[1]))
                list.removeAt(0)
                list.removeAt(0)
            }
            pairs.removeAll { it.first.token.toString() == "00:00" && it.second.token.toString() == "00:00" }
            val fixed = pairs.map { p ->
                val t1 = (p.first.token as? Token.TTime)?.time
                val t2 = (p.second.token as? Token.TTime)?.time
                if (t1 != null && t2 != null && !t1.is24 && !t2.is24 && t1.minutes >= t2.minutes && t2.minutes <= 12 * 60) {
                    Pair(p.first, TokenRC(Token.TTime(Time(t2.minutes / 60 + 12, t2.minutes % 60, true)), p.second.rect, p.second.confidence))
                } else {
                    p
                }
            }
            return if (fixed.isNotEmpty()) fixed.flatMap { listOf(it.first, it.second) } else null
        }

        private fun hoursForTokens(tokenLists: List<List<TokenRC>>): List<Pair<List<DayRange>, List<TimeRange>>> {
            val days = ArrayList<Day>()
            val times = ArrayList<Time>()
            val modifiers = ArrayList<Modifier>()
            val result = ArrayList<Pair<List<DayRange>, List<TimeRange>>>()
            fun flush() {
                val dayRange = when {
                    days.isEmpty() -> emptyList()
                    days.size == 2 -> listOf(DayRange(days[0], days[1]))
                    else -> days.map { DayRange(it, it) }
                }
                val timeRange = if (times.size >= 2) (0 until times.size - 1 step 2).map { TimeRange(times[it], times[it + 1]) } else emptyList()
                val mod = modifiers.lastOrNull()
                if (mod != null && dayRange.isNotEmpty()) {
                    result.add(Pair(dayRange, if (mod == Modifier.closed) emptyList() else listOf(TimeRange.open)))
                } else if (timeRange.isNotEmpty()) {
                    result.add(Pair(dayRange, timeRange))
                } else {
                    return
                }
                days.clear()
                times.clear()
                modifiers.clear()
            }
            for (line0 in tokenLists) {
                when (line0.first().token) {
                    is Token.TModifier -> {
                        modifiers.addAll(line0.map { (it.token as Token.TModifier).modifier })
                        if (days.isNotEmpty()) flush()
                    }
                    is Token.TDay -> {
                        val line = line0.toMutableList()
                        while (true) {
                            val di = line.indexOfFirst { it.token.isDash }
                            if (di < 0) break
                            if (di == 0 || di == line.size - 1) {
                                line.removeAt(di)
                                continue
                            }
                            var prev = (line[di - 1].token as Token.TDay).day
                            val next = (line[di + 1].token as Token.TDay).day
                            repeat(3) { line.removeAt(di - 1) }
                            days.add(prev)
                            while (prev != next) {
                                prev = prev.advanced(1)
                                days.add(prev)
                            }
                        }
                        days.addAll(line.map { (it.token as Token.TDay).day })
                        if (times.size >= 2 || modifiers.isNotEmpty()) flush()
                        times.clear()
                    }
                    is Token.TTime -> {
                        times.addAll(line0.map { (it.token as Token.TTime).time })
                        flush()
                    }
                    else -> {}
                }
            }
            flush()
            return result
        }

        private fun rangeForSet(set: Set<Day>): List<DayRange> {
            val list = ArrayList<DayRange>()
            var range: DayRange? = null
            for (d in Day.entries) {
                if (set.contains(d)) {
                    range = range?.let { DayRange(it.start, d) } ?: DayRange(d, d)
                } else {
                    range?.let { list.add(it) }
                    range = null
                }
            }
            range?.let { list.add(it) }
            return list.sortedBy { it.start }
        }

        private fun coalesceDays(ranges: List<Pair<List<DayRange>, List<TimeRange>>>): List<Pair<List<DayRange>, List<TimeRange>>> {
            val dict = LinkedHashMap<List<TimeRange>, MutableSet<Day>>()
            for ((dayRanges, times) in ranges) {
                val set = dict.getOrPut(times) { HashSet() }
                for (r in dayRanges) {
                    var d = r.start
                    // stride from start through end (no wrap-around, like Swift's stride)
                    if (r.start.ordinal <= r.end.ordinal) {
                        while (true) {
                            set.add(d)
                            if (d == r.end) break
                            d = d.advanced(1)
                        }
                    }
                }
            }
            return dict.map { (times, days) -> Pair(rangeForSet(days), times) }
                .sortedBy { it.first.firstOrNull()?.start?.ordinal ?: -1 }
        }

        private fun hoursString(ranges: List<Pair<List<DayRange>, List<TimeRange>>>): String =
            ranges.joinToString(", ") { (days, times) ->
                val sb = StringBuilder()
                if (days.isNotEmpty()) {
                    sb.append(days.sortedBy { it.start }.joinToString(",") { if (it.start == it.end) it.start.name else "${it.start.name}-${it.end.name}" })
                    sb.append(" ")
                }
                when {
                    times.isEmpty() -> sb.append(Modifier.closed.name)
                    times.size == 1 && times.first() == TimeRange.open -> sb.append(Modifier.open.name)
                    else -> sb.append(times.joinToString(",") { "${it.start.text}-${it.end.text}" })
                }
                sb.toString()
            }

        /** Turns recognized words into an opening_hours string, or "" if nothing was recognized */
        fun recognize(words: List<RecognizedWord>, lang: HoursLanguage): String {
            if (words.isEmpty()) return ""
            val stringLines = getStringLines(words)
            var tokenSets: List<List<TokenRC>> = stringLines.mapNotNull { line -> tokensForStrings(line, lang).ifEmpty { null } }
            tokenSets = removeUnknownTokens(tokenSets)
            var sets: MutableList<List<TokenRC>> = homogeneousSequences(tokenSets).mapNotNull {
                when (it.first().token) {
                    is Token.TTime -> goodTimes(it)
                    else -> it
                }
            }.toMutableList()
            var index = 1
            while (index < sets.size) {
                val prev = sets[index - 1].first().token
                val cur = sets[index].first().token
                val combine = when (prev) {
                    is Token.TTime -> cur.isTime
                    is Token.TModifier -> cur.isModifier
                    is Token.TDay -> cur.isDay
                    is Token.TDash -> cur.isDash
                    else -> false
                }
                if (combine) {
                    sets[index - 1] = sets[index - 1] + sets[index]
                    sets.removeAt(index)
                } else {
                    index++
                }
            }
            val result = coalesceDays(hoursForTokens(sets))
            return hoursString(result)
        }
    }
}
