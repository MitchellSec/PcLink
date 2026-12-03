package dev.pclink.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** DESIGN.md scale. System font (no bundled font); metrics use monospace with tabular figures. */
@Immutable
data class PcLinkTypography(
    val display: TextStyle = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold),
    val title: TextStyle = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    val headline: TextStyle = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
    val body: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    val label: TextStyle = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    val caption: TextStyle = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal),
    val metric: TextStyle = TextStyle(
        fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium,
        fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum",
    ),
)

val LocalPcLinkTypography = staticCompositionLocalOf { PcLinkTypography() }

internal fun PcLinkTypography.toMaterial(): Typography = Typography(
    displaySmall = display,
    headlineSmall = title,
    titleLarge = title,
    titleMedium = headline,
    titleSmall = label,
    bodyLarge = body,
    bodyMedium = body,
    bodySmall = caption,
    labelLarge = label,
    labelMedium = label,
    labelSmall = caption,
)
