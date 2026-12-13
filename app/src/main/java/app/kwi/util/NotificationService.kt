// Port of Shared/Utility/NotificationService.swift

package app.kwi.util

import java.lang.ref.WeakReference

class NotificationService<T> {
    private class Subscriber<T>(obj: Any, val callback: (T) -> Unit) {
        val ref = WeakReference(obj)
    }

    private val subscribers = mutableListOf<Subscriber<T>>()

    fun subscribe(observer: Any, handler: (T) -> Unit) {
        synchronized(subscribers) {
            subscribers.removeAll { it.ref.get() === observer || it.ref.get() == null }
            subscribers.add(Subscriber(observer, handler))
        }
    }

    fun unsubscribe(observer: Any) {
        synchronized(subscribers) {
            subscribers.removeAll { it.ref.get() === observer || it.ref.get() == null }
        }
    }

    fun notify(result: T) {
        val current = synchronized(subscribers) {
            subscribers.removeAll { it.ref.get() == null }
            subscribers.toList()
        }
        if (MainThread.isMainThread) {
            for (s in current) s.callback(result)
        } else {
            for (s in current) MainThread.async { s.callback(result) }
        }
    }
}

fun NotificationService<Unit>.notify() = notify(Unit)

/** Port of the Swift `@Notify` property wrapper */
class Notify<T>(initial: T) {
    private val service = NotificationService<T>()
    var value: T = initial
        set(newValue) {
            field = newValue
            service.notify(newValue)
        }

    fun subscribe(observer: Any, handler: (T) -> Unit) = service.subscribe(observer, handler)

    fun callAndSubscribe(observer: Any, handler: (T) -> Unit) {
        handler(value)
        service.subscribe(observer, handler)
    }

    fun unsubscribe(observer: Any) = service.unsubscribe(observer)
}
