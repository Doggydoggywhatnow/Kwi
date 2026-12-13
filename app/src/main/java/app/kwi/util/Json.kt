// Helpers equivalent to Swift's AnyJSON / JSONSerialization usage

package app.kwi.util

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

object Json {
    fun parse(text: String): Any? = try {
        JSONTokener(text).nextValue()
    } catch (e: Exception) {
        null
    }

    fun parse(data: ByteArray): Any? = parse(String(data, Charsets.UTF_8))

    /** Convert org.json values into plain Kotlin Map/List/String/Number/Boolean/null */
    fun unwrap(v: Any?): Any? = when (v) {
        is JSONObject -> toMap(v)
        is JSONArray -> toList(v)
        JSONObject.NULL -> null
        else -> v
    }

    fun toMap(o: JSONObject): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        for (k in o.keys()) m[k] = unwrap(o.get(k))
        return m
    }

    fun toList(a: JSONArray): List<Any?> = List(a.length()) { unwrap(a.get(it)) }

    fun parseToNative(text: String): Any? = unwrap(parse(text))

    fun toJson(v: Any?): Any? = when (v) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().also { o -> for ((k, x) in v) o.put(k.toString(), toJson(x)) }
        is List<*> -> JSONArray().also { a -> for (x in v) a.put(toJson(x)) }
        is Array<*> -> JSONArray().also { a -> for (x in v) a.put(toJson(x)) }
        else -> v
    }

    fun stringify(v: Any?): String = toJson(v).toString()
}
