// Port of Direction/DirectionViewController.swift, MeasureDirectionViewModel.swift and HeadingProvider.swift

package app.kwi.ui.measure

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.location.LocationProvider
import app.kwi.ui.Kwi
import app.kwi.ui.Modals
import app.kwi.util.tr
import app.kwi.util.trf
import kotlin.math.PI
import kotlin.math.roundToInt

fun presentDirection(key: String, value: String?, setValue: (String) -> Unit) {
    Modals.present { dismiss -> DirectionPage(key, value, { setValue(it); dismiss() }, dismiss) }
}

/** The true heading in whole degrees, 0..359 */
private fun degrees(radians: Double): Int {
    var d = (radians * 180 / PI).roundToInt() % 360
    if (d < 0) d += 360
    return d
}

@Composable
fun DirectionPage(key: String, oldValue: String?, onSet: (String) -> Unit, onCancel: () -> Unit) {
    val provider = LocationProvider.shared
    val available = remember { provider.isHeadingAvailable }
    var heading by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(Unit) {
        val owner = Any()
        provider.onChangeHeading.subscribe(owner) { heading = degrees(it.heading) }
        provider.startHeading()
        onDispose {
            provider.stopHeading()
            provider.onChangeHeading.unsubscribe(owner)
        }
    }
    Column(
        Modifier.fillMaxSize().background(Kwi.colors.groupedBackground).windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    ) {
        Text(tr("Measure Direction"), color = Kwi.colors.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(tr("Point your phone in the direction the object faces."), color = Kwi.colors.label, fontSize = 17.sp, textAlign = TextAlign.Center)
        Text(
            if (!available) "🤷‍♂️" else heading?.toString() ?: "...",
            color = Kwi.colors.label,
            fontSize = 80.sp,
            fontWeight = FontWeight.Light,
        )
        val oldText = when {
            !available -> tr("This device is not able to provide heading data.")
            !oldValue.isNullOrEmpty() -> trf("Old value: %@", oldValue)
            else -> null
        }
        oldText?.let { Text(it, color = Kwi.colors.secondaryLabel, fontSize = 15.sp, textAlign = TextAlign.Center) }
        val h = heading
        if (available && h != null) {
            Text(
                trf("Update '%@' tag", key),
                color = Color.White,
                fontSize = 17.sp,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Kwi.colors.link).clickable { onSet("$h") }.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        Text(
            if (available) tr("Cancel") else tr("Back"),
            color = Kwi.colors.link,
            fontSize = 17.sp,
            modifier = Modifier.clickable(onClick = onCancel).padding(12.dp),
        )
    }
}
