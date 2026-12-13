// Port of Shared/Utility/MostRecentlyUsed.swift

package app.kwi.util

class MostRecentlyUsed<T>(val maxCount: Int, private val pref: Pref<List<T>>) {
    var items: MutableList<T> = (pref.value ?: emptyList()).toMutableList()
        private set

    val count get() = items.size

    fun remove(item: T) {
        items.removeAll { it == item }
        pref.value = items.toList()
    }

    fun updateWith(item: T) {
        items.removeAll { it == item }
        items.add(0, item)
        while (items.size > maxCount) items.removeAt(items.size - 1)
        pref.value = items.toList()
    }
}
