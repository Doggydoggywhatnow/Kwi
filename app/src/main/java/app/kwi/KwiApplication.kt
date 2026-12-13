package app.kwi

import android.app.Application

class KwiApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: KwiApplication
            private set
    }
}
