package dev.pclink.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** "Signal Room" tokens from DESIGN.md: graphite neutrals, one ember signal colour. */
@Immutable
data class PcLinkColors(
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    /** Tinted fill behind a primary-coloured label (selected chip, tray pill). */
    val primarySoft: Color,
    val secondary: Color,
    val text: Color,
    val textMuted: Color,
    val border: Color,
    val borderStrong: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val isDark: Boolean,
)

val LightPcLinkColors = PcLinkColors(
    background = Color(0xFFF3F3EF),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE9E9E3),
    primary = Color(0xFFC2430E),
    onPrimary = Color(0xFFFFFFFF),
    primarySoft = Color(0x1FC2430E),
    secondary = Color(0xFF3A3D42),
    text = Color(0xFF121314),
    textMuted = Color(0xFF5C5F66),
    border = Color(0xFFD9D9D1),
    borderStrong = Color(0xFFC3C3BA),
    success = Color(0xFF1A7F4E),
    warning = Color(0xFF9A6A00),
    error = Color(0xFFC0322B),
    isDark = false,
)

val DarkPcLinkColors = PcLinkColors(
    background = Color(0xFF0C0D0F),
    surface = Color(0xFF141619),
    surfaceVariant = Color(0xFF1C1F23),
    primary = Color(0xFFFF7A3D),
    onPrimary = Color(0xFF160903),
    primarySoft = Color(0x24FF7A3D),
    secondary = Color(0xFFC9CCD1),
    text = Color(0xFFEDEEF0),
    textMuted = Color(0xFF8D929B),
    border = Color(0xFF25282D),
    borderStrong = Color(0xFF33373D),
    success = Color(0xFF3ECF8E),
    warning = Color(0xFFF2C14E),
    error = Color(0xFFFF6B63),
    isDark = true,
)

val LocalPcLinkColors = staticCompositionLocalOf { LightPcLinkColors }
