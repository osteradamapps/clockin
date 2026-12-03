package com.osteradamapps.clockin.ui.theme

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

/** Brand colours sampled from the logo: gold #B49D5E on cream #F2ECE0. */
object Brand {
    val Gold = Color(0xFFB49D5E)
    val Cream = Color(0xFFF2ECE0)
    val GoldDeep = Color(0xFF6E5A22)   // text-safe gold (≥ 4.5:1 on cream)
    val Ink = Color(0xFF2A251A)
}

private val Light = lightColorScheme(
    primary = Brand.GoldDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE8DCB8),
    onPrimaryContainer = Color(0xFF241A00),
    secondary = Color(0xFF6A5D40),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF1E1BC),
    onSecondaryContainer = Color(0xFF231A05),
    tertiary = Color(0xFF4B6546),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCDEBC4),
    onTertiaryContainer = Color(0xFF082008),
    background = Brand.Cream,
    onBackground = Brand.Ink,
    surface = Color(0xFFF8F4EA),
    onSurface = Brand.Ink,
    surfaceVariant = Color(0xFFE9E1CF),
    onSurfaceVariant = Color(0xFF4C4535),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFBF7EE),
    surfaceContainer = Color(0xFFF4EEE1),
    surfaceContainerHigh = Color(0xFFEDE6D6),
    surfaceContainerHighest = Color(0xFFE6DFCD),
    outline = Color(0xFF7E7563),
    outlineVariant = Color(0xFFD0C6B1),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFDCC48A),
    onPrimary = Color(0xFF3B2F05),
    primaryContainer = Color(0xFF55461A),
    onPrimaryContainer = Color(0xFFF8E0A6),
    secondary = Color(0xFFD5C5A1),
    onSecondary = Color(0xFF392F16),
    secondaryContainer = Color(0xFF51462A),
    onSecondaryContainer = Color(0xFFF2E1BB),
    tertiary = Color(0xFFB2CFA9),
    onTertiary = Color(0xFF1E361B),
    tertiaryContainer = Color(0xFF344C30),
    onTertiaryContainer = Color(0xFFCDEBC4),
    background = Color(0xFF1C1A16),
    onBackground = Color(0xFFE9E2D4),
    surface = Color(0xFF1C1A16),
    onSurface = Color(0xFFE9E2D4),
    surfaceVariant = Color(0xFF4C4535),
    onSurfaceVariant = Color(0xFFCFC6B2),
    surfaceContainerLow = Color(0xFF24211C),
    surfaceContainer = Color(0xFF28251F),
    surfaceContainerHigh = Color(0xFF33302A),
    surfaceContainerHighest = Color(0xFF3E3A33),
    outline = Color(0xFF989080),
    outlineVariant = Color(0xFF4C4535),
)

private val BaseTypography = Typography()

val ClockDigits = TextStyle(
    fontFamily = FontFamily.Default,
    fontWeight = FontWeight.Light,
    fontSize = 72.sp,
    lineHeight = 76.sp,
    letterSpacing = (-1).sp,
)

@Composable
fun ShaotTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) Dark else Light,
        typography = BaseTypography,
        content = content,
    )
}
