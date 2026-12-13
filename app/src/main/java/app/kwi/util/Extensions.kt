// Ports of small Swift extensions: String+Ext, Array+Extension, CharacterSet+Extension, Dictionary+Extension

package app.kwi.util

import java.net.URLDecoder
import java.net.URLEncoder

fun String.addingPercentEncodingForNonASCII(): String {
    val sb = StringBuilder()
    for (b in this.toByteArray(Charsets.UTF_8)) {
        val v = b.toInt() and 0xff
        if (v in 33..127) sb.append(v.toChar()) else sb.append("%" + v.toString(16).uppercase())
    }
    return sb.toString()
}

/** Percent-encode everything except ASCII 32..127, and always encode '%' */
fun String.percentEncodedAsciiExceptPercent(): String {
    val sb = StringBuilder()
    for (b in this.toByteArray(Charsets.UTF_8)) {
        val v = b.toInt() and 0xff
        if (v in 32..127 && v != '%'.code) sb.append(v.toChar())
        else sb.append("%" + String.format("%02X", v))
    }
    return sb.toString()
}

fun String.removingPercentEncoding(): String? = try {
    URLDecoder.decode(this.replace("+", "%2B"), "UTF-8")
} catch (e: Exception) {
    null
}

fun String.urlQueryEncoded(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")

/** Returns consecutive-duplicate-free sequence */
fun <T> List<T>.removingDuplicatedItems(): List<T> {
    val result = ArrayList<T>(size)
    var prev: Any? = Any()
    for (e in this) {
        if (e != prev) {
            result.add(e)
            prev = e
        }
    }
    return result
}

fun <K, V, T> Map<K, V>.mapValuesWithKeys(transform: (K, V) -> T): Map<K, T> =
    entries.associate { it.key to transform(it.key, it.value) }

fun <K, V, T : Any> Map<K, V>.compactMapValuesWithKeys(transform: (K, V) -> T?): Map<K, T> {
    val result = HashMap<K, T>()
    for ((k, v) in this) transform(k, v)?.let { result[k] = it }
    return result
}

fun String.hasPrefix(p: String) = startsWith(p)
fun String.hasSuffix(p: String) = endsWith(p)

/** Like Swift's Double(String) — returns null on failure, accepts leading/trailing whitespace? No. */
fun String.toDoubleStrict(): Double? = if (isEmpty() || this.trim() != this) null else toDoubleOrNull()
