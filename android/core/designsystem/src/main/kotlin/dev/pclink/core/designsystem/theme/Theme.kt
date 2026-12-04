package dev.pclink.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable

private fun PcLinkColors.toScheme() = if (isDark) {
    darkColorScheme(
        primary = primary, onPrimary = onPrimary, secondary = secondary, onSecondary = background,
        background = background, onBackground = text, surface = surface, onSurface = text,
        surfaceVariant = surfaceVariant, onSurfaceVariant = textMuted, outline = borderStrong, outlineVariant = border,
        error = error, onError = onPrimary, surfaceContainer = surface, surfaceContainerLow = surface,
        surfaceContainerHigh = surfaceVariant, surfaceContainerHighest = surfaceVariant,
        secondaryContainer = surfaceVariant, onSecondaryContainer = text, primaryContainer = primarySoft,
        onPrimaryContainer = primary,
    )
} else {
    lightColorScheme(
        primary = primary, onPrimary = onPrimary, secondary = secondary, onSecondary = surface,
        background = background, onBackground = text, surface = surface, onSurface = text,
        surfaceVariant = surfaceVariant, onSurfaceVariant = textMuted, outline = borderStrong, outlineVariant = border,
        error = error, onError = onPrimary, surfaceContainer = surface, surfaceContainerLow = surface,
        surfaceContainerHigh = surfaceVariant, surfaceContainerHighest = surfaceVariant,
        secondaryContainer = surfaceVariant, onSecondaryContainer = text, primaryContainer = primarySoft,
        onPrimaryContainer = primary,
    )
}

@Composable
fun PcLinkTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    reducedMotion: Boolean = rememberSystemReducedMotion(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkPcLinkColors else LightPcLinkColors
    val typography = PcLinkTypography()
    CompositionLocalProvider(
        LocalPcLinkColors provides colors,
        LocalPcLinkTypography provides typography,
        LocalReducedMotion provides reducedMotion,
    ) {
        MaterialTheme(
            colorScheme = colors.toScheme(),
            typography = typography.toMaterial(),
            shapes = MaterialShapes,
            content = content,
        )
    }
}

object PcLinkTheme {
    val colors: PcLinkColors @Composable @ReadOnlyComposable get() = LocalPcLinkColors.current
    val typography: PcLinkTypography @Composable @ReadOnlyComposable get() = LocalPcLinkTypography.current
    val reducedMotion: Boolean @Composable @ReadOnlyComposable get() = LocalReducedMotion.current
}
