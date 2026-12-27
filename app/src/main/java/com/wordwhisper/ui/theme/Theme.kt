package com.wordwhisper.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val LightColors = lightColorScheme(
    primary = SlateIndigo,
    onPrimary = OnSlateIndigo,
    primaryContainer = SlateIndigoContainer,
    onPrimaryContainer = OnSlateIndigoContainer,
    secondary = SageTeal,
    onSecondary = OnSageTeal,
    secondaryContainer = SageTealContainer,
    onSecondaryContainer = OnSageTealContainer,
    tertiary = WarmAmber,
    background = PaperBackground,
    onBackground = InkOnPaper,
    surface = PaperSurface,
    onSurface = InkOnPaper,
    surfaceVariant = PaperSurfaceContainer,
    onSurfaceVariant = MutedSlate,
    surfaceContainerLow = PaperSurfaceLow,
    surfaceContainer = PaperSurfaceContainer,
    surfaceContainerHigh = PaperSurfaceHigh,
    outline = HairlineLight,
    outlineVariant = HairlineLight,
    error = WarmError,
    errorContainer = WarmErrorContainer,
    onErrorContainer = OnWarmErrorContainer,
)

private val DarkColors = darkColorScheme(
    primary = PeriwinklePrimary,
    onPrimary = OnPeriwinklePrimary,
    primaryContainer = PeriwinkleContainer,
    onPrimaryContainer = OnPeriwinkleContainer,
    secondary = SoftSage,
    onSecondary = OnSoftSage,
    secondaryContainer = SoftSageContainer,
    onSecondaryContainer = OnSoftSageContainer,
    tertiary = WarmAmber,
    background = CharcoalBackground,
    onBackground = ParchmentInk,
    surface = CharcoalSurface,
    onSurface = ParchmentInk,
    surfaceVariant = CharcoalSurfaceContainer,
    onSurfaceVariant = MutedMist,
    surfaceContainerLow = CharcoalSurfaceLow,
    surfaceContainer = CharcoalSurfaceContainer,
    surfaceContainerHigh = CharcoalSurfaceHigh,
    outline = HairlineDark,
    outlineVariant = HairlineDark,
    error = SoftError,
    errorContainer = SoftErrorContainer,
    onErrorContainer = OnSoftErrorContainer,
)

@Composable
fun WordWhisperTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = WordWhisperTypography,
        content = content,
    )
}
