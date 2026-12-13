package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val JarvisDarkColorScheme = darkColorScheme(
    primary = CyanAccent,
    onPrimary = ObsidianBg,
    primaryContainer = CyanContainer,
    onPrimaryContainer = CyanSoft,
    secondary = TextSecondary,
    onSecondary = ObsidianBg,
    secondaryContainer = SlateElevated,
    onSecondaryContainer = TextPrimary,
    tertiary = NominalGreen,
    onTertiary = ObsidianBg,
    tertiaryContainer = NominalGreenContainer,
    onTertiaryContainer = NominalGreen,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = SlateSurface,
    onSurface = TextPrimary,
    surfaceVariant = SlateContainer,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SlateContainer,
    surfaceContainerHigh = SlateElevated,
    outline = HairlineBorder,
    outlineVariant = ActiveBorder,
    error = AlertRed,
    onError = ObsidianBg,
    errorContainer = AlertRedContainer,
    onErrorContainer = AlertRed,
)

private val JarvisLightColorScheme = lightColorScheme(
    primary = LightCyanAccent,
    onPrimary = LightSurface,
    primaryContainer = LightCyanContainer,
    onPrimaryContainer = LightCyanAccent,
    secondary = LightTextSecondary,
    onSecondary = LightSurface,
    secondaryContainer = LightElevated,
    onSecondaryContainer = LightTextPrimary,
    tertiary = NominalGreen,
    onTertiary = LightSurface,
    background = LightBg,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightContainer,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightBg,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightContainer,
    outline = LightBorder,
    outlineVariant = LightBorder,
    error = AlertRed,
    onError = LightSurface,
)

val JarvisShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun JarvisTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) JarvisDarkColorScheme else JarvisLightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = JarvisTypography,
        shapes = JarvisShapes,
        content = content,
    )
}
