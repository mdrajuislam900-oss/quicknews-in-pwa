package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val QuickNewsDarkColorScheme = darkColorScheme(
    primary = DarkCrimsonPrimary,
    onPrimary = Color.White,
    primaryContainer = DarkCrimsonContainer,
    onPrimaryContainer = Color(0xFFFCA5A5),
    secondary = DarkAmberSecondary,
    onSecondary = Color(0xFF1F1302),
    secondaryContainer = DarkAmberContainer,
    onSecondaryContainer = Color(0xFFFCD34D),
    tertiary = DarkTealAccent,
    onTertiary = Color(0xFF041D2E),
    background = DarkBackground,
    onBackground = DarkTextPrimary,
    surface = DarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkTextSecondary,
    outline = DarkBorder,
    outlineVariant = Color(0xFF1F293B),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A)
)

private val QuickNewsLightColorScheme = lightColorScheme(
    primary = LightCrimsonPrimary,
    onPrimary = Color.White,
    primaryContainer = LightCrimsonContainer,
    onPrimaryContainer = Color(0xFF7F1D1D),
    secondary = LightAmberSecondary,
    onSecondary = Color.White,
    secondaryContainer = LightAmberContainer,
    onSecondaryContainer = Color(0xFF78350F),
    tertiary = LightTealAccent,
    onTertiary = Color.White,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    outline = LightBorder,
    outlineVariant = Color(0xFFE9ECF2),
    error = Color(0xFFDC2626),
    onError = Color.White
)

private val QuickNewsShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun QuickNewsTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) QuickNewsDarkColorScheme else QuickNewsLightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
                WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = QuickNewsTypography,
        shapes = QuickNewsShapes,
        content = content
    )
}
