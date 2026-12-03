package dev.pclink.core.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.pclink.core.designsystem.theme.PcLinkShapes
import dev.pclink.core.designsystem.theme.PcLinkTheme
import dev.pclink.core.designsystem.theme.Spacing

enum class PcButtonStyle { FILLED, TONAL, OUTLINED, TEXT, DESTRUCTIVE }

@Composable
fun PcButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: PcButtonStyle = PcButtonStyle.FILLED,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val colors = PcLinkTheme.colors
    val m = modifier.heightIn(min = Spacing.minTouch)
    val content: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = if (style == PcButtonStyle.FILLED || style == PcButtonStyle.DESTRUCTIVE) colors.onPrimary else colors.primary)
                Spacer(Modifier.width(Spacing.s))
            } else if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.s))
            }
            Text(text, style = PcLinkTheme.typography.label)
        }
    }
    val active = enabled && !loading
    when (style) {
        PcButtonStyle.FILLED -> Button(onClick, m, enabled = active, shape = PcLinkShapes.pill) { content() }
        PcButtonStyle.TONAL -> FilledTonalButton(onClick, m, enabled = active, shape = PcLinkShapes.pill) { content() }
        PcButtonStyle.OUTLINED -> OutlinedButton(onClick, m, enabled = active, shape = PcLinkShapes.pill,
            border = BorderStroke(1.dp, colors.border)) { content() }
        PcButtonStyle.TEXT -> TextButton(onClick, m, enabled = active) { content() }
        PcButtonStyle.DESTRUCTIVE -> Button(onClick, m, enabled = active, shape = PcLinkShapes.pill,
            colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onPrimary)) { content() }
    }
}
