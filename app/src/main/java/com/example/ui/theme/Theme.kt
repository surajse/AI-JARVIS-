package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

@Immutable
data class JarvisSemanticColors(
    val listening: Color,
    val acting: Color,
    val confirmStop: Color,
    val done: Color,
    val hairlineBorder: Color,
    val surfaceElevated: Color
)

private val DarkSemanticColors = JarvisSemanticColors(
    listening = DarkCyanListening,
    acting = DarkAmberActing,
    confirmStop = DarkCoralConfirmStop,
    done = DarkEmeraldDone,
    hairlineBorder = DarkBorder,
    surfaceElevated = DarkSurfaceElevated
)

private val LightSemanticColors = JarvisSemanticColors(
    listening = LightCyanListening,
    acting = LightAmberActing,
    confirmStop = LightCoralConfirmStop,
    done = LightEmeraldDone,
    hairlineBorder = LightBorder,
    surfaceElevated = LightSurfaceElevated
)

val LocalJarvisColors = staticCompositionLocalOf { DarkSemanticColors }

private val JarvisDarkColorScheme = darkColorScheme(
    primary = DarkCyanListening,
    onPrimary = DarkCanvas,
    secondary = DarkAmberActing,
    onSecondary = DarkCanvas,
    tertiary = DarkEmeraldDone,
    onTertiary = DarkCanvas,
    error = DarkCoralConfirmStop,
    onError = Color.White,
    background = DarkCanvas,
    onBackground = DarkTextPrimary,
    surface = DarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceElevated,
    onSurfaceVariant = DarkTextSecondary,
    outline = DarkBorder,
    outlineVariant = DarkBorder
)

private val JarvisLightColorScheme = lightColorScheme(
    primary = LightCyanListening,
    onPrimary = Color.White,
    secondary = LightAmberActing,
    onSecondary = Color.White,
    tertiary = LightEmeraldDone,
    onTertiary = Color.White,
    error = LightCoralConfirmStop,
    onError = Color.White,
    background = LightCanvas,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = LightTextSecondary,
    outline = LightBorder,
    outlineVariant = LightBorder
)

private val JarvisShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun JarvisTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) JarvisDarkColorScheme else JarvisLightColorScheme
    val semanticColors = if (darkTheme) DarkSemanticColors else LightSemanticColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(LocalJarvisColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = JarvisTypography,
            shapes = JarvisShapes,
            content = content
        )
    }
}

object JarvisThemeExtras {
    val colors: JarvisSemanticColors
        @Composable
        get() = LocalJarvisColors.current
}
