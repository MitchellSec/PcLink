package dev.pclink.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Exact tokens from DESIGN.md "Color tokens". */
@Immutable
data class PcLinkColors(
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    val secondary: Color,
    val text: Color,
    val textMuted: Color,
    val border: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val isDark: Boolean,
)

val LightPcLinkColors = PcLinkColors(
    background = Color(0xFFF5F7FA),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFEBEEF3),
    primary = Color(0xFF0066FF),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF334155),
    text = Color(0xFF0B1220),
    textMuted = Color(0xFF5B6475),
    border = Color(0xFFDDE2EA),
    success = Color(0xFF12805C),
    warning = Color(0xFFB25E09),
    error = Color(0xFFC8312B),
    isDark = false,
)

val DarkPcLinkColors = PcLinkColors(
    background = Color(0xFF09090B),
    surface = Color(0xFF111827),
    surfaceVariant = Color(0xFF1A2232),
    primary = Color(0xFF3D8BFF),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFFCBD5E1),
    text = Color(0xFFF5F7FA),
    textMuted = Color(0xFF94A3B8),
    border = Color(0xFF232C3D),
    success = Color(0xFF34D399),
    warning = Color(0xFFFBBF24),
    error = Color(0xFFF87171),
    isDark = true,
)

val LocalPcLinkColors = staticCompositionLocalOf { LightPcLinkColors }
