package app.kwi.util

import java.util.concurrent.Executors

/**
 * Abstraction over the UI thread so that core (non-UI) code can be unit tested on the JVM.
 * On Android, KwiApplication installs a Handler-backed dispatcher. In tests everything runs inline.
 */
object MainThread {
    interface Dispatcher {
        fun isMainThread(): Boolean
        fun post(block: () -> Unit)
        fun postDelayed(delayMillis: Long, block: () -> Unit)
    }

    var dispatcher: Dispatcher = object : Dispatcher {
        override fun isMainThread() = true
        override fun post(block: () -> Unit) = block()
        override fun postDelayed(delayMillis: Long, block: () -> Unit) = block()
    }

    val isMainThread: Boolean get() = dispatcher.isMainThread()

    /** Equivalent of DispatchQueue.main.async */
    fun async(block: () -> Unit) = dispatcher.post(block)

    /** Equivalent of DispatchQueue.main.asyncAfter */
    fun asyncAfter(seconds: Double, block: () -> Unit) =
        dispatcher.postDelayed((seconds * 1000).toLong(), block)

    /** Run on main thread immediately if already there, else post */
    fun run(block: () -> Unit) {
        if (isMainThread) block() else dispatcher.post(block)
    }
}

/** Equivalent of DispatchQueue.global().async */
object Background {
    private val pool = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "kwi-background").apply { isDaemon = true }
    }

    fun async(block: () -> Unit) {
        pool.execute(block)
    }
}
