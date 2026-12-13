// Port of Shared/Utility/PersistentWebCache.swift

package app.kwi.util

import android.util.LruCache
import java.io.File
import java.net.URLEncoder
import java.util.Date
import java.util.concurrent.Executors

class WebCacheError(message: String) : Exception(message)

/**
 * A two level (memory + disk) cache of objects downloaded from the web.
 * `sizeOf` returns the memory cost of an object.
 */
class PersistentWebCache<T : Any>(name: String, memorySize: Int, daysToKeep: Double, private val sizeOf: (T) -> Int = { 1 }) {
    private val cacheDirectory: File = ArchivePath.WebCache(encodeKey(name)).file()
    private val memoryCache = object : LruCache<String, T>(memorySize) {
        override fun sizeOf(key: String, value: T): Int = maxOf(1, this@PersistentWebCache.sizeOf(value))
    }

    /** Objects being downloaded, each with completions to call when it becomes available. */
    private val pending = HashMap<String, MutableList<(Result<T>) -> Unit>>()

    init {
        cacheDirectory.mkdirs()
        removeObjectsAsyncOlderThan(Date(System.currentTimeMillis() - (daysToKeep * 24 * 60 * 60 * 1000).toLong()))
    }

    fun fileList(): List<File> = cacheDirectory.listFiles()?.filter { it.isFile && !it.name.startsWith(".") } ?: emptyList()

    fun allKeys(): List<String> = fileList().map { java.net.URLDecoder.decode(it.name, "UTF-8") }

    fun resetMemoryCache() = memoryCache.evictAll()

    /** Returns the object only if it is in the memory cache */
    fun peek(cacheKey: String): T? = memoryCache.get(cacheKey)

    fun removeAllObjects() {
        for (f in fileList()) f.delete()
        memoryCache.evictAll()
    }

    private fun removeObjectsAsyncOlderThan(expiration: Date) {
        executor.execute {
            for (f in fileList()) if (f.lastModified() < expiration.time) f.delete()
        }
    }

    fun getDiskCacheSize(): Pair<Long, Int> {
        var size = 0L
        var count = 0
        for (f in fileList()) {
            size += f.length()
            count += 1
        }
        return Pair(size, count)
    }

    /**
     * Retrieve an object with a specified cacheKey, downloading and caching the object if it doesn't exist.
     * If the object exists in memory it is returned synchronously; otherwise null is returned and
     * completion is called later on the main thread.
     */
    fun obj(
        cacheKey: String,
        fallbackURL: () -> String?,
        objectForData: (ByteArray) -> T?,
        completion: (Result<T>) -> Unit,
    ): T? {
        memoryCache.get(cacheKey)?.let { return it }
        pending[cacheKey]?.let {
            it.add(completion)
            return null
        }
        pending[cacheKey] = mutableListOf(completion)

        fun processData(result: Result<ByteArray>): Boolean {
            val r: Result<T> = result.fold(
                onSuccess = { data ->
                    val o = objectForData(data)
                    if (o != null) Result.success(o) else Result.failure(WebCacheError("objectForData() failed"))
                },
                onFailure = { Result.failure(it) },
            )
            MainThread.async {
                r.getOrNull()?.let { memoryCache.put(cacheKey, it) }
                val list = pending.remove(cacheKey) ?: emptyList()
                for (c in list) c(r)
            }
            return r.isSuccess
        }

        executor.execute {
            val file = File(cacheDirectory, encodeKey(cacheKey))
            val diskData = try {
                if (file.exists()) file.readBytes() else null
            } catch (e: Exception) {
                null
            }
            if (diskData != null) {
                processData(Result.success(diskData))
            } else {
                val url = fallbackURL()
                if (url == null) {
                    processData(Result.failure(WebCacheError("urlFunction() failed")))
                } else {
                    val result = try {
                        Result.success(Http.dataBlocking(HttpRequest(url).setUserAgent().setReferrer()))
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    if (processData(result)) {
                        result.getOrNull()?.let { data ->
                            try {
                                val tmp = File(file.path + ".tmp")
                                tmp.writeBytes(data)
                                tmp.renameTo(file)
                            } catch (e: Exception) {
                            }
                        }
                    }
                }
            }
        }
        return null
    }

    companion object {
        private val executor = Executors.newFixedThreadPool(6) { r -> Thread(r, "kwi-webcache").apply { isDaemon = true } }

        fun encodeKey(string: String): String = URLEncoder.encode(string, "UTF-8")
    }
}
