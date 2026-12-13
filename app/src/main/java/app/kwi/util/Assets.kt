// Access to bundled resources (Bundle.main in iOS)

package app.kwi.util

import java.io.File
import java.io.InputStream

object Assets {
    /** Opens an asset by relative path. Installed by KwiApplication (AssetManager); JVM tests use a directory. */
    var opener: (String) -> InputStream? = { path ->
        val f = File(System.getProperty("kwi.assets") ?: "app/src/main/assets", path)
        if (f.exists()) f.inputStream() else null
    }

    /** Lists files in an asset folder */
    var lister: (String) -> List<String> = { path ->
        File(System.getProperty("kwi.assets") ?: "app/src/main/assets", path).list()?.toList() ?: emptyList()
    }

    fun open(path: String): InputStream = opener(path) ?: throw java.io.FileNotFoundException(path)

    fun data(path: String): ByteArray = open(path).use { it.readBytes() }

    fun dataOrNull(path: String): ByteArray? = try {
        opener(path)?.use { it.readBytes() }
    } catch (e: Exception) {
        null
    }

    fun string(path: String): String = String(data(path), Charsets.UTF_8)

    fun list(path: String): List<String> = lister(path)
}
