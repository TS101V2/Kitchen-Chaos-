package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = FlameOrangeBright,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF5A200E),
    onPrimaryContainer = Color(0xFFFFDBD0),
    secondary = SaffronGold,
    onSecondary = EspressoInk,
    secondaryContainer = Color(0xFF4B3608),
    onSecondaryContainer = Color(0xFFFFE7B3),
    tertiary = BasilGreen,
    onTertiary = Color.White,
    background = KitchenNightBg,
    onBackground = CreamText,
    surface = KitchenNightSurface,
    onSurface = CreamText,
    surfaceVariant = KitchenNightCard,
    onSurfaceVariant = WarmTaupe,
    error = CrimsonAlert,
    onError = Color.White
)

private val LightColorScheme = lightColorScheme(
    primary = FlameTerracotta,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBD0),
    onPrimaryContainer = Color(0xFF451205),
    secondary = SaffronGold,
    onSecondary = EspressoInk,
    secondaryContainer = Color(0xFFFFECC4),
    onSecondaryContainer = Color(0xFF3E2B00),
    tertiary = BasilGreen,
    onTertiary = Color.White,
    background = WarmCreamBg,
    onBackground = EspressoInk,
    surface = WarmCardLight,
    onSurface = EspressoInk,
    surfaceVariant = WarmCreamSurface,
    onSurfaceVariant = CocoaMuted,
    error = CrimsonAlert,
    onError = Color.White
)

private val KitchenShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun KitchenChaosTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = KitchenTypography,
        shapes = KitchenShapes,
        content = content
    )
}
