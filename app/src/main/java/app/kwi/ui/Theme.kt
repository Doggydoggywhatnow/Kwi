// Colors matching the iOS system colors used by the original app

package app.kwi.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class KwiColors(
    val groupedBackground: Color,
    val cellBackground: Color,
    val label: Color,
    val secondaryLabel: Color,
    val tertiaryLabel: Color,
    val placeholder: Color,
    val separator: Color,
    val link: Color,
    val navBar: Color,
    val orange: Color,
    val red: Color,
    val green: Color,
    val highlight: Color,
)

val LightKwiColors = KwiColors(
    groupedBackground = Color(0xFFF2F2F7),
    cellBackground = Color.White,
    label = Color.Black,
    secondaryLabel = Color(0x993C3C43),
    tertiaryLabel = Color(0x4D3C3C43),
    placeholder = Color(0x4D3C3C43),
    separator = Color(0xFFC6C6C8),
    link = Color(0xFF007AFF),
    navBar = Color(0xFFF9F9F9),
    orange = Color(0xFFFF9500),
    red = Color(0xFFFF3B30),
    green = Color(0xFF34C759),
    highlight = Color(0xFFD1D1D6),
)

val DarkKwiColors = KwiColors(
    groupedBackground = Color.Black,
    cellBackground = Color(0xFF1C1C1E),
    label = Color.White,
    secondaryLabel = Color(0x99EBEBF5),
    tertiaryLabel = Color(0x4DEBEBF5),
    placeholder = Color(0x4DEBEBF5),
    separator = Color(0xFF38383A),
    link = Color(0xFF0A84FF),
    navBar = Color(0xFF1C1C1E),
    orange = Color(0xFFFF9F0A),
    red = Color(0xFFFF453A),
    green = Color(0xFF30D158),
    highlight = Color(0xFF3A3A3C),
)

val LocalKwiColors = staticCompositionLocalOf { LightKwiColors }

object Kwi {
    val colors: KwiColors
        @Composable get() = LocalKwiColors.current
}

@Composable
fun kwiColorsForSystem(): KwiColors = if (isSystemInDarkTheme()) DarkKwiColors else LightKwiColors
