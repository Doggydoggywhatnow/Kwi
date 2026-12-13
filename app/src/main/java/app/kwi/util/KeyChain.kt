// Port of Shared/Utility/KeyChain.swift
// On Android secrets are kept in a private SharedPreferences file inside the app sandbox.

package app.kwi.util

object KeyChain {
    var store: PrefStore = MemoryPrefStore()

    fun getStringForIdentifier(identifier: String): String? = store.getString(identifier)

    fun setString(value: String, forIdentifier: String): Boolean {
        store.putString(forIdentifier, value)
        return true
    }

    fun deleteString(forIdentifier: String) = store.putString(forIdentifier, null)
}
