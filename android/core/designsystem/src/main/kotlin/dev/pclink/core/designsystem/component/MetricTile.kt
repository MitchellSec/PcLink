package dev.pclink.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pclink.core.designsystem.R
import dev.pclink.core.designsystem.theme.Motion
import dev.pclink.core.designsystem.theme.PcLinkTheme
import dev.pclink.core.designsystem.theme.Spacing
import dev.pclink.core.designsystem.theme.pcTween

/**
 * Metric tile. `value == null` renders "Unavailable" — telemetry is never fabricated.
 * The number tweens (≤ 300 ms) between samples unless reduced motion is on.
 */
@Composable
fun MetricTile(
    label: String,
    value: Float?,
    format: (Float) -> String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    caption: String? = null,
    history: List<Float?> = emptyList(),
    chartMax: Float = 100f,
    accent: Color = PcLinkTheme.colors.primary,
    onClick: (() -> Unit)? = null,
) {
    val colors = PcLinkTheme.colors
    val animated by animateFloatAsState(
        targetValue = value ?: 0f,
        animationSpec = pcTween(Motion.METRIC_TWEEN, PcLinkTheme.reducedMotion),
        label = "metric",
    )
    val unavailable = stringResource(R.string.ds_unavailable)
    val shown = if (value == null) unavailable else format(animated)
    val finalText = if (value == null) unavailable else format(value)
    PcCard(modifier.semantics(mergeDescendants = true) { contentDescription = "$label: $finalText" }, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.padding(start = Spacing.xs))
            }
            Text(label.uppercase(), style = PcLinkTheme.typography.overline, color = colors.textMuted)
        }
        Spacer(Modifier.height(Spacing.s))
        Text(
            shown,
            style = if (value == null) PcLinkTheme.typography.body else PcLinkTheme.typography.metric,
            color = if (value == null) colors.textMuted else colors.text,
            maxLines = 1,
        )
        if (caption != null) {
            Text(caption, style = PcLinkTheme.typography.caption, color = colors.textMuted, maxLines = 1)
        }
        if (history.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.s))
            Sparkline(history, label, if (value == null) null else finalText, max = chartMax, height = 36.dp, color = accent)
        }
    }
}
