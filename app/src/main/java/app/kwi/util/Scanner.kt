// A minimal port of Foundation's Scanner, used for parsing coordinates

package app.kwi.util

class Scanner(val string: String) {
    var currentIndex = 0
    /** Characters skipped before each scan operation; null skips nothing */
    var charactersToBeSkipped: ((Char) -> Boolean)? = { it.isWhitespace() }

    val isAtEnd: Boolean
        get() {
            skip()
            return currentIndex >= string.length
        }

    private fun skip() {
        val s = charactersToBeSkipped ?: return
        while (currentIndex < string.length && s(string[currentIndex])) currentIndex++
    }

    fun scanString(s: String): String? {
        skip()
        if (string.startsWith(s, currentIndex)) {
            currentIndex += s.length
            return s
        }
        return null
    }

    fun scanAnyCharacter(from: String): String? {
        for (ch in from) {
            scanString(ch.toString())?.let { return it }
        }
        return null
    }

    fun scanCharacters(from: (Char) -> Boolean): String? {
        skip()
        val start = currentIndex
        while (currentIndex < string.length && from(string[currentIndex])) currentIndex++
        return if (currentIndex > start) string.substring(start, currentIndex) else null
    }

    fun scanCharacters(from: String): String? = scanCharacters { from.indexOf(it) >= 0 }

    fun scanUpToCharacters(from: (Char) -> Boolean): String? {
        skip()
        val start = currentIndex
        while (currentIndex < string.length && !from(string[currentIndex])) currentIndex++
        return if (currentIndex > start) string.substring(start, currentIndex) else null
    }

    fun scanInt(): Int? {
        skip()
        val start = currentIndex
        var i = currentIndex
        if (i < string.length && (string[i] == '-' || string[i] == '+')) i++
        val digitsStart = i
        while (i < string.length && string[i].isAsciiDigit()) i++
        if (i == digitsStart) return null
        val v = string.substring(start, i).toIntOrNull() ?: return null
        currentIndex = i
        return v
    }

    fun scanDouble(): Double? {
        skip()
        val start = currentIndex
        var i = currentIndex
        if (i < string.length && (string[i] == '-' || string[i] == '+')) i++
        var digits = 0
        while (i < string.length && string[i].isAsciiDigit()) { i++; digits++ }
        if (i < string.length && string[i] == '.') {
            i++
            while (i < string.length && string[i].isAsciiDigit()) { i++; digits++ }
        }
        if (digits == 0) return null
        // exponent
        if (i < string.length && (string[i] == 'e' || string[i] == 'E')) {
            var j = i + 1
            if (j < string.length && (string[j] == '-' || string[j] == '+')) j++
            val expStart = j
            while (j < string.length && string[j].isAsciiDigit()) j++
            if (j > expStart) i = j
        }
        val v = string.substring(start, i).toDoubleOrNull() ?: return null
        currentIndex = i
        return v
    }

    private fun Char.isAsciiDigit() = this in '0'..'9'
}

/** A small subset of Foundation's URLComponents */
class UrlComponents private constructor(
    val scheme: String?,
    val host: String?,
    val path: String,
    val queryItems: List<Pair<String, String?>>?,
    val fragment: String?,
) {
    fun query(name: String): String? = queryItems?.firstOrNull { it.first == name }?.second

    companion object {
        fun parse(url: String): UrlComponents? {
            var rest = url
            var fragment: String? = null
            rest.indexOf('#').takeIf { it >= 0 }?.let {
                fragment = decode(rest.substring(it + 1))
                rest = rest.substring(0, it)
            }
            var query: String? = null
            rest.indexOf('?').takeIf { it >= 0 }?.let {
                query = rest.substring(it + 1)
                rest = rest.substring(0, it)
            }
            var scheme: String? = null
            val colon = rest.indexOf(':')
            if (colon > 0 && rest.substring(0, colon).all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' } && rest[0].isLetter()) {
                scheme = rest.substring(0, colon).lowercase()
                rest = rest.substring(colon + 1)
            }
            var host: String? = null
            if (rest.startsWith("//")) {
                rest = rest.substring(2)
                val slash = rest.indexOf('/').let { if (it < 0) rest.length else it }
                var authority = rest.substring(0, slash)
                rest = rest.substring(slash)
                authority.indexOf('@').takeIf { it >= 0 }?.let { authority = authority.substring(it + 1) }
                if (!authority.startsWith("[")) authority.indexOf(':').takeIf { it >= 0 }?.let { authority = authority.substring(0, it) }
                host = authority.lowercase()
            }
            if (rest.any { it == ' ' }) return null
            val items = query?.let { q ->
                q.split('&').filter { it.isNotEmpty() }.map { item ->
                    val eq = item.indexOf('=')
                    if (eq < 0) Pair(decode(item), null) else Pair(decode(item.substring(0, eq)), decode(item.substring(eq + 1)))
                }
            }
            return UrlComponents(scheme, host, decode(rest), items, fragment)
        }

        private fun decode(s: String): String = try {
            java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            s
        }
    }
}
