package dev.pclink.core.designsystem.component

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pclink.core.designsystem.R
import dev.pclink.core.designsystem.theme.Motion
import dev.pclink.core.designsystem.theme.PcLinkShapes
import dev.pclink.core.designsystem.theme.PcLinkTheme
import dev.pclink.core.designsystem.theme.Spacing

enum class ConnectionStatus { ONLINE, CONNECTING, OFFLINE, RELAY, TAILSCALE }

/** Pill with a status dot. The dot pulses (1.6 s) only while [ConnectionStatus.CONNECTING]. */
@Composable
fun ConnectionBadge(status: ConnectionStatus, modifier: Modifier = Modifier) {
    val colors = PcLinkTheme.colors
    val (dot, label) = when (status) {
        ConnectionStatus.ONLINE -> colors.success to stringResource(R.string.ds_status_online)
        ConnectionStatus.CONNECTING -> colors.primary to stringResource(R.string.ds_status_connecting)
        ConnectionStatus.OFFLINE -> colors.textMuted to stringResource(R.string.ds_status_offline)
        ConnectionStatus.RELAY -> colors.warning to stringResource(R.string.ds_status_relay)
        ConnectionStatus.TAILSCALE -> colors.primary to stringResource(R.string.ds_status_tailscale)
    }
    Row(
        modifier
            .border(1.dp, colors.border, PcLinkShapes.pill)
            .padding(horizontal = Spacing.m, vertical = Spacing.xs + 2.dp)
            .semantics(mergeDescendants = true) { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        StatusDot(dot, pulsing = status == ConnectionStatus.CONNECTING)
        Text(label, style = PcLinkTheme.typography.label, color = colors.text)
    }
}

@Composable
fun StatusDot(color: Color, pulsing: Boolean, modifier: Modifier = Modifier) {
    val alpha = if (pulsing && !PcLinkTheme.reducedMotion) {
        val transition = rememberInfiniteTransition(label = "pulse")
        val a by transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.35f,
            animationSpec = infiniteRepeatable(tween(Motion.CONNECTING_PULSE / 2, easing = Motion.Standard), RepeatMode.Reverse),
            label = "pulseAlpha",
        )
        a
    } else 1f
    Box(modifier.size(8.dp).alpha(alpha).background(color, CircleShape))
}
