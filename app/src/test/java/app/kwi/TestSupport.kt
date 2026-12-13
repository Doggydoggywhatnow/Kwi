package app.kwi

import app.kwi.db.Database
import app.kwi.util.MemoryPrefStore
import app.kwi.util.UserPrefs

object TestSupport {
    fun setUp() {
        Database.enabled = false
        UserPrefs.store = MemoryPrefStore()
    }
}
