package app.kwi

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import app.kwi.osm.MyUndoManager
import app.kwi.osm.OsmMapData
import app.kwi.osm.OsmMapDataHooks
import app.kwi.presets.PresetLanguages
import app.kwi.util.ArchivePath
import app.kwi.util.Assets
import app.kwi.util.Http
import app.kwi.util.KeyChain
import app.kwi.util.Localization
import app.kwi.util.MainThread
import app.kwi.util.PrefStore
import app.kwi.util.UserPrefs
import kotlinx.coroutines.Dispatchers

/** SharedPreferences-backed preference store (UserDefaults on iOS) */
class SharedPrefStore(context: Context, name: String) : PrefStore {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String?) {
        if (value == null) prefs.edit().remove(key).apply() else prefs.edit().putString(key, value).apply()
    }
}

class KwiApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this

        // main thread dispatching (DispatchQueue.main)
        val handler = Handler(Looper.getMainLooper())
        MainThread.dispatcher = object : MainThread.Dispatcher {
            override fun isMainThread() = Looper.myLooper() == Looper.getMainLooper()
            override fun post(block: () -> Unit) {
                handler.post(block)
            }

            override fun postDelayed(delayMillis: Long, block: () -> Unit) {
                handler.postDelayed(block, delayMillis)
            }
        }
        OsmMapData.mainDispatcher = Dispatchers.Main

        // Each time the main thread becomes idle we start a new undo group (CFRunLoopObserver on iOS)
        Looper.getMainLooper().queue.addIdleHandler {
            MyUndoManager.mainThreadDidGoIdle()
            true
        }

        // storage
        UserPrefs.store = SharedPrefStore(this, "kwi_prefs")
        KeyChain.store = SharedPrefStore(this, "kwi_keychain")
        ArchivePath.documentsDir = filesDir
        ArchivePath.cachesDir = cacheDir

        // bundled assets
        Assets.opener = { path ->
            try {
                assets.open(path)
            } catch (e: Exception) {
                null
            }
        }
        Assets.lister = { path -> assets.list(path)?.toList() ?: emptyList() }
        Localization.assetLoader = { path -> Assets.dataOrNull(path) }
        PresetLanguages.systemLocales = {
            val list = resources.configuration.locales
            List(list.size()) { list[it] }
        }

        // networking
        Http.appName = appName
        Http.appVersion = appVersion
        Http.systemDescription = "Android ${Build.VERSION.RELEASE}; ${Build.MODEL}"
        OsmMapDataHooks.appNameAndVersion = { "$appName $appVersion" }
    }

    companion object {
        lateinit var instance: KwiApplication
            private set

        const val appName = "Kwi"
        val appVersion: String get() = BuildConfig.VERSION_NAME
    }
}
