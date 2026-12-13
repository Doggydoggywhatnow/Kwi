// Port of Shared/PresetsDatabase/NsiLogoDatabase.swift

package app.kwi.presets

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.kwi.BuildConfig
import app.kwi.util.PersistentWebCache
import java.util.concurrent.ConcurrentHashMap

class NsiLogoDatabase private constructor() {
    val logoCache: PersistentWebCache<Bitmap> by lazy {
        PersistentWebCache("presetLogoCache", 5_000_000, 30.0) { it.byteCount }
    }

    /**
     * Logos are served from a mirror of the NSI brand icons, laid out as <base>/<featureID>.png.
     * The base URL is configured with the gradle property kwi.nsiLogoBaseUrl; with none configured
     * no logos are fetched and the preset's icon is used instead.
     */
    fun retrieveLogoForNsiItem(featureID: String, whenFinished: (Bitmap) -> Unit): Bitmap? {
        val base = BuildConfig.NSI_LOGO_BASE_URL
        if (base.isEmpty()) return null
        return logoCache.obj(
            featureID,
            fallbackURL = { base.trimEnd('/') + "/" + featureID + ".png" },
            objectForData = { BitmapFactory.decodeByteArray(it, 0, it.size) },
            completion = { r -> r.getOrNull()?.let(whenFinished) },
        )
    }

    companion object {
        val shared = NsiLogoDatabase()
    }
}

private val nsiLogos = ConcurrentHashMap<String, Bitmap>()

/**
 * The logo for an NSI brand feature, or null if this isn't an NSI feature or the logo isn't available.
 * If the logo must be downloaded then callback is called when it arrives.
 */
fun PresetFeature.nsiLogo(callback: ((Bitmap) -> Unit)?): Bitmap? {
    if (!nsiSuggestion) return null
    nsiLogos[featureID]?.let { return it }
    if (callback == null) return null
    val icon = NsiLogoDatabase.shared.retrieveLogoForNsiItem(featureID) { img ->
        nsiLogos[featureID] = img
        callback(img)
    }
    if (icon != null) nsiLogos[featureID] = icon
    return icon
}
