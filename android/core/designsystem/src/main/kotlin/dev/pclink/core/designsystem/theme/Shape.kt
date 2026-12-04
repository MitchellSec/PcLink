package dev.pclink.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

object PcLinkShapes {
    val small = RoundedCornerShape(10.dp)  // inputs, chips, tiles
    val medium = RoundedCornerShape(14.dp) // cards
    val large = RoundedCornerShape(22.dp)  // sheets, large cards
    val pill = RoundedCornerShape(percent = 50)
}

/** 4 dp grid. */
object Spacing {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val xxxl = 32.dp
    val huge = 48.dp
    val gutterPhone = 20.dp
    val gutterTablet = 32.dp
    val minTouch = 48.dp
}

internal val MaterialShapes = Shapes(
    extraSmall = PcLinkShapes.small,
    small = PcLinkShapes.small,
    medium = PcLinkShapes.medium,
    large = PcLinkShapes.large,
    extraLarge = PcLinkShapes.large,
)
