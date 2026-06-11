package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme = darkColorScheme(
    primary = CyanPrimary,
    onPrimary = SlateDeepSurface,
    secondary = EmeraldSecondary,
    onSecondary = SlateDeepSurface,
    background = SlateDarkBackground,
    onBackground = SlateTextPrimary,
    surface = SlateDeepSurface,
    onSurface = SlateTextPrimary,
    surfaceVariant = AccentCardBg,
    onSurfaceVariant = SlateTextSecondary,
    outline = SlateBorder
)

private val LightColorScheme = lightColorScheme(
    primary = CyanPrimary,
    onPrimary = SlateDeepSurface,
    secondary = EmeraldSecondary,
    onSecondary = SlateDeepSurface,
    background = SlateDarkBackground,
    onBackground = SlateTextPrimary,
    surface = SlateDeepSurface,
    onSurface = SlateTextPrimary,
    surfaceVariant = AccentCardBg,
    onSurfaceVariant = SlateTextSecondary,
    outline = SlateBorder
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = true, // Force premium dark theme by default for the cyber tunnel aesthetic
    dynamicColor: Boolean = false, // Preserve our beautiful neon green/cyan brand theme
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
