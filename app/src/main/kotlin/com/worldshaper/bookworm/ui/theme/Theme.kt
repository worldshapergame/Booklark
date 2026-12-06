package com.worldshaper.bookworm.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.worldshaper.bookworm.data.ThemeMode

/** Colours of an old library: parchment and leaf green by day, walnut and brass by night. */
object BookwormColors {
    val Leaf = Color(0xFF2F6B4F)
    val LeafLight = Color(0xFF8FD3AE)
    val Brass = Color(0xFFA6783A)
    val BrassLight = Color(0xFFD8B56A)
    val Oxblood = Color(0xFF7A2E2E)
    val Parchment = Color(0xFFF4EBDD)
    val Paper = Color(0xFFFBF6EE)
    val Ink = Color(0xFF2A2119)
    val Walnut = Color(0xFF17120E)
    val WalnutSurface = Color(0xFF231B15)
    val Cream = Color(0xFFEDE3D2)
}

private val Light = lightColorScheme(
    primary = BookwormColors.Leaf, onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEBD9), onPrimaryContainer = Color(0xFF0B2E1F),
    secondary = BookwormColors.Brass, onSecondary = Color.White,
    secondaryContainer = Color(0xFFF1DDB8), onSecondaryContainer = Color(0xFF3A2708),
    tertiary = BookwormColors.Oxblood, onTertiary = Color.White,
    background = BookwormColors.Parchment, onBackground = BookwormColors.Ink,
    surface = BookwormColors.Paper, onSurface = BookwormColors.Ink,
    surfaceVariant = Color(0xFFEADFCC), onSurfaceVariant = Color(0xFF5A4C3D),
    surfaceContainer = Color(0xFFF3EADB), surfaceContainerHigh = Color(0xFFEDE2D0), surfaceContainerHighest = Color(0xFFE6DAC6),
    surfaceContainerLow = Color(0xFFF7F0E4), surfaceContainerLowest = Color.White,
    outline = Color(0xFF8C7B67), outlineVariant = Color(0xFFD5C7B2),
)

private val Dark = darkColorScheme(
    primary = BookwormColors.LeafLight, onPrimary = Color(0xFF0B2E1F),
    primaryContainer = Color(0xFF1E4A36), onPrimaryContainer = Color(0xFFCDEBD9),
    secondary = BookwormColors.BrassLight, onSecondary = Color(0xFF3A2708),
    secondaryContainer = Color(0xFF5A4218), onSecondaryContainer = Color(0xFFF1DDB8),
    tertiary = Color(0xFFE29A8F), onTertiary = Color(0xFF3F0E0B),
    background = BookwormColors.Walnut, onBackground = BookwormColors.Cream,
    surface = BookwormColors.WalnutSurface, onSurface = BookwormColors.Cream,
    surfaceVariant = Color(0xFF3A2F25), onSurfaceVariant = Color(0xFFCDBFAC),
    surfaceContainer = Color(0xFF2A211A), surfaceContainerHigh = Color(0xFF32281F), surfaceContainerHighest = Color(0xFF3C3127),
    surfaceContainerLow = Color(0xFF1F1813), surfaceContainerLowest = Color(0xFF120D0A),
    outline = Color(0xFF9C8B76), outlineVariant = Color(0xFF4A3E33),
)

private val Serif = FontFamily.Serif

private val Type = Typography().let { t ->
    t.copy(
        headlineSmall = t.headlineSmall.copy(fontFamily = Serif, fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontFamily = Serif, fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontFamily = Serif, fontWeight = FontWeight.SemiBold),
        titleSmall = t.titleSmall.copy(fontFamily = Serif),
    )
}

/** Small caps-like label used on shelf plates and badges. */
val PlateText = TextStyle(fontFamily = Serif, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 0.6.sp)

@Composable
fun BookwormTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, content = content)
}
